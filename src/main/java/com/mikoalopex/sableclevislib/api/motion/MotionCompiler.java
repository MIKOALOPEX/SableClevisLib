package com.mikoalopex.sableclevislib.api.motion;

import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Kind;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Runs on definition changes only. One scalar travel coordinate drives all linked layers. */
final class MotionCompiler {
    static RailPath compile(MotionPlan plan) {
        return compile(plan, 1, List.of());
    }

    static RailPath compile(MotionPlan plan, int minimum, List<MotionPlan.Transform> transforms) {
        return compile(plan, minimum, transforms, null);
    }

    static RailPath compile(
            MotionPlan plan, int minimum, List<MotionPlan.Transform> transforms, int[] ends) {
        var shape = plan.routes().active(plan.path());
        var source = new ArrayList<Vector3d>();
        source.add(shape.start().vector());
        double angular =
                plan.layers().stream()
                        .filter(l -> l.enabled() && l.operation() == MotionPlan.Operation.ROTATE)
                        .mapToDouble(l -> Math.abs(l.gain()))
                        .sum();
        for (int i = 0; i < shape.segments().size(); i++) {
            var fn = shape.evaluator(i);
            var kind = shape.segments().get(i).kind();
            int n = kind == Kind.LINE ? 1 : kind == Kind.ARC ? 104 : 128;
            n = Math.max(n, minimum);
            if (angular > 0) {
                double length = 0;
                var prev = fn.apply(0);
                for (int j = 1; j <= 16; j++) {
                    var p = fn.apply(j / 16.0);
                    length += p.distance(prev);
                    prev = p;
                }
                n = Math.max(n, (int) Math.ceil(angular * length * 12));
            }
            if (n > 4097 - source.size())
                throw Diagnostic.invalid("path_resolution", "Path resolution exceeds 4096 spans");
            for (int j = 1; j <= n; j++) source.add(fn.apply((double) j / n));
            if (ends != null) ends[i + 1] = source.size() - 1;
        }
        var table = new ArrayList<RailPath.Point>(source.size());
        boolean oriented =
                !transforms.isEmpty()
                        || plan.layers().stream()
                                .anyMatch(
                                        layer ->
                                                layer.enabled()
                                                        && layer.operation()
                                                                == MotionPlan.Operation.ROTATE);
        var rotations = new ArrayList<RailPath.Attitude>();
        double s = 0;
        int last = source.size() - 1;
        for (int i = 0; i <= last; i++) {
            var p = source.get(i);
            if (i > 0) {
                double ds = p.distance(source.get(i - 1));
                if (ds < 1e-7)
                    throw Diagnostic.invalid("coincident_nodes", "Coincident path nodes");
                s += ds;
            }
            var left = source.get(i == 0 ? shape.closed() ? last - 1 : 0 : i - 1);
            var right = source.get(i == last ? shape.closed() ? 1 : last : i + 1);
            var tangent = right.sub(left, new Vector3d());
            if (tangent.lengthSquared() < 1e-16)
                throw Diagnostic.invalid("undefined_tangent", "Undefined tangent");
            var pose = plan.evaluate(p, tangent.normalize(), s);
            for (var transform : transforms)
                pose = Objects.requireNonNull(transform.apply(pose, new Vector3d(tangent), s));
            var v = pose.point();
            table.add(new RailPath.Point(v.x, v.y, v.z, 0));
            if (oriented) rotations.add(new RailPath.Attitude(pose.orientation()));
        }
        if (shape.closed()
                && !rotations.isEmpty()
                && Math.abs(rotations.getFirst().copy().dot(rotations.getLast().copy())) < .999999)
            throw Diagnostic.invalid("rotation_seam", "Rotation must meet at the closed seam");
        return new RailPath(
                table,
                shape.closed(),
                transforms.isEmpty() ? plan : null,
                rotations,
                RailPath.Settings.from(plan));
    }

    private MotionCompiler() {}
}
