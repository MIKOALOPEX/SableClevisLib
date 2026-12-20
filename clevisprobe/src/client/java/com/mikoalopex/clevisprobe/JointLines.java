package com.mikoalopex.clevisprobe;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.RX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RY;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RZ;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TY;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TZ;

import com.mikoalopex.clevisprobe.ProbeClient.Pose;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.motion.AxisFrame;
import com.mikoalopex.sableclevislib.api.motion.Freedoms;
import com.mikoalopex.sableclevislib.api.motion.LateralFrame;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan;
import com.mikoalopex.sableclevislib.api.motion.PathTracker;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

import java.util.IdentityHashMap;

/**
 * Draws joint, route, guide, and motion-limit overlays and owns their reusable per-joint trackers.
 */
final class JointLines {
    private static final Joint.Axis[] TRANSLATIONS = {TX, TY, TZ};
    private static final Joint.Axis[] ROTATIONS = {RX, RY, RZ};
    // One local continuation per displayed joint. A route may have several followers.
    private static final IdentityHashMap<Joint, DisplayFrames> frames = new IdentityHashMap<>();

    private static final class DisplayFrames {
        final AxisFrame.Resolver movement, rotation;
        final LateralFrame lateral;
        final PathTracker tracker;

        DisplayFrames(Joint joint) {
            movement = new AxisFrame.Resolver(joint.movementFrame(), joint.a(), joint.b());
            rotation = new AxisFrame.Resolver(joint.rotationFrame(), joint.a(), joint.b());
            lateral = LateralFrame.forJoint(joint);
            tracker = joint.path() == null ? null : new PathTracker(joint.path(), lateral);
        }
    }

    private static DisplayFrames frames(Joint joint) {
        var cached = frames.get(joint);
        if (cached == null) {
            if (frames.size() >= 32) frames.clear();
            cached = new DisplayFrames(joint);
            frames.put(joint, cached);
        }
        return cached;
    }

    private static final IdentityHashMap<Joint, AnglePose> rotationsByJoint =
            new IdentityHashMap<>();
    private static final Quaterniond MEASURED = new Quaterniond();

    static void reset() {
        frames.clear();
        rotationsByJoint.clear();
    }

    static RailPath.Sample locate(Joint joint, RailPath path, Vector3d relative, Pose a, Pose b) {
        if (path != joint.path()) return path.project(relative, Double.NaN);
        if (joint.held() || joint.entering()) {
            var at = path.at(joint.held() ? joint.guide().held() : joint.guide().entry());
            return new RailPath.Sample(
                    at.distance(), at.point(), at.tangent(), at.point().distance(relative));
        }
        var selected = frames(joint);
        var tracker = selected.tracker;
        if (selected.lateral != null && selected.lateral.dynamic())
            selected.lateral.pose(
                    a.frame(), MEASURED.set(a.frame()).conjugate().mul(b.frame()).normalize());
        tracker.update(relative, Double.NaN);
        return tracker.snapshot();
    }

    /** Resolve a movement frame to world space; path lateral frames keep X on the tangent. */
    private static Quaterniond movementFrame(
            Joint j,
            Pose a,
            Pose b,
            Quaterniondc tangent,
            Quaterniondc linked,
            boolean lateral,
            Freedoms freedoms,
            Quaterniond out) {
        var worldA = a.frame();
        var measured = MEASURED.set(worldA).conjugate().mul(b.frame()).normalize();
        var resolver = frames(j).movement;
        if (lateral) resolver.lateral(worldA, measured, tangent, linked, freedoms.preferZ(), out);
        else resolver.resolve(worldA, measured, tangent, linked, out);
        return out.premul(worldA);
    }

    private static Quaterniond rotationFrame(
            Joint j, Pose a, Pose b, Quaterniondc tangent, Quaterniondc linked, Quaterniond out) {
        var worldA = a.frame();
        var measured = MEASURED.set(worldA).conjugate().mul(b.frame()).normalize();
        frames(j).rotation.resolve(worldA, measured, tangent, linked, out);
        return out.premul(worldA);
    }

