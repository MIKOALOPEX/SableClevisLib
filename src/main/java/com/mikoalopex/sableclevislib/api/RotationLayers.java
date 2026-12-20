package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** A parent rotation and optionally a local child rotation carried by it. */
public record RotationLayers(Axis parent, Axis child, List<Band> bands, Overlap overlap) {
    public enum Overlap {
        REJECT,
        FIRST,
        LAST
    }

    /** Ordered intrinsic rotations. Continue on the nearer angular branch at a quarter turn. */
    public static final class ThreeAngles {
        private final Vector3d u, v, w, tmp = new Vector3d();
        private final Quaterniond residual = new Quaterniond();
        private final double sign;
        private double first, middle, last;

        public ThreeAngles(Axis a, Axis b, Axis c) {
            checkAxes(a, b);
            checkAxes(b, c);
            checkAxes(c, a);
            u = new Vector3d().setComponent(a.ordinal() - 3, 1);
            v = new Vector3d().setComponent(b.ordinal() - 3, 1);
            w = new Vector3d().setComponent(c.ordinal() - 3, 1);
            sign = u.cross(v, tmp).dot(w);
        }

        public void read(Quaterniondc q) {
            q.transform(w, tmp);
            double p = Math.atan2(-sign * tmp.dot(v), tmp.dot(w));
            double c = Math.asin(Math.clamp(sign * tmp.dot(u), -1, 1));
            if (Math.abs(Math.cos(c)) < 1e-6) {
                residual.identity().rotateAxis(-c, v).rotateAxis(-first, u).mul(q);
                last =
                        AngleArc.wrap(
                                2
                                        * Math.atan2(
                                                residual.x * w.x
                                                        + residual.y * w.y
                                                        + residual.z * w.z,
                                                residual.w));
                middle = c;
                return;
            }
            q.transformInverse(u, tmp);
            double t = Math.atan2(-sign * tmp.dot(v), tmp.dot(u));
            double alternate = AngleArc.wrap(Math.PI - c);
            if (cost(p + Math.PI, alternate, t + Math.PI) < cost(p, c, t)) {
                p = AngleArc.wrap(p + Math.PI);
                c = alternate;
                t = AngleArc.wrap(t + Math.PI);
            }
            first = p;
            middle = c;
            last = t;
        }

        private double cost(double p, double c, double t) {
            return Math.abs(AngleArc.wrap(p - first))
                    + Math.abs(AngleArc.wrap(c - middle))
                    + Math.abs(AngleArc.wrap(t - last));
        }

        public double first() {
            return first;
        }

        public double middle() {
            return middle;
        }

        public double last() {
            return last;
        }
    }

    /** Reusable per observer. The argument is the orientation of anchor B expressed in A. */
    public static final class Reader {
        private final Vector3d u, v, cross, work = new Vector3d();

        public Reader(Axis parent, Axis child) {
            checkAxes(parent, child);
            u = new Vector3d().setComponent(parent.ordinal() - 3, 1);
            v = child == null ? null : new Vector3d().setComponent(child.ordinal() - 3, 1);
            cross = v == null ? null : u.cross(v, new Vector3d());
        }

        // For q = P * C, q transforms C's own axis by P alone. The inverse isolates C.
        public double parentAngle(Quaterniondc q) {
            if (v == null)
                return AngleArc.wrap(
                        2 * Math.atan2(q.x() * u.x + q.y() * u.y + q.z() * u.z, q.w()));
            q.transform(v, work);
            return Math.atan2(work.dot(cross), work.dot(v));
        }

        public double childAngle(Quaterniondc q) {
            if (v == null) return 0;
            q.transformInverse(u, work);
            return Math.atan2(work.dot(cross), work.dot(u));
        }
    }

    /** An absent child stays locked at zero in this band. An explicit 0..0 is a real entry. */
    public record Band(AngleArc when, AngleArc allow, RotationLayers nested) {
        public Band(AngleArc when, AngleArc allow) {
            this(when, allow, null);
        }

