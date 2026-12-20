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
import com.mikoalopex.sableclevislib.api.motion.Freedoms;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan;
import com.mikoalopex.sableclevislib.api.motion.PathTracker;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.IdentityHashMap;

/**
 * Draws joint, route, guide, and motion-limit overlays and owns their reusable per-joint trackers.
 */
final class JointLines {
    private static final Joint.Axis[] TRANSLATIONS = {TX, TY, TZ};
    private static final Joint.Axis[] ROTATIONS = {RX, RY, RZ};
    // One local continuation per displayed joint. A route may have several followers.
    private static final IdentityHashMap<Joint, PathTracker> followers = new IdentityHashMap<>();
    private static final IdentityHashMap<Joint, AnglePose> rotationsByJoint =
            new IdentityHashMap<>();

    static void reset() {
        followers.clear();
        rotationsByJoint.clear();
    }

    static RailPath.Sample locate(Joint joint, RailPath path, Vector3d relative) {
        if (path != joint.path()) return path.project(relative, Double.NaN);
        if (joint.held() || joint.entering()) {
            var at = path.at(joint.held() ? joint.guide().held() : joint.guide().entry());
            return new RailPath.Sample(
                    at.distance(), at.point(), at.tangent(), at.point().distance(relative));
        }
        var tracker = followers.get(joint);
        if (tracker == null) {
            if (followers.size() >= 16) followers.clear();
            tracker = new PathTracker(path);
            followers.put(joint, tracker);
        }
        tracker.update(relative, Double.NaN);
        return tracker.snapshot();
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
        if (editor != null && editor.preview() != null) path = editor.preview();
        var limit = j.limits().get(TX);
        var freedoms = editor == null ? j.freedoms() : editor.previewAxes();
        var group = editor == null ? j.layers() : editor.previewGroup();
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
                nearest = locate(j, path, relative);
            }
            if (selected && axis && path.plan() != null && !path.attitudes().isEmpty())
                rotations(lines, base, follower, path, nearest);
            if (selected && axis && angles == null && !freedoms.items().isEmpty())
                axes(lines, base, follower, path, nearest, freedoms, j);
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
        if (axis || target)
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
                Pose circle = base;
                if (pose != null) {
                    circle =
                            new Pose(
                                    path != null ? b.point() : base.point(),
                                    pose.circle(key),
                                    null);
                } else if (path != null) {
                    var near = nearest;
                    circle =
                            new Pose(
                                    ProbeLineBatch.local(base, near.point()),
                                    new Quaterniond(base.frame())
                                            .mul(
                                                    new Quaterniond()
                                                            .rotationTo(
                                                                    new Vector3d(1, 0, 0),
                                                                    near.tangent())),
                                    null);
                } else if (key != RX) {
                    var q = new Quaterniond(base.frame());
                    if (key == RY) q.rotateZ(Math.PI / 2);
                    else q.rotateY(-Math.PI / 2);
                    circle = new Pose(base.point(), q, null);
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
                var p =
                        path == null
                                ? base.offset(sign * s, 0, 0)
                                : ProbeLineBatch.local(base, path.at(s).point());
                lines.stroke((reverse ? a : b).point(), p, ProbeLineBatch.TARGET);
            } else if (j.guide() != null && j.guide().rate() != 0) {
                var follower = reverse ? a : b;
                Vector3d dir = new Vector3d(sign, 0, 0);
                if (path != null) dir.set(nearest.tangent());
                base.frame().transform(dir).mul(Math.signum(j.guide().rate()));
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
            Pose a, Pose b, boolean reverse, Joint.Axis key, double value) {
        var unit = a.frame().transform(new Vector3d().setComponent(key.ordinal(), 1));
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
        for (var key : TRANSLATIONS) {
            if (!j.canDrive(key)) continue;
            var range = j.limits().get(key);
            if (range != null && (points || track)) {
                var lo = travelPoint(a, b, reverse, key, range.min());
                var hi = travelPoint(a, b, reverse, key, range.max());
                if (track) lines.stroke(lo, hi, AxisColors.of(key));
                if (points) {
                    lines.cube(new Pose(lo, a.frame(), null), ProbeLineBatch.A);
                    lines.cube(new Pose(hi, a.frame(), null), ProbeLineBatch.B);
                }
            } else if (range == null && selected && axis && !j.canDrive(ROTATIONS[key.ordinal()])) {
                var origin = reverse ? a.point() : b.point();
                var unit = a.frame().transform(new Vector3d().setComponent(key.ordinal(), 1));
                lines.stroke(
                        new Vector3d(origin).fma(-.55, unit),
                        new Vector3d(origin).fma(.55, unit),
                        AxisColors.of(key),
                        .009);
            }
            var motor = j.drives().get(key);
            if (target
                    && motor != null
                    && !(key == TX && (j.held() || j.guide() != null && j.guide().rate() != 0)))
                lines.stroke(
                        reverse ? a.point() : b.point(),
                        travelPoint(a, b, reverse, key, motor.target()),
                        ProbeLineBatch.TARGET);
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

    private static void axes(
            ProbeLineBatch lines,
            Pose a,
            Pose b,
            RailPath path,
            RailPath.Sample sample,
            Freedoms axes,
            Joint j) {
        var tangent =
                new Quaterniond()
                        .rotationTo(
                                1,
                                0,
                                0,
                                sample.tangent().x,
                                sample.tangent().y,
                                sample.tangent().z);
        var frame =
                switch (axes.frame()) {
                    case HOST -> new Quaterniond();
                    case PARENT -> path.orientation(sample.distance());
                    case TANGENT -> new Quaterniond(tangent);
                };
        // Convert both body-local conventions to world coordinates before drawing the arc.
        switch (axes.reference()) {
            case PATH -> frame.premul(a.frame());
            case BODY_A -> frame.set(a.frame()).mul(j.a().frame().conjugate());
            case BODY_B -> frame.set(b.frame()).mul(j.b().frame().conjugate());
        }
        frame.mul(axes.basis());
        for (var item : axes.items()) {
            if (!item.enabled()) continue;
            int i = item.angular() ? item.axis().ordinal() - 3 : item.axis().ordinal();
            if (item.angular()) {
                var q = new Quaterniond(frame);
                if (i == 1) q.rotateZ(Math.PI / 2);
                if (i == 2) q.rotateY(-Math.PI / 2);
                var circle = new Pose(b.point(), q, null);
                lines.rotation(
                        circle,
                        .38 + .08 * i,
                        AxisColors.of(item.axis()),
                        1,
                        item.limits(),
                        null,
                        true);
                if (lines.target && item.control() == Freedoms.Control.POSITION)
                    lines.radial(circle, item.target(), ProbeLineBatch.TARGET);
            } else {
                var d = tangent.transform(new Vector3d().setComponent(i, 1));
                a.frame().transform(d);
                lines.stroke(
                        new Vector3d(b.point()).fma(-.8, d),
                        new Vector3d(b.point()).fma(.8, d),
                        AxisColors.of(item.axis()));
            }
        }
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
