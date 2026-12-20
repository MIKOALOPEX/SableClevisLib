package com.mikoalopex.sableclevislib.api;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.RX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RY;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RZ;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TY;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TZ;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import net.minecraft.server.level.ServerLevel;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Side-effect-free factories. Mounting geometry and motion axes are independent. Methods that
 * accept a ServerLevel read live Sable poses and must run on the server thread. Requests created
 * from scratch enable contacts and disable load compensation. Returned requests are immutable.
 */
public final class Joints {
    private Joints() {}

    /**
     * Keep two points a fixed distance apart in blocks. Both ends can pivot freely.
     *
     * @param a first anchor, not null
     * @param b second anchor, not null
     * @param length separation in blocks, positive and finite
     * @return distance joint request
     * @throws IllegalArgumentException if the anchors do not select different ends in one dimension
     *     or length is not positive and finite
     */
    public static Joint distance(Anchor a, Anchor b, double length) {
        return distance(a, b, length, length);
    }

    /**
     * Create a native linear limit along the instantaneous separation in blocks. Both ends can
     * pivot freely. A zero minimum allows the points to cross.
     *
     * @param a first anchor, not null
     * @param b second anchor, not null
     * @param min minimum separation in blocks, non-negative and finite
     * @param max maximum separation in blocks, positive and finite, not less than min
     * @return distance joint request
     * @throws IllegalArgumentException if the anchors are invalid or the bounds are outside the
     *     accepted range
     */
    public static Joint distance(Anchor a, Anchor b, double min, double max) {
        return new Joint(
                Joint.Kind.DISTANCE,
                a,
                b,
                new JointMotion(
                        Set.of(), Map.of(TX, new Joint.Range(min, max)), Map.of(), null, null),
                JointOptions.DEFAULT);
    }

    /**
     * Create a radial servo along the line between the anchors with both ends free to pivot. The
     * rest length is the TX motor target and the force cap is uncapped.
     *
     * @param a first anchor, not null
     * @param b second anchor, not null
     * @param rest rest separation in blocks, non-negative and finite
     * @param stiffness motor stiffness, non-negative and finite
     * @param damping motor damping, non-negative and finite
     * @return spring joint request
     * @throws IllegalArgumentException if the anchors are invalid or a setting is outside the
     *     accepted range
     */
    public static Joint spring(Anchor a, Anchor b, double rest, double stiffness, double damping) {
        return new Joint(
                Joint.Kind.SPRING,
                a,
                b,
                new JointMotion(
                        Set.of(),
                        Map.of(),
                        Map.of(TX, new Joint.Drive(rest, stiffness, damping, 0)),
                        null,
                        null),
                JointOptions.DEFAULT);
    }

    /**
     * Measure the separation once and pay out extra length from A. The rope length is the measured
     * separation plus slack, floored at one block, and the initial and target lengths are equal.
     * The reel speed is one block per second, the collision radius is 0.125 blocks and the winch is
     * at A.
     *
     * @param level server level that contains both anchors, not null
     * @param a rope end A, not null
     * @param b rope end B, not null
     * @param slack extra length in blocks, non-negative and finite
     * @return rope joint request
     * @throws IllegalArgumentException if slack is invalid, the attachments coincide within 1e-5
     *     blocks and slack is at most one block, the anchors are invalid, or an anchor belongs to
     *     another dimension
     * @throws IllegalStateException if either endpoint is not loaded
     */
    public static Joint ropeWithSlack(ServerLevel level, Anchor a, Anchor b, double slack) {
        if (!Double.isFinite(slack) || slack < 0)
            throw Diagnostic.invalid("negative_slack", "Slack must be non-negative");
        var first =
                a.world(level)
                        .orElseThrow(
                                () -> Diagnostic.state("reel_missing", "Reel end is not loaded"));
        var second =
                b.world(level)
                        .orElseThrow(
                                () ->
                                        Diagnostic.state(
                                                "attachment_missing",
                                                "Attachment point is not loaded"));
        double length = first.point().distance(second.point());
        if (length < 1e-5 && slack <= 1)
            throw Diagnostic.invalid(
                    "coincident_attachments",
                    "Coincident attachment points need multiple rope segments");
        return rope(a, b, Math.max(1, length + slack));
    }