    private static Quaterniond localTangent(RailPath.Sample sample, Quaterniond out) {
        var v = sample.tangent();
        return out.rotationTo(1, 0, 0, v.x, v.y, v.z);
    }

    private static Quaterniond tangentFrame(
            Quaterniondc worldA, RailPath.Sample sample, Quaterniond out) {
        return localTangent(sample, out).premul(worldA);
    }

    private static Quaterniond ring(Quaterniondc reference, Joint.Axis key) {
        var q = new Quaterniond(reference);
        if (key == RY) q.rotateZ(Math.PI / 2);
        else if (key == RZ) q.rotateY(-Math.PI / 2);
        return q;
    }

    static void joint(ProbeLineBatch lines, Joint j, boolean selected, int slot) {
        final boolean points = lines.points;
        final boolean links = lines.links;
        final boolean target = lines.target;
        final boolean axis = lines.axis;
        var panel = ProbeClient.editing();
        if (selected && panel != null && panel.slot() == slot) j = panel.preview(j);
        Pose a = ProbeClient.pose(j.a(), lines.partial), b = ProbeClient.pose(j.b(), lines.partial);
        if (a == null || b == null || (!lines.nearby(a.point()) && !lines.nearby(b.point())))
            return;
        if (links) {
            if (a.center() != null) lines.stroke(a.center(), a.point(), ProbeLineBatch.LINK);
            if (b.center() != null) lines.stroke(b.center(), b.point(), ProbeLineBatch.LINK);
            if (j.rope() == null && j.path() == null)
                lines.stroke(a.point(), b.point(), ProbeLineBatch.LINK);
        }
        if (j.rope() != null || j.radial()) {
            if (points) {
                lines.cube(a, ProbeLineBatch.A);
                lines.cube(b, ProbeLineBatch.B);
            }
            var cable = selected ? ProbeClient.cable : ProbeClient.pageCables.get(slot);
            if (j.rope() != null && (links || points) && cable != null) {
                var rope = cable.frame().points();
                var prev = a.point();
                for (int i = 1; i < rope.size(); i++) {
                    var next = i == rope.size() - 1 ? b.point() : cable.node(i, lines.partial);
                    if (links) lines.stroke(prev, next, ProbeLineBatch.LINK);
                    if (points && i < rope.size() - 1)
                        lines.stroke(
                                new Vector3d(next).add(0, -.022, 0),
                                new Vector3d(next).add(0, .022, 0),
                                ProbeLineBatch.HANDLE);
                    prev = next;
                }
            }
            if (target && selected && j.kind() == Joint.Kind.DISTANCE) {
                var delta = new Vector3d(b.point()).sub(a.point());
                if (delta.lengthSquared() > 1e-12) {
                    delta.normalize();
                    var range = j.distanceRange();
                    var end = new Vector3d(a.point()).fma(range.max(), delta);
                    lines.cube(new Pose(end, a.frame(), null), ProbeLineBatch.TARGET);
                    if (range.min() < range.max()) {
                        var start = new Vector3d(a.point()).fma(range.min(), delta);
                        lines.stroke(start, end, ProbeLineBatch.TARGET);
                        lines.cube(new Pose(start, a.frame(), null), ProbeLineBatch.TARGET);
                    }
                }
            }
            if (target && j.kind() == Joint.Kind.SPRING) {
                var direction = new Vector3d(b.point()).sub(a.point());
                if (direction.lengthSquared() > 1e-10) {
                    var tip = direction.normalize(j.drives().get(TX).target()).add(a.point());
                    lines.stroke(a.point(), tip, ProbeLineBatch.TARGET);
                }
            }
            return;
        }
        if ((j.kind() == Joint.Kind.FIXED || j.locked().size() == 6)
                && j.mount() != null
                && (points || links)) {
            var mark = ProbeClient.pose(j.mount().second(), lines.partial);
            if (mark != null && mark.point().distanceSquared(b.point()) > 1e-8) {
                if (points) lines.cube(mark, ProbeLineBatch.B);
                if (links) lines.stroke(a.point(), mark.point(), ProbeLineBatch.LINK);
            }
        }
        boolean reverse = j.b().isGround();
        Pose base = reverse ? b : a;
        int sign = reverse ? -1 : 1;
        var path = j.path();
        var editor = selected && panel != null ? panel.route() : null;
        boolean editable = editor != null && editor.editable();
        if (editor != null && editor.preview() != null) path = editor.preview();
        var limit = j.limits().get(TX);
        var freedoms = editable ? editor.previewAxes() : j.freedoms();
        var group = editable ? editor.previewGroup() : j.layers();
        var angles = axis && selected && panel != null ? panel.angleEditor() : null;
        AnglePose pose = angles == null ? null : angles.pose();
        if (pose == null && group != null && (axis || target)) {
            pose = rotationsByJoint.get(j);
            if (pose == null
                    || pose.parent != group.parent()
                    || pose.child != group.child()
                    || pose.third != group.third()) {
                pose = new AnglePose(group.parent(), group.child(), group.third());
                if (rotationsByJoint.size() >= 16) rotationsByJoint.clear();
                rotationsByJoint.put(j, pose);
            }
        }
        RailPath.Sample nearest = null;
        if (path != null) {
            var follower = reverse ? a : b;
            if (pose != null
                    || links
                    || (axis
                            && selected
                            && (!path.attitudes().isEmpty() || !freedoms.items().isEmpty()))
                    || ((axis || target) && (j.canDrive(RX) || j.canDrive(RY) || j.canDrive(RZ)))
                    || (target && j.guide() != null && j.guide().rate() != 0)) {
                var relative =
                        base.frame()
                                .transformInverse(new Vector3d(follower.point()).sub(base.point()));
                nearest = locate(j, path, relative, a, b);
            }
            if (selected && axis && path.plan() != null && !path.attitudes().isEmpty())
                rotations(lines, base, follower, path, nearest);
            path(lines, base, path, editor == null ? -1 : editor.segment());
            if (links) {
                if (nearest.error() > 1e-5)
                    lines.stroke(
                            ProbeLineBatch.local(base, nearest.point()),
                            follower.point(),
                            ProbeLineBatch.LINK);
            }
        } else if (j.kind() == Joint.Kind.GENERIC) translations(lines, j, a, b, reverse, selected);
        if (pose != null) pose.read(j, a.frame(), b.frame(), path, nearest);
        int covered = 0;
        if (selected
                && axis
                && angles == null
                && path != null
                && nearest != null
                && !freedoms.items().isEmpty())
            covered = axes(lines, a, b, path, nearest, freedoms, j, pose != null);
        if (axis || target) {
            // Detailed freedom rings above replace the generic ring for the same rotation axis.
            Quaterniond reference = null;
            for (var key : ROTATIONS) {
                var preview = angles == null ? null : angles.selectedArc(key);
                if (angles != null && preview == null) continue;
                if (angles == null
                        && (group != null
                                ? !group.uses(key)
                                : j.layers() != null
                                        || !j.canDrive(key)
                                        || j.kind() == Joint.Kind.FREE
                                                && !j.drives().containsKey(key))) continue;
                if ((covered & (1 << key.ordinal())) != 0) continue;
                Pose circle = base;
                if (pose != null) {
                    circle =
                            new Pose(
                                    path != null ? b.point() : base.point(),
                                    pose.circle(key),
                                    null);
                } else if (path != null) {
                    if (reference == null) {
                        if (freedoms.rotates()) {
                            var local = localTangent(nearest, new Quaterniond());
                            reference =
                                    rotationFrame(
                                            j,
                                            a,
                                            b,
                                            local,
                                            path.orientation(nearest.distance()),
                                            new Quaterniond());
                        } else {
                            reference = tangentFrame(a.frame(), nearest, new Quaterniond());
                        }
                    }
                    circle =
                            new Pose(
                                    ProbeLineBatch.local(base, nearest.point()),
                                    ring(reference, key),
                                    null);
                } else {
                    if (reference == null)
                        reference = rotationFrame(j, a, b, null, null, new Quaterniond());
                    circle = new Pose(base.point(), ring(reference, key), null);
                }
                int direction = pose == null ? sign : 1;
                if (axis)
                    lines.rotation(
                            circle,
                            .75,
                            AxisColors.of(key),
                            direction,
                            j.limits().get(key),
                            preview,
                            selected && angles == null);
                var d = j.drives().get(key);
                if (target && d != null && d.angularRate() == 0)
                    lines.radial(circle, direction * d.target(), ProbeLineBatch.TARGET);
            }
        }
        if (target) {
            if (j.entering()) {
                var p = ProbeLineBatch.local(base, path.at(j.guide().entry()).point());
                lines.stroke(b.point(), p, ProbeLineBatch.PENDING);
                lines.cube(new Pose(p, base.frame(), null), ProbeLineBatch.PENDING);
            } else if (j.held()
                    || ((path != null || j.kind() != Joint.Kind.GENERIC)
                            && j.drives().containsKey(TX)
                            && (j.guide() == null || j.guide().rate() == 0))) {
                double s = j.held() ? j.guide().held() : j.drives().get(TX).target();
                if (limit != null && j.guide() != null) s = Math.clamp(s, limit.min(), limit.max());
                if (j.path() == null && path != null && limit != null)
                    s = reverse ? limit.max() - s : s - limit.min();
                Vector3d p;
                if (path == null) {
                    var movement =
                            movementFrame(j, a, b, null, null, false, null, new Quaterniond());
                    p = movement.transform(new Vector3d(sign * s, 0, 0)).add(base.point());
                } else p = ProbeLineBatch.local(base, path.at(s).point());
                lines.stroke((reverse ? a : b).point(), p, ProbeLineBatch.TARGET);
            } else if (j.guide() != null && j.guide().rate() != 0) {
                var follower = reverse ? a : b;
                Vector3d dir;
                if (path != null) {
                    dir = new Vector3d(nearest.tangent());
                    base.frame().transform(dir);
                } else {
                    var movement =
                            movementFrame(j, a, b, null, null, false, null, new Quaterniond());
                    dir = movement.transform(new Vector3d(sign, 0, 0));
                }
                dir.mul(Math.signum(j.guide().rate()));
                var tip = new Vector3d(follower.point()).fma(.68, dir);
                lines.stroke(follower.point(), tip, ProbeLineBatch.TARGET);
            }
        }
        if (points) {
            if (path == null && limit == null) lines.cube(a, ProbeLineBatch.A);
            lines.cube(b, ProbeLineBatch.B);
        }
    }

