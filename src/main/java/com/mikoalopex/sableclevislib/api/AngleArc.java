package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Positive rotation from {@code start} to {@code end} in radians. Endpoints lie from {@code
 * -Math.PI} to {@code Math.PI} inclusive. An arc that crosses the seam has {@code start} greater
 * than {@code end} and adds a full turn to its width. The seam is shared by {@code -Math.PI} and
 * {@code Math.PI}. A full turn uses {@code -Math.PI} to {@code Math.PI}, and the opposite pair is
 * rejected. The record is immutable.
 *
 * @param start start angle in radians, from {@code -Math.PI} to {@code Math.PI} inclusive
 * @param end end angle in radians, from {@code -Math.PI} to {@code Math.PI} inclusive
 */
public record AngleArc(double start, double end) {
    static final double EPS = 1e-10;

    /** Full turn from {@code -Math.PI} to {@code Math.PI}. */
    public static final AngleArc FULL = new AngleArc(-Math.PI, Math.PI);

    /** Angular relation between two arcs under a small tolerance. */
    public enum Relation {
        /** The arcs have a gap larger than the tolerance. */
        DISJOINT,
        /** The arcs meet or nearly meet within the tolerance. */
        TOUCHING,
        /** The arcs overlap or one contains the other beyond the tolerance. */
        OVERLAPPING,
        /** The arcs have equal width and center within the tolerance. */
        IDENTICAL
    }

    /**
     * Creates an arc with validated endpoints.
     *
     * @param start start angle in radians, from {@code -Math.PI} to {@code Math.PI} inclusive
     * @param end end angle in radians, from {@code -Math.PI} to {@code Math.PI} inclusive
     * @throws IllegalArgumentException if an endpoint is not finite, lies outside the inclusive
     *     range from {@code -Math.PI} to {@code Math.PI}, or starts at {@code Math.PI} and ends at
     *     {@code -Math.PI}
     */
    public AngleArc {
        if (!(Math.abs(start) <= Math.PI && Math.abs(end) <= Math.PI))
            throw Diagnostic.invalid(
                    "endpoint_angle", "Endpoint angles must be between -180 and 180 degrees");
        if (start == Math.PI && end == -Math.PI)
            throw Diagnostic.invalid("full_turn", "For a full turn, enter -180 to 180 degrees");
    }

    /**
     * Creates an arc from endpoints in degrees. Values are converted to radians before validation.
     *
     * @param start start angle in degrees
     * @param end end angle in degrees
     * @return arc with the converted endpoints
     * @throws IllegalArgumentException if an endpoint is not finite, converts outside the inclusive
     *     range from {@code -180} to {@code 180} degrees, or describes the rejected full turn from
     *     {@code 180} to {@code -180} degrees
     */
    public static AngleArc degrees(double start, double end) {
        return new AngleArc(Math.toRadians(start), Math.toRadians(end));
    }

    /**
     * Reports whether the arc crosses the seam between {@code Math.PI} and {@code -Math.PI}.
     *
     * @return {@code true} when {@code start} is greater than {@code end}
     */
    public boolean wraps() {
        return start > end;
    }

    /**
     * Returns the angular width of the arc, including a full turn when the arc wraps.
     *
     * @return width in radians, from {@code 0} to {@code 2 * Math.PI} inclusive
     */
    public double width() {
        return end - start + (wraps() ? 2 * Math.PI : 0);
    }

    /**
     * Returns the midpoint of the arc, wrapped by {@link #wrap(double)}.
     *
     * @return midpoint in radians, from {@code -Math.PI} to {@code Math.PI} inclusive
     */
    public double center() {
        return wrap(start + width() / 2);
    }

    /**
     * Returns the complement of this arc, running from {@code end} to {@code start}. A full turn
     * and a single point cannot be reversed.
     *
     * @return complementary arc
     * @throws IllegalArgumentException if the width is at most {@code 1e-10} radians or at least
     *     {@code 2 * Math.PI - 1e-10} radians
     */
    public AngleArc reverse() {
        if (width() <= EPS || width() >= 2 * Math.PI - EPS)
            throw Diagnostic.invalid(
                    "arc_not_reversible", "A full turn or a single point cannot be reversed");
        return new AngleArc(end, start);
    }

    /**
     * Wraps an angle to the inclusive range from {@code -Math.PI} to {@code Math.PI} using the IEEE
     * remainder.
     *
     * @param angle angle in radians
     * @return equivalent angle in the inclusive range, or {@code NaN} for non-finite input
     */
    public static double wrap(double angle) {
        return Math.IEEEremainder(angle, 2 * Math.PI);
    }

    /**
     * Tests whether an angle lies inside this arc. Endpoints are included with a tolerance of
     * {@code 1e-10} radians.
     *
     * @param angle angle in radians
     * @return {@code true} when the angle is inside the arc, or {@code false} for non-finite input
     */
    public boolean contains(double angle) {
        return Math.abs(wrap(angle - center())) <= width() / 2 + EPS;
    }

    /**
     * Returns the minimum angular distance from an angle to this arc. The result is {@code 0} when
     * the angle is inside.
     *
     * @param angle angle in radians
     * @return nonnegative distance in radians, or {@code NaN} for non-finite input
     */
    public double distance(double angle) {
        return Math.max(0, Math.abs(wrap(angle - center())) - width() / 2);
    }

    /**
     * Classifies the relation between this arc and another arc. The comparison uses a tolerance of
     * {@code 1e-10} radians.
     *
     * @param other arc to compare
     * @return relation between the arcs
     * @throws NullPointerException if {@code other} is null
     */
    public Relation relation(AngleArc other) {
        double separation = Math.abs(wrap(center() - other.center()));
        if (Math.abs(width() - other.width()) <= EPS && separation <= EPS)
            return Relation.IDENTICAL;
        double gap = separation - (width() + other.width()) / 2;
        if (gap > EPS) return Relation.DISJOINT;
        return gap >= -EPS ? Relation.TOUCHING : Relation.OVERLAPPING;
    }

    /** Merge touching intervals, including the pair adjacent across the seam. */
    static List<AngleArc> components(List<RotationLayers.Band> bands) {
        var parts = new ArrayList<AngleArc>();
        for (var band : bands) {
            var arc = band.when();
            if (!arc.wraps()) parts.add(arc);
            else {
                parts.add(new AngleArc(-Math.PI, arc.end));
                parts.add(new AngleArc(arc.start, Math.PI));
            }
        }
        parts.sort(Comparator.comparingDouble(AngleArc::start));
        var merged = new ArrayList<AngleArc>();
        for (var arc : parts) {
            if (merged.isEmpty() || arc.start > merged.getLast().end + EPS) merged.add(arc);
            else {
                var last = merged.removeLast();
                merged.add(new AngleArc(last.start, Math.max(last.end, arc.end)));
            }
        }
        if (merged.size() > 1
                && merged.getFirst().start <= -Math.PI + EPS
                && merged.getLast().end >= Math.PI - EPS) {
            var low = merged.removeFirst();
            var high = merged.removeLast();
            merged.add(new AngleArc(high.start, low.end));
        }
        return List.copyOf(merged);
    }
}
