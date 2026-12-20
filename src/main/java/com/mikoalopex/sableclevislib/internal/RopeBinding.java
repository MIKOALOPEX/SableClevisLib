package com.mikoalopex.sableclevislib.internal;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.RopeSpec;
import com.mikoalopex.sableclevislib.core.ConstraintSet.StepResult;
import com.mikoalopex.sableclevislib.core.Diagnostic;
import com.mikoalopex.sableclevislib.core.NativePair;

import dev.ryanhcode.sable.api.physics.object.rope.RopeHandle.AttachmentPoint;
import dev.ryanhcode.sable.api.physics.object.rope.RopePhysicsObject;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

/**
 * Only the native ordering changes. Public samples always run from A to B. Native one-block
 * segments are inserted and removed at START.
 */
final class RopeBinding implements LiveBinding {
    private final ServerSubLevelContainer container;
    private final NativePair pair;
    private final RopePhysicsObject rope;
    private final boolean reverse;
    private Joint source;
    private double length;
    private long writes;

    RopeBinding(ServerSubLevelContainer container, Joint j, NativePair pair) {
        this.container = container;
        this.pair = pair;
        source = j;
        reverse = j.rope().winch() == RopeSpec.End.B;
        length = j.rope().length();
        var start = j.a().world(container.getLevel()).orElseThrow().point();
        var end = j.b().world(container.getLevel()).orElseThrow().point();
        rope =
                new RopePhysicsObject(
                        initial(reverse ? end : start, reverse ? start : end, length),
                        j.rope().radius());
        try {
            container.physicsSystem().addObject(rope);
            rope.setFirstSegmentLength(first(length));
            rope.setAttachment(
                    AttachmentPoint.START,
                    (reverse ? j.b() : j.a()).point(),
                    reverse ? pair.second() : pair.first());
            rope.setAttachment(
                    AttachmentPoint.END,
                    (reverse ? j.a() : j.b()).point(),
                    reverse ? pair.first() : pair.second());
            rope.wakeUp();
        } catch (RuntimeException ex) {
            try {
                remove();
            } catch (RuntimeException cleanup) {
                ex.addSuppressed(cleanup);
            }
            throw ex;
        }
    }

    static double first(double length) {
        return length - (Math.ceil(length) - 1);
    }

    static List<Vector3d> initial(Vector3d a, Vector3d b, double length) {
        int count = (int) Math.ceil(length);
        var points = new ArrayList<Vector3d>(count + 1);
        var direction = new Vector3d(b).sub(a);
        double d = direction.length();
        if (!Double.isFinite(d))
            throw Diagnostic.invalid("rope_endpoints", "Invalid rope endpoints");
        var sag = new Vector3d();
        if (d < length && count > 1) {
            if (d > 1e-8) direction.div(d);
            else direction.set(1, 0, 0);
            sag.set(0, -1, 0).fma(direction.y, direction);
            if (sag.lengthSquared() < 1e-8) sag.set(1, 0, 0).fma(-direction.x, direction);
            sag.normalize(Math.sqrt((length - d) * (length + d)));
        }
        points.add(new Vector3d(a));
        for (int i = 1; i < count; i++) {
            double t = (first(length) + i - 1) / length;
            var point = new Vector3d(a).lerp(b, t);
            point.fma(Math.min(t, 1 - t), sag);
            points.add(point);
        }
        points.add(new Vector3d(b));
        return points;
    }

    public boolean valid() {
        return pair.valid() && rope.isActive();
    }

    public boolean reusable(Joint next) {
        return valid()
                && next.rope() != null
                && next.a().equals(source.a())
                && next.b().equals(source.b())
                && next.rope().winch() == source.rope().winch()
                && next.rope().radius() == source.rope().radius();
    }

    public void update(ServerSubLevelContainer container, Joint request) {
        source = request;
    }

    public boolean controlled() {
        return length != source.rope().target();
    }

    public double position() {
        return length;
    }

    public long frames() {
        return writes;
    }

    public void remove() {
        try {
            if (rope.isActive()) container.physicsSystem().removeObject(rope);
        } finally {
            pair.close();
        }
    }

    public StepResult step(ServerSubLevelContainer container, double dt) {
        double next = source.rope().advance(length, dt);
        if (next == length) return StepResult.CONTINUE;
        resize(rope, next, source, reverse ? pair.first() : pair.second());
        length = next;
        writes++;
        return controlled() ? StepResult.CONTINUE : StepResult.APPLY;
    }

    static void resize(RopePhysicsObject rope, double next, Joint source, ServerSubLevel follower) {
        int size = (int) Math.ceil(next) + 1;
        if (rope.getPoints().size() < size) rope.updatePose();
        var points = rope.getPoints();
        boolean changed = points.size() != size;
        while (points.size() < size) {
            var start = points.getFirst();
            var insertion = new Vector3d(start).sub(points.get(1));
            if (insertion.lengthSquared() < 1e-12) insertion.set(0, 1, 0);
            insertion.normalize(points.size() + 1 == size ? first(next) : 1);
            rope.addPoint(insertion.add(start));
        }
        while (points.size() > size) rope.removeFirstPoint();
        if (changed)
            rope.setAttachment(
                    AttachmentPoint.END,
                    (source.rope().winch() == RopeSpec.End.B ? source.a() : source.b()).point(),
                    follower);
        rope.setFirstSegmentLength(first(next));
        rope.wakeUp();
    }

    public List<Vector3d> points(int maxPoints) {
        var samples = snapshot(rope, maxPoints);
        return reverse ? samples.reversed() : samples;
    }

    static List<Vector3d> snapshot(RopePhysicsObject rope, int maxPoints) {
        if (maxPoints < 2 || !rope.isActive()) return List.of();
        // getPoints exposes the last pose read from the native handle.
        rope.updatePose();
        var points = rope.getPoints();
        int count = Math.min(maxPoints, points.size());
        if (count < 2) return List.of();
        var copy = new ArrayList<Vector3d>(count);
        for (int i = 0; i < count; i++)
            copy.add(
                    new Vector3d(points.get((int) ((long) i * (points.size() - 1) / (count - 1)))));
        return List.copyOf(copy);
    }
}