    // Keep the other two measured coordinates fixed when drawing a single travel range.
    private static Vector3d travelPoint(
            Pose a, Pose b, boolean reverse, Joint.Axis key, double value, Quaterniondc frame) {
        var unit = frame.transform(new Vector3d().setComponent(key.ordinal(), 1));
        double current =
                unit.dot(
                        b.point().x - a.point().x,
                        b.point().y - a.point().y,
                        b.point().z - a.point().z);
        return new Vector3d(reverse ? a.point() : b.point())
                .fma(reverse ? current - value : value - current, unit);
    }

    private static void translations(
            ProbeLineBatch lines, Joint j, Pose a, Pose b, boolean reverse, boolean selected) {
        final boolean points = lines.points;
        final boolean track = lines.track;
        final boolean axis = lines.axis;
        final boolean target = lines.target;
        Quaterniond frame = null;
        for (var key : TRANSLATIONS) {
            if (!j.canDrive(key)) continue;
            var range = j.limits().get(key);
            if (range != null && (points || track)) {
                if (frame == null)
                    frame = movementFrame(j, a, b, null, null, false, null, new Quaterniond());
                var lo = travelPoint(a, b, reverse, key, range.min(), frame);
                var hi = travelPoint(a, b, reverse, key, range.max(), frame);
                if (track) lines.stroke(lo, hi, AxisColors.of(key));
                if (points) {
                    lines.cube(new Pose(lo, a.frame(), null), ProbeLineBatch.A);
                    lines.cube(new Pose(hi, a.frame(), null), ProbeLineBatch.B);
                }
            } else if (range == null
                    && selected
                    && axis
                    && (!j.canDrive(ROTATIONS[key.ordinal()])
                            || !j.rotationFrame().equals(j.movementFrame()))) {
                if (frame == null)
                    frame = movementFrame(j, a, b, null, null, false, null, new Quaterniond());
                var origin = reverse ? a.point() : b.point();
                var unit = frame.transform(new Vector3d().setComponent(key.ordinal(), 1));
                lines.stroke(
                        new Vector3d(origin).fma(-.55, unit),
                        new Vector3d(origin).fma(.55, unit),
                        AxisColors.of(key),
                        .009);
            }
            var motor = j.drives().get(key);
            if (target
                    && motor != null
                    && !(key == TX && (j.held() || j.guide() != null && j.guide().rate() != 0))) {
                if (frame == null)
                    frame = movementFrame(j, a, b, null, null, false, null, new Quaterniond());
                lines.stroke(
                        reverse ? a.point() : b.point(),
                        travelPoint(a, b, reverse, key, motor.target(), frame),
                        ProbeLineBatch.TARGET);
            }
        }
    }

