package com.mikoalopex.sableclevislib.api.geometry;

import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Point;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Segment;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.List;

/**
 * Authoring helpers for building editable path definitions. Coordinates and widths use blocks in
 * the host anchor frame. Results contain ordinary editable spans with exact requested endpoints.
 */
public final class Curves {
    private Curves() {}

    /** Curve families available for authoring. */
    public enum Shape {
        /** Straight line between the endpoints. */
        LINE,
        /** Circular arc whose midpoint is offset from the chord. */
        ARC,
        /** Cubic Bezier span with an offset second control point. */
        BEZIER,
        /** Parabolic bend whose midpoint is offset from the chord. */
        PARABOLA,
        /** Cubic S-curve with peak displacement on each side of the chord. */
        S_CURVE,
        /** Periodic wave around the chord with the given amplitude and turns. */
        WAVE,
        /** Circular helix around a chord-parallel axis with the given radius and turns. */
        HELIX
    }

    /**
     * Builds an open path with one turn and a default bend. The bend direction is horizontal and
     * perpendicular to the chord, falling back to local positive x when the chord is vertical. The
     * default width is one quarter of the chord length in blocks, raised to 0.25 blocks for ARC and
     * BEZIER.
     *
     * @param shape curve family
     * @param start start point in blocks
     * @param end end point in blocks
     * @return an open path with exact endpoints
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if the endpoints are less than 1e-5 blocks apart or
     *     generated points exceed the supported coordinate bounds
     */
    public static PathDefinition between(Shape shape, Point start, Point end) {
        var delta = end.vector().sub(start.vector());
        var side = new Vector3d(delta).cross(0, 1, 0);
        if (side.lengthSquared() < 1e-10) side.set(1, 0, 0);
        double width = delta.length() * .25;
        if (shape == Shape.ARC || shape == Shape.BEZIER) width = Math.max(.25, width);
        return between(shape, start, end, side, width, 1);
    }

    /**
     * Builds an open path for a curve family. The component of {@code direction} perpendicular to
     * the chord selects the bend side and its length is ignored. The width meaning depends on the
     * shape. It is the midpoint offset for ARC and PARABOLA, the perpendicular offset of the second
     * control point for BEZIER, the peak displacement on each side for S_CURVE, the wave amplitude
     * for WAVE, and the helix radius for HELIX. WAVE and HELIX use four cubic spans per turn.
     * Negating {@code direction} moves the bend to the other side of the chord.
     *
     * @param shape curve family
     * @param start start point in blocks
     * @param end end point in blocks
     * @param direction direction whose perpendicular component selects the bend side, ignored for
     *     LINE
     * @param width positive finite bend width in blocks, ignored for LINE
     * @param turns 1 through 8 for WAVE and HELIX, exactly 1 for every other shape
     * @return an open path with exact endpoints and one span per non-periodic curve or four spans
     *     per turn for periodic curves
     * @throws NullPointerException if {@code shape}, {@code start}, {@code end}, or a required
     *     {@code direction} is null
     * @throws IllegalArgumentException if the endpoints are less than 1e-5 blocks apart, {@code
     *     turns} is out of range, the direction is non-finite or parallel to the chord for a
     *     non-LINE shape, the width is not positive and finite for a non-LINE shape, or generated
     *     points exceed the supported coordinate bounds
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
