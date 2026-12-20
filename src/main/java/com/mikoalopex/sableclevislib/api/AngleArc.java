package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Positive rotation from start to end in radians. The seam is shared by -pi and pi. */
public record AngleArc(double start, double end) {
    static final double EPS = 1e-10;
    public static final AngleArc FULL = new AngleArc(-Math.PI, Math.PI);

    public enum Relation {
        DISJOINT,
        TOUCHING,
        OVERLAPPING,
        IDENTICAL
    }

    public AngleArc {
        if (!(Math.abs(start) <= Math.PI && Math.abs(end) <= Math.PI))
            throw Diagnostic.invalid(
                    "endpoint_angle", "Endpoint angles must be between -180 and 180 degrees");
        if (start == Math.PI && end == -Math.PI)
            throw Diagnostic.invalid("full_turn", "For a full turn, enter -180 to 180 degrees");
    }

    public static AngleArc degrees(double start, double end) {
        return new AngleArc(Math.toRadians(start), Math.toRadians(end));
    }

    public boolean wraps() {
        return start > end;
    }

    public double width() {
        return end - start + (wraps() ? 2 * Math.PI : 0);
    }

    public double center() {
        return wrap(start + width() / 2);
    }

    public AngleArc reverse() {
        if (width() <= EPS || width() >= 2 * Math.PI - EPS)
            throw Diagnostic.invalid(
                    "arc_not_reversible", "A full turn or a single point cannot be reversed");
        return new AngleArc(end, start);
    }

    public static double wrap(double angle) {
        return Math.IEEEremainder(angle, 2 * Math.PI);
    }

    public boolean contains(double angle) {
        return Math.abs(wrap(angle - center())) <= width() / 2 + EPS;
    }

    public double distance(double angle) {
        return Math.max(0, Math.abs(wrap(angle - center())) - width() / 2);
    }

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