    private static void rotations(
            ProbeLineBatch lines, Pose a, Pose b, RailPath path, RailPath.Sample near) {
        var parent = new Quaterniond();
        for (var layer : path.plan().layers()) {
            if (!layer.enabled() || layer.operation() != MotionPlan.Operation.ROTATE) continue;
            var direction = layer.axis().vector().normalize();
            int color = AxisColors.direction(direction);
            switch (layer.frame()) {
                case PARENT -> parent.transform(direction);
                case BODY_A, BODY_B, WORLD -> layer.captured().copy().transform(direction);
                case TANGENT ->
                        new Quaterniond()
                                .rotationTo(new Vector3d(1, 0, 0), near.tangent())
                                .transform(direction);
                default -> {}
            }
            parent.premul(
                    new Quaterniond()
                            .rotationAxis(
                                    layer.offset() + near.distance() * layer.gain(),
                                    direction.x,
                                    direction.y,
                                    direction.z));
            a.frame().transform(direction);
            lines.rotation(
                    new Pose(
                            b.point(),
                            new Quaterniond().rotationTo(new Vector3d(1, 0, 0), direction),
                            null),
                    .55,
                    color,
                    1,
                    null,
                    null,
                    false);
        }
    }

    private static int axes(
            ProbeLineBatch lines,
            Pose a,
            Pose b,
            RailPath path,
            RailPath.Sample sample,
            Freedoms axes,
            Joint j,
            boolean grouped) {
        boolean linear = false, angular = false;
        for (var item : axes.items()) {
            if (!item.enabled()) continue;
            if (!item.angular()) linear = true;
            else if (!grouped) angular = true;
        }
        if (!linear && !angular) return 0;
        var local = localTangent(sample, new Quaterniond());
        var linked = path.orientation(sample.distance());
        var movement =
                linear
                        ? movementFrame(j, a, b, local, linked, true, axes, new Quaterniond())
                        : null;
        var rotation = angular ? rotationFrame(j, a, b, local, linked, new Quaterniond()) : null;
        int covered = 0;
        for (var item : axes.items()) {
            if (!item.enabled()) continue;
            int i = item.angular() ? item.axis().ordinal() - 3 : item.axis().ordinal();
            if (item.angular()) {
                if (grouped) continue;
                var circle = new Pose(b.point(), ring(rotation, item.axis()), null);
                lines.rotation(
                        circle,
                        .38 + .08 * i,
                        AxisColors.of(item.axis()),
                        1,
                        item.limits(),
                        null,
                        true);
                if (lines.target) {
                    var drive = j.drives().get(item.axis());
                    if (item.control() == Freedoms.Control.POSITION)
                        lines.radial(circle, item.target(), ProbeLineBatch.TARGET);
                    else if (drive != null && drive.angularRate() == 0)
                        lines.radial(circle, drive.target(), ProbeLineBatch.TARGET);
                }
                covered |= 1 << item.axis().ordinal();
            } else {
                var d = movement.transform(new Vector3d().setComponent(i, 1));
                lines.stroke(
                        new Vector3d(b.point()).fma(-.8, d),
                        new Vector3d(b.point()).fma(.8, d),
                        AxisColors.of(item.axis()));
            }
        }
        return covered;
    }

