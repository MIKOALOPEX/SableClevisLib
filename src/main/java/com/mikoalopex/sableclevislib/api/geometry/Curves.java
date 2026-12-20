package com.mikoalopex.sableclevislib.api.geometry;

import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Point;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Segment;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.List;

/** Authoring only. The result contains ordinary editable spans, including exact endpoints. */
public final class Curves {
    private Curves() {}

    public enum Shape {
        LINE,
        ARC,
        BEZIER,
        PARABOLA,
        S_CURVE,
        WAVE,
        HELIX
    }

    public static PathDefinition between(Shape shape, Point start, Point end) {
        var delta = end.vector().sub(start.vector());
        var side = new Vector3d(delta).cross(0, 1, 0);
        if (side.lengthSquared() < 1e-10) side.set(1, 0, 0);
        double width = delta.length() * .25;
        if (shape == Shape.ARC || shape == Shape.BEZIER) width = Math.max(.25, width);
        return between(shape, start, end, side, width, 1);
    }

    /**
     * The component of direction perpendicular to the chord defines the bend. Width is the midpoint
     * offset for a parabola or arc, control offset for BEZIER, peak displacement for S_CURVE/WAVE,
     * and radius for HELIX. WAVE and HELIX use four cubic spans per turn. Reverse the bend by
     * negating direction.
     */
    public static PathDefinition between(
            Shape shape, Point start, Point end, Vector3dc direction, double width, int turns) {
        var d = end.vector().sub(start.vector());
        if (d.lengthSquared() < 1e-10)
            throw Diagnostic.invalid("identical_points", "The two endpoints cannot coincide");
        boolean periodic = shape == Shape.WAVE || shape == Shape.HELIX;
        if (turns < 1 || turns > (periodic ? 8 : 1))
            throw Diagnostic.invalid(
                    "turn_count", "Waves and helixes allow 1 to 8 turns. Other curves must use 1");
        if (shape == Shape.LINE) return PathDefinition.between(start, end);
        var axis = new Vector3d(d).normalize();
        var u = new Vector3d(direction).fma(-axis.dot(direction), axis);
        if (!u.isFinite() || u.lengthSquared() < 1e-14 || !Double.isFinite(width) || width <= 0)
            throw Diagnostic.invalid(
                    "parallel_direction",
                    "Specify a direction not parallel to the path and a positive width");
        u.normalize(width);
        if (periodic) return periodic(shape, start, end, d, u, axis.cross(u), turns);
        var first = start.vector().fma(1.0 / 3, d);
        var second = start.vector().fma(2.0 / 3, d);
        Segment span =
                switch (shape) {
                    case ARC -> Segment.arc(new Point(start.vector().fma(.5, d).add(u)), end);
                    case BEZIER -> Segment.bezier(new Point(first), new Point(second.add(u)), end);
                    case PARABOLA ->
                            Segment.bezier(
                                    new Point(first.fma(4.0 / 3, u)),
                                    new Point(second.fma(4.0 / 3, u)),
                                    end);
                    case S_CURVE ->
                            Segment.bezier(
                                    new Point(first.fma(Math.sqrt(12), u)),
                                    new Point(second.fma(-Math.sqrt(12), u)),
                                    end);
                    default -> throw Diagnostic.invalid("unknown_curve", "Unknown curve");
                };
        return new PathDefinition(start, List.of(span), false);
    }

    private static PathDefinition periodic(
            Shape shape, Point start, Point end, Vector3d d, Vector3d u, Vector3d v, int turns) {
        int n = turns * 4;
        var result = new ArrayList<Segment>(n);
        boolean helix = shape == Shape.HELIX;
        double k = helix ? 4.0 / 3 * Math.tan(Math.PI / 8) : Math.PI / 6;
        Vector3d previous = null;
        for (int i = 0; i <= n; i++) {
            double angle = (i % 4) * Math.PI / 2;
            double sin = Math.rint(Math.sin(angle)), cos = Math.rint(Math.cos(angle));
            var p = start.vector().fma((double) i / n, d).fma(sin, u);
            var tangent = new Vector3d(d).div(3 * n).fma(k * cos, u);
            if (helix) {
                p.fma(1 - cos, v);
                tangent.fma(k * sin, v);
            }
            if (i == n) p = end.vector();
            if (i > 0)
                result.add(
                        Segment.bezier(
                                new Point(previous),
                                new Point(new Vector3d(p).sub(tangent)),
                                i == n ? end : new Point(p)));
            previous = p.add(tangent);
        }
        return new PathDefinition(start, result, false);
    }
}