        public static Band branch(AngleArc when, RotationLayers nested) {
            return new Band(when, null, Objects.requireNonNull(nested));
        }

        public Band {
            Objects.requireNonNull(when);
            if (nested != null && allow != null)
                throw Diagnostic.invalid(
                        "band_child_conflict",
                        "A band cannot use both a direct range and a child group");
            if (when.width() <= AngleArc.EPS)
                throw Diagnostic.invalid(
                        "empty_main_band", "The main axis angle band cannot be zero");
        }

        public static Band degrees(double from, double to, double min, double max) {
            return new Band(AngleArc.degrees(from, to), AngleArc.degrees(min, max));
        }
    }

    private static void checkAxes(Axis parent, Axis child) {
        if (parent == null
                || parent.ordinal() < 3
                || child == parent
                || child != null && child.ordinal() < 3)
            throw Diagnostic.invalid("same_axis", "Select different rotation axes");
    }

    public RotationLayers {
        checkAxes(parent, child);
        Objects.requireNonNull(overlap);
        bands = List.copyOf(bands);
        if (bands.isEmpty() || bands.size() > 16)
            throw Diagnostic.invalid("band_count", "Set 1 to 16 angle bands");
        if (child != null && bands.stream().noneMatch(b -> b.allow() != null || b.nested() != null))
            throw Diagnostic.invalid(
                    "follower_angle", "Set a follower angle for at least one band");
        for (int i = 0; i < bands.size(); i++) {
            var band = bands.get(i);
            if (band.nested() != null) {
                var sub = band.nested();
                if (sub.parent() != child || sub.uses(parent))
                    throw Diagnostic.invalid(
                            "child_axis",
                            "Child groups must reuse the follower axis. Use each independent rotation axis only once");
            } else if (child == null && band.allow() != null)
                throw Diagnostic.invalid("follower_axis", "Specify the follower axis");
            if (overlap != Overlap.REJECT) continue;
            for (int j = 0; j < i; j++) {
                var relation = band.when().relation(bands.get(j).when());
                if (relation == AngleArc.Relation.IDENTICAL
                        || relation == AngleArc.Relation.OVERLAPPING)
                    throw Diagnostic.invalid(
                            "band_overlap",
                            "Bands %s and %s overlap. Adjust them or choose a priority.",
                            j + 1,
                            i + 1);
            }
        }
    }

    public Axis third() {
        for (var band : bands)
            if (band.nested() != null && band.nested().child() != null)
                return band.nested().child();
        return null;
    }

    public boolean uses(Axis axis) {
        return axis != null && (axis == parent || axis == child || axis == third());
    }

    void validate(Set<Axis> open, Map<Axis, Joint.Range> limits) {
        for (var axis : Axis.values())
            if (axis.ordinal() >= 3) {
                if (open.contains(axis) != uses(axis))
                    throw Diagnostic.invalid(
                            "rotation_axes",
                            "Rotation axes do not match the angle group. Adjust it or turn off extra axes first");
                if (limits.containsKey(axis))
                    throw Diagnostic.invalid(
                            "regular_limits",
                            "Turn off regular limits first. Angle groups set their own ranges");
            }
    }

    /** A gap is a stop, not a shortcut to another component. */
    public AngleArc component(double angle) {
        return AngleArc.components(bands).stream()
                .min(Comparator.comparingDouble(a -> a.distance(angle)))
                .orElseThrow();
    }

    /** First listed band owns shared endpoints unless LAST is selected. */
    public Band at(double angle) {
        if (!Double.isFinite(angle))
            throw Diagnostic.invalid("rotation_angle", "Invalid rotation angle");
        for (int i = 0; i < bands.size(); i++) {
            var band = bands.get(overlap == Overlap.LAST ? bands.size() - 1 - i : i);
            if (band.when().contains(angle)) return band;
        }
        return null;
    }
}