    /**
     * Create a native rope of the given length with a reel speed of one block per second, a
     * collision radius of 0.125 blocks, the winch at A and equal initial and target lengths.
     *
     * @param a first rope end, not null
     * @param b second rope end, not null
     * @param length rope length in blocks, from one to 4096
     * @return rope joint request
     * @throws IllegalArgumentException if length is outside the supported range or the anchors are
     *     invalid
     */
    public static Joint rope(Anchor a, Anchor b, double length) {
        return rope(a, b, new RopeSpec(length, length, 1, 0.125));
    }

    /**
     * Create a native rope with the given payout, reel and collision settings. Rope requests keep
     * contacts enabled and reject load compensation.
     *
     * @param a first rope end, not null
     * @param b second rope end, not null
     * @param spec rope settings, not null
     * @return rope joint request
     * @throws IllegalArgumentException if spec is null or the anchors are invalid
     */
    public static Joint rope(Anchor a, Anchor b, RopeSpec spec) {
        return new Joint(
                Joint.Kind.ROPE,
                a,
                b,
                JointMotion.FREE,
                new JointOptions(true, LoadPolicy.OFF, spec, null));
    }

    /**
     * Create a fixed joint at a shared pivot. The first anchor supplies the common pivot and the
     * zero-pose orientation, and the second anchor is re-expressed at that current world pose on
     * its own body. The request records both picks as a shared-pivot mount and does not move either
     * body.
     *
     * @param level server level that contains both anchors, not null
     * @param first first picked anchor and common pivot, not null
     * @param second second picked anchor, not null
     * @return fixed joint request
     * @throws IllegalArgumentException if the anchors do not select different ends in one dimension
     *     or do not belong to this level's dimension
     * @throws IllegalStateException if a body required by the pivot or the second anchor is not
     *     loaded
     */
    public static Joint connect(ServerLevel level, Anchor first, Anchor second) {
        return Mount.shared(first, second).bind(level, Joints::fixed);
    }

    /**
     * Create a fixed joint that holds the two anchor frames together and locks all relative
     * translation and rotation.
     *
     * @param a first anchor, not null
     * @param b second anchor, not null
     * @return fixed joint request
     * @throws IllegalArgumentException if the anchors do not select different ends in one dimension
     */
    public static Joint fixed(Anchor a, Anchor b) {
        return Joint.of(Joint.Kind.FIXED, a, b);
    }

    /**
     * Create a generic joint that leaves only RX open and locks TX, TY, TZ, RY and RZ. The rotation
     * frame is AUTO, which follows the first body and uses the second body when the first anchor is
     * on the ground.
     *
     * @param a first anchor, not null
     * @param b second anchor, not null
     * @return generic rotary joint request
     * @throws IllegalArgumentException if the anchors do not select different ends in one dimension
     */
    public static Joint rotary(Anchor a, Anchor b) {
        return JointActions.of(RX).between(a, b);
    }

    /**
     * Create a free joint that imposes no relative locks. It constrains neither relative
     * translation nor rotation, and contacts remain enabled unless changed.
     *
     * @param a first anchor, not null
     * @param b second anchor, not null
     * @return free joint request
     * @throws IllegalArgumentException if the anchors do not select different ends in one dimension
     */
    public static Joint free(Anchor a, Anchor b) {
        return Joint.of(Joint.Kind.FREE, a, b);
    }

    /**
     * Create a generic joint that leaves the listed axes open and locks all other axes. No limits,
     * drives or guide are added. An empty list locks every axis.
     *
     * @param a first anchor, not null
     * @param b second anchor, not null
     * @param allowed axes to leave open, not null and without null elements
     * @return generic joint request
     * @throws NullPointerException if allowed is null or contains null
     * @throws IllegalArgumentException if the anchors do not select different ends in one dimension
     */
    public static Joint open(Anchor a, Anchor b, Joint.Axis... allowed) {
        return JointActions.of(allowed).between(a, b);
    }