    private static Vector3d sample(RailPath path, int i) {
        var p = path.points().get(i);
        return new Vector3d(p.x(), p.y(), p.z());
    }

    static void path(ProbeLineBatch lines, Pose a, RailPath path) {
        path(lines, a, path, -1);
    }

    private static void path(ProbeLineBatch lines, Pose a, RailPath path, int selected) {
        final boolean track = lines.track;
        final boolean points = lines.points;
        final boolean links = lines.links;
        int last = path.points().size() - 1;
        if (track) {
            var prev = ProbeLineBatch.local(a, sample(path, 0));
            for (int i : PathOutline.indices(path)) {
                var p = path.points().get(i);
                var next = a.offset(p.x(), p.y(), p.z());
                lines.stroke(prev, next, ProbeLineBatch.TRACK);
                prev = next;
            }
        }
        if (!points) return;
        if (path.plan() == null) {
            lines.cube(
                    new Pose(ProbeLineBatch.local(a, sample(path, 0)), a.frame(), null),
                    ProbeLineBatch.A);
            lines.cube(
                    new Pose(ProbeLineBatch.local(a, sample(path, last)), a.frame(), null),
                    ProbeLineBatch.B);
            return;
        }
        var shape = path.plan().path();
        var start = ProbeLineBatch.local(a, shape.start().vector());
        lines.cube(new Pose(start, a.frame(), null), ProbeLineBatch.A);
        int branches = 0;
        for (int i = 0; i < shape.segments().size(); i++) {
            var seg = shape.segments().get(i);
            var end = ProbeLineBatch.local(a, seg.end().vector());
            if (links && branches < 8)
                for (var exit : path.plan().routes().exits()) {
                    if (branches >= 8) break;
                    if (exit.at().equals(seg.id())) {
                        var next = exit.tail().getFirst();
                        lines.stroke(
                                end,
                                ProbeLineBatch.local(
                                        a,
                                        (next.first() == null ? next.end() : next.first())
                                                .vector()),
                                ProbeLineBatch.LINK);
                        branches++;
                    }
                }
            if (path.plan().routes().skipped().contains(seg.id()) && i != selected) continue;
            if (i == selected || lines.nearby(end)) {
                int color = ProbeLineBatch.HANDLE;
                lines.cube(new Pose(end, a.frame(), null), ProbeLineBatch.B);
                if (seg.first() != null) {
                    var c1 = ProbeLineBatch.local(a, seg.first().vector());
                    lines.cube(new Pose(c1, a.frame(), null), color);
                    var c2 =
                            seg.second() == null
                                    ? c1
                                    : ProbeLineBatch.local(a, seg.second().vector());
                    if (seg.second() != null) lines.cube(new Pose(c2, a.frame(), null), color);
                    if (links) {
                        lines.stroke(start, c1, color);
                        if (seg.second() != null) lines.stroke(c1, c2, color);
                        lines.stroke(c2, end, color);
                    }
                }
            }
            start = end;
        }
    }

    private JointLines() {}
}
