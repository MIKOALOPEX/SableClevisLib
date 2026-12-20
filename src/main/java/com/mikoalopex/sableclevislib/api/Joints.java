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

/** Side-effect-free factories. Mounting geometry and motion axes are independent. */
public final class Joints {
    private Joints() {}

    /** Keep two points a fixed distance apart in blocks. Both ends can pivot freely. */
    public static Joint distance(Anchor a, Anchor b, double length) {
        return distance(a, b, length, length);
    }

    /** Native linear limit along the instantaneous separation. Zero minimum allows crossing. */
    public static Joint distance(Anchor a, Anchor b, double min, double max) {
        return new Joint(
                Joint.Kind.DISTANCE,
                a,
                b,
                new JointMotion(
                        Set.of(), Map.of(TX, new Joint.Range(min, max)), Map.of(), null, null),
                JointOptions.DEFAULT);
    }

    /** A radial servo with both anchors free to pivot. */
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

    /** Measure the separation once and pay out extra length from A. */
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

    public static Joint rope(Anchor a, Anchor b, double length) {
        return rope(a, b, new RopeSpec(length, length, 1, 0.125));
    }

    public static Joint rope(Anchor a, Anchor b, RopeSpec spec) {
        return new Joint(
                Joint.Kind.ROPE,
                a,
                b,
                JointMotion.FREE,
                new JointOptions(true, LoadPolicy.OFF, spec, null));
    }

    /** Lock the current relative pose without moving either body. */
    public static Joint connect(ServerLevel level, Anchor first, Anchor second) {
        return Mount.shared(first, second).bind(level, Joints::fixed);
    }

    public static Joint fixed(Anchor a, Anchor b) {
        return Joint.of(Joint.Kind.FIXED, a, b);
    }

    public static Joint rotary(Anchor a, Anchor b) {
        return JointActions.of(RX).between(a, b);
    }

    public static Joint free(Anchor a, Anchor b) {
        return Joint.of(Joint.Kind.FREE, a, b);
    }

    public static Joint open(Anchor a, Anchor b, Joint.Axis... allowed) {
        return JointActions.of(allowed).between(a, b);
    }

    /**
     * Two coordinates on the same host. The moving body's reference pivot starts at the first
     * coordinate.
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
     * Keep the clicked follower position. The guide projects it and eases the transverse error out.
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

    /** Express signed slider coordinates as distance from the lower endpoint. */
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

    /** Follow a path attached to A while preserving B's initial orientation relative to A. */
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
     * Intersect freedoms on identical solver frames. Keep the original picks if known. For
     * compatible picks, the first input supplies the original click history. Selection-only clicks
     * on the second body never constrain a shared pivot.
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