    /**
     * Create a straight path on one host and attach a movable body to it. The path runs from start
     * to end in the frame of start. The moving anchor is re-expressed at its current world position
     * with the host's current orientation, and the guide pulls it onto the path. The path starts at
     * the first coordinate, which must differ from the second.
     *
     * @param level server level that contains the host and the moving body, not null
     * @param start path start on the host, not null
     * @param end path end on the same host, not null
     * @param moving anchor on a separate movable body, not null
     * @return guided generic joint request
     * @throws IllegalArgumentException if start and end do not share a host and dimension, moving
     *     is on the ground or shares the host body, the coordinates coincide, or an anchor belongs
     *     to another dimension
     * @throws IllegalStateException if the host body or the moving body is not loaded
     */
    public static Joint segment(ServerLevel level, Anchor start, Anchor end, Anchor moving) {
        if (!Objects.equals(start.body(), end.body())
                || !start.dimension().equals(end.dimension())
                || moving.isGround()
                || Objects.equals(start.body(), moving.body()))
            throw Diagnostic.invalid(
                    "point_owner",
                    "Both points must be on the same host. Choose a separate slider instead");
        var delta = start.frame().transformInverse(end.point().sub(start.point()));
        if (delta.lengthSquared() < 1e-8)
            throw Diagnostic.invalid("coincident_points", "Start and end points coincide");
        return attach(level, start, moving, RailPath.between(new Vector3d(), delta));
    }

    /**
     * Attach a movable body to a path on a host while keeping the clicked follower position. The
     * follower anchor is re-expressed at its current world position with the host's current
     * orientation. The guide projects the follower onto the path and eases the offset out at the
     * path rejoin rate.
     *
     * @param level server level that contains the host and the moving body, not null
     * @param host anchor of the path host, which may be on the ground, not null
     * @param moving anchor on a separate movable body, not null
     * @param path path geometry in the host's frame, not null
     * @return guided generic joint request
     * @throws IllegalArgumentException if moving is on the ground, shares the host body, or an
     *     anchor belongs to another dimension
     * @throws IllegalStateException if the host body or the moving body is not loaded
     * @throws NullPointerException if path is null
     */
    public static Joint attach(ServerLevel level, Anchor host, Anchor moving, RailPath path) {
        if (moving.isGround() || Objects.equals(host.body(), moving.body()))
            throw Diagnostic.invalid(
                    "surface_required", "The point you pick must be on a separate movable body");
        var base =
                host.world(level)
                        .orElseThrow(() -> Diagnostic.state("base_missing", "Base is not loaded"));
        var point =
                moving.world(level)
                        .orElseThrow(
                                () -> Diagnostic.state("slider_missing", "Slider is not loaded"));
        return track(
                host, moving.atWorld(level, new Anchor.Pose(point.point(), base.frame())), path);
    }

    private static boolean fixedDirection(Joint j) {
        return switch (j.movementFrame().space()) {
            case WORLD -> j.a().isGround() || j.b().isGround();
            case BODY_B -> j.layers() == null || j.b().isGround();
            default -> true;
        };
    }

    /**
     * Report whether a joint can be converted to a straight guided path by asTrack. The joint must
     * be generic and pathless with a finite TX range of non-zero width, TX unlocked, TY and TZ
     * locked, and a fixed movement direction. Without an angle group RX, RY and RZ must all be
     * locked. With an angle group B must not be on the ground. A WORLD movement frame requires an
     * endpoint on the ground, and BODY_B movement with an angle group is never convertible.
     *
     * @param j joint to test, not null
     * @return true when the joint is a convertible linear slider
     * @throws NullPointerException if j is null
     */
    public static boolean editableSlider(Joint j) {
        var range = j.limits().get(TX);
        return j.kind() == Joint.Kind.GENERIC
                && j.path() == null
                && range != null
                && fixedDirection(j)
                && range.max() > range.min()
                && !j.locked().contains(TX)
                && j.locked().containsAll(EnumSet.of(TY, TZ))
                && (j.layers() != null
                        ? !j.b().isGround()
                        : j.locked().containsAll(EnumSet.of(RX, RY, RZ)));
    }

    /**
     * Convert a finite straight linear slider into an equivalent guided path joint. The resulting
     * path runs from the lower to the upper bound of the converted travel range in the new host's
     * movement frame, and path distance is measured from the start of that path. A joint that
     * already has a path is returned unchanged. If B is on the ground, the ends are swapped, travel
     * is reversed, and path distance increases from the former upper bound toward the former lower
     * bound.
     *
     * <p>The result keeps contacts, load, angle group, drives, mounting picks, held position, speed
     * tracking and automatic arrival lock. When the guide does not track speed, an original TX
     * motor target is clamped to the new path bounds and converted to path distance. Release
     * distance and a pending entry point are not carried over.
     *
     * @param j joint to convert, not null
     * @return j when it already has a path, otherwise an equivalent guided joint
     * @throws NullPointerException if j is null
     * @throws IllegalArgumentException if the movement direction cannot be fixed or j is not an
     *     editable linear slider
     */
    public static Joint asTrack(Joint j) {
        if (j.path() != null) return j;
        if (!fixedDirection(j))
            throw Diagnostic.invalid(
                    "moving_track", "A moving reference cannot define a fixed path");
        if (!editableSlider(j))
            throw Diagnostic.invalid(
                    "slider_required", "A linear slider with a finite travel range is required");
        var range = j.limits().get(TX);
        boolean flip = j.b().isGround();
        double lo = flip ? -range.max() : range.min(), hi = flip ? -range.min() : range.max();
        int sign = flip ? -1 : 1;
        // Conversion requires the direction to stay fixed in the new host. Locked
        // angular coordinates identify the two picked frames at the neutral pose.
        var basis = new Quaterniond();
        j.movementFrame()
                .resolve(
                        j.a(),
                        j.b(),
                        (flip ? j.b() : j.a()).frame(),
                        new Quaterniond(),
                        null,
                        null,
                        basis);
        var path =
                RailPath.between(
                        basis.transform(new Vector3d(lo, 0, 0)),
                        basis.transform(new Vector3d(hi, 0, 0)));
        var rotation = j.rotationChoice();
        if (flip) rotation = rotation.swappedBodies();
        path = path.withFreedoms(path.settings().freedoms().withRotationFrame(rotation));
        var out =
                track(flip ? j.b() : j.a(), flip ? j.a() : j.b(), path)
                        .contacts(j.contacts())
                        .load(j.load());
        if (j.layers() != null) {
            out = out.withLayers(j.layers());
            for (var e : j.drives().entrySet())
                if (j.layers().uses(e.getKey())) out = out.drive(e.getKey(), e.getValue());
        }
        if (j.mount() != null) {
            var m = j.mount();
            out = out.mounted(flip ? new Mount(m.second(), m.first(), m.method()) : m);
        }
        var drive = j.drives().get(TX);
        var guide = j.guide();
        if (drive != null) {
            if (guide != null && guide.rate() != 0)
                out =
                        out.speed(
                                sign * guide.rate(),
                                drive.stiffness(),
                                drive.damping(),
                                drive.cap());
            else
                out =
                        out.drive(
                                TX,
                                new Joint.Drive(
                                        Math.clamp(sign * drive.target(), lo, hi) - lo,
                                        drive.stiffness(),
                                        drive.damping(),
                                        drive.cap()));
        }
        if (guide != null && guide.autoLock()) out = out.autoLock(true);
        if (j.held()) out = out.hold(sign * guide.held() - lo);
        return out;
    }

    /**
     * Create a generic joint that follows a path attached to A. The path is expressed in A's frame.
     * The stored motion leaves TX open and locks TY, TZ, RX, RY and RZ. Path Freedoms can add
     * independent follower coordinates, and no limits or drives are added.
     *
     * <p>The guide starts without a hold, speed rate, automatic lock, release distance or entry. B
     * must be movable. With the default path attitude, B is slewed toward A's frame at the path
     * slew rate, so an aligned pick keeps its orientation relative to A. Attitude samples on the
     * path are followed instead.
     *
     * @param a host anchor of the path, not null
     * @param b follower anchor on a movable body, not null
     * @param path path geometry in A's frame, not null
     * @return path-guided generic joint request
     * @throws NullPointerException if path is null
     * @throws IllegalArgumentException if the anchors are invalid or B is on the ground
     */
    public static Joint track(Anchor a, Anchor b, RailPath path) {
        return new Joint(
                Joint.Kind.GENERIC,
                a,
                b,
                new JointMotion(
                        EnumSet.of(TY, TZ, RX, RY, RZ),
                        Map.of(),
                        Map.of(),
                        new Joint.Guide(Objects.requireNonNull(path), null, 0, false, 0, null),
                        null),
                JointOptions.DEFAULT);
    }

    /**
     * Intersect restrictions on identical solver frames. Both inputs must be generic, pathless
     * joints with the same anchors, effective movement and rotation frames, contact setting and
     * load policy, and neither may carry a guide. The result uses the union of locked axes, ranges
     * intersected for axes present in both inputs and copied from the input that has them
     * otherwise, the merged drives and the first non-null angle group. Drives on the same axis must
     * be equal, ranges present in both inputs must overlap, and two non-null angle groups must be
     * equal.
     *
     * <p>Compatible mounts merge, with the first input supplying the original pick history. For a
     * shared-pivot mount, a selection-only pick frame on the second body does not add another
     * pivot. The result is a generic joint with the combined locks, limits and drives.
     *
     * @param first first input and source of the merged pick history, not null
     * @param second second input, not null
     * @return combined generic joint request
     * @throws NullPointerException if either input is null
     * @throws IllegalArgumentException if the inputs do not share solver frames, contacts or load
     *     policy, either has a guide, limits, drives, angle groups or mounts conflict, or the
     *     merged settings are invalid
     */
    public static Joint combine(Joint first, Joint second) {
        if (first.kind() != Joint.Kind.GENERIC
                || second.kind() != Joint.Kind.GENERIC
                || !first.a().equals(second.a())
                || !first.b().equals(second.b())
                || !first.movementFrame().equals(second.movementFrame())
                || !first.rotationFrame().equals(second.rotationFrame())
                || first.contacts() != second.contacts()
                || first.guide() != null
                || second.guide() != null)
            throw Diagnostic.invalid(
                    "frame_mismatch",
                    "Combine matching generic frames before attaching a controller");
        if (!first.load().equals(second.load()))
            throw Diagnostic.invalid("load_conflict", "Conflicting load policies");
        var mount = Mount.merge(first.mount(), second.mount());
        var locks = EnumSet.noneOf(Joint.Axis.class);
        locks.addAll(first.locked());
        locks.addAll(second.locked());
        var limits = new EnumMap<Joint.Axis, Joint.Range>(Joint.Axis.class);
        limits.putAll(first.limits());
        second.limits()
                .forEach(
                        (axis, range) ->
                                limits.merge(
                                        axis,
                                        range,
                                        (l, r) ->
                                                new Joint.Range(
                                                        Math.max(l.min(), r.min()),
                                                        Math.min(l.max(), r.max()))));
        var drives = new EnumMap<Joint.Axis, Joint.Drive>(Joint.Axis.class);
        drives.putAll(first.drives());
        second.drives()
                .forEach(
                        (axis, drive) ->
                                drives.merge(
                                        axis,
                                        drive,
                                        (l, r) -> {
                                            if (!l.equals(r))
                                                throw Diagnostic.invalid(
                                                        "drive_conflict",
                                                        "Conflicting drives on %s",
                                                        axis);
                                            return l;
                                        }));
        if (first.layers() != null
                && second.layers() != null
                && !first.layers().equals(second.layers()))
            throw Diagnostic.invalid(
                    "band_resolution", "Resolve both band sets within the same angle group first");
        return new Joint(
                Joint.Kind.GENERIC,
                first.a(),
                first.b(),
                new JointMotion(
                        locks,
                        limits,
                        drives,
                        null,
                        first.layers() != null ? first.layers() : second.layers()),
                first.options().settings(first.contacts(), first.load(), null, mount));
    }
}
