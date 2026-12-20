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

/**
 * A parent rotation and optionally a local child rotation carried by it. The parent axis is
 * measured in the joint's rotation reference frame, and the child axis follows the parent rotation.
 * Bands split the parent angle into intervals that define a direct follower range, a nested group
 * for the follower axis, or no follower range. No follower range locks the follower at zero in that
 * band. Angles are radians, and the band list keeps its order for overlap priority. The record is
 * immutable.
 *
 * @param parent primary rotation axis, one of {@link Axis#RX}, {@link Axis#RY}, or {@link Axis#RZ}
 * @param child follower rotation axis carried by the parent, or {@code null} for a single-axis
 *     group. Must differ from the parent when non-null
 * @param bands one to sixteen parent-angle bands in priority order
 * @param overlap policy for overlapping parent-angle bands
 */
public record RotationLayers(Axis parent, Axis child, List<Band> bands, Overlap overlap) {
    /** Resolution policy for overlapping parent-angle bands. */
    public enum Overlap {
        /** Reject overlapping or identical bands. Touching endpoints are allowed. */
        REJECT,
        /** The first listed band owns an overlapping angle or a shared endpoint. */
        FIRST,
        /** The last listed band owns an overlapping angle or a shared endpoint. */
        LAST
    }

    /**
     * Ordered intrinsic rotations. Continue on the nearer angular branch at a quarter turn. The
     * instance keeps mutable state for later reads and is not thread-safe. The stored angles start
     * at zero. Angles are radians.
     */
    public static final class ThreeAngles {
        private final Vector3d u, v, w, tmp = new Vector3d();
        private final Quaterniond residual = new Quaterniond();
        private final double sign;
        private double first, middle, last;

        /**
         * Creates a reusable decomposer for three ordered rotation axes.
         *
         * @param a first rotation axis
         * @param b second rotation axis
         * @param c third rotation axis
         * @throws IllegalArgumentException if an axis is null, is not a rotation axis, or repeats
         */
        public ThreeAngles(Axis a, Axis b, Axis c) {
            checkAxes(a, b);
            checkAxes(b, c);
            checkAxes(c, a);
            u = new Vector3d().setComponent(a.ordinal() - 3, 1);
            v = new Vector3d().setComponent(b.ordinal() - 3, 1);
            w = new Vector3d().setComponent(c.ordinal() - 3, 1);
            sign = u.cross(v, tmp).dot(w);
        }

        /**
         * Decomposes a relative orientation and updates the stored first, middle, and last angles.
         * Near a quarter turn on the middle axis, the decomposition continues on the branch nearest
         * to the previous angles.
         *
         * @param q relative rotation quaternion, expected to be unit length
         * @throws NullPointerException if {@code q} is null
         */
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

        /**
         * Returns the first angle from the most recent {@link #read(Quaterniondc)} call.
         *
         * @return first angle in radians, from {@code -Math.PI} to {@code Math.PI} inclusive
         */
        public double first() {
            return first;
        }

        /**
         * Returns the middle angle from the most recent {@link #read(Quaterniondc)} call.
         *
         * @return middle angle in radians, from {@code -Math.PI} to {@code Math.PI} inclusive
         */
        public double middle() {
            return middle;
        }

        /**
         * Returns the last angle from the most recent {@link #read(Quaterniondc)} call.
         *
         * @return last angle in radians, from {@code -Math.PI} to {@code Math.PI} inclusive
         */
        public double last() {
            return last;
        }
    }

    /**
     * Reusable per observer. The argument is the orientation of anchor B expressed in A. Each
     * instance holds mutable scratch storage and is not thread-safe. Angles are radians, and the
     * orientation arguments are expected to be unit quaternions.
     */
    public static final class Reader {
        private final Vector3d u, v, cross, work = new Vector3d();

        /**
         * Creates a reader for a parent axis and an optional follower axis.
         *
         * @param parent primary rotation axis
         * @param child follower rotation axis, or {@code null} for one-axis reading
         * @throws IllegalArgumentException if {@code parent} is null or not a rotation axis, if
         *     {@code child} is non-null and not a rotation axis, or if the axes are equal
         */
        public Reader(Axis parent, Axis child) {
            checkAxes(parent, child);
            u = new Vector3d().setComponent(parent.ordinal() - 3, 1);
            v = child == null ? null : new Vector3d().setComponent(child.ordinal() - 3, 1);
            cross = v == null ? null : u.cross(v, new Vector3d());
        }

        // For q = P * C, q transforms C's own axis by P alone. The inverse isolates C.
        /**
         * Returns the angle around the parent axis. A configured child axis is used to isolate the
         * parent rotation. Without a child, the twist around the parent axis is extracted from the
         * quaternion.
         *
         * @param q orientation of anchor B expressed in A
         * @return parent angle in radians, from {@code -Math.PI} to {@code Math.PI} inclusive
         * @throws NullPointerException if {@code q} is null
         */
        public double parentAngle(Quaterniondc q) {
            if (v == null)
                return AngleArc.wrap(
                        2 * Math.atan2(q.x() * u.x + q.y() * u.y + q.z() * u.z, q.w()));
            q.transform(v, work);
            return Math.atan2(work.dot(cross), work.dot(v));
        }

        /**
         * Returns the angle around the follower axis after removing the parent rotation. Returns
         * zero when no child axis is configured.
         *
         * @param q orientation of anchor B expressed in A
         * @return follower angle in radians, from {@code -Math.PI} to {@code Math.PI} inclusive, or
         *     zero without a child axis
         * @throws NullPointerException if {@code q} is null
         */
        public double childAngle(Quaterniondc q) {
            if (v == null) return 0;
            q.transformInverse(u, work);
            return Math.atan2(work.dot(cross), work.dot(u));
        }
    }

    /**
     * One parent-angle interval and its follower behavior. An absent follower range stays locked at
     * zero in this band, while an explicit zero-width range is a real entry. A band cannot specify
     * both a direct follower range and a nested group.
     *
     * @param when parent-angle interval, with width greater than {@code 1e-10} radians
     * @param allow direct follower-axis interval, or {@code null} when the band has no direct range
     * @param nested nested group for the follower axis, or {@code null} when the band has no nested
     *     group
     */
    public record Band(AngleArc when, AngleArc allow, RotationLayers nested) {
        /**
         * Creates a band with an optional direct follower range and no nested group.
         *
         * @param when parent-angle interval
         * @param allow direct follower-axis interval, or {@code null}
         * @throws NullPointerException if {@code when} is null
         * @throws IllegalArgumentException if the parent interval width is not greater than {@code
         *     1e-10} radians
         */
        public Band(AngleArc when, AngleArc allow) {
            this(when, allow, null);
        }

        /**
         * Creates a band that delegates the follower axis to a nested group. The direct follower
         * range is {@code null}.
         *
         * @param when parent-angle interval
         * @param nested non-null nested group for the follower axis
         * @return branch band with the nested group
         * @throws NullPointerException if {@code when} or {@code nested} is null
         * @throws IllegalArgumentException if the parent interval width is not greater than {@code
         *     1e-10} radians
         */
        public static Band branch(AngleArc when, RotationLayers nested) {
            return new Band(when, null, Objects.requireNonNull(nested));
        }

        /**
         * Creates a validated band.
         *
         * @param when parent-angle interval
         * @param allow direct follower-axis interval, or {@code null}
         * @param nested nested group for the follower axis, or {@code null}
         * @throws NullPointerException if {@code when} is null
         * @throws IllegalArgumentException if both {@code allow} and {@code nested} are non-null or
         *     the parent interval width is not greater than {@code 1e-10} radians
         */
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

        /**
         * Creates a band with a direct follower range using degrees. Values are converted to
         * radians before validation.
         *
         * @param from parent interval start in degrees
         * @param to parent interval end in degrees
         * @param min follower range start in degrees
         * @param max follower range end in degrees
         * @return band with the converted intervals
         * @throws IllegalArgumentException if an angle is not finite, outside the inclusive range
         *     from {@code -180} to {@code 180} degrees, if the parent interval width is not greater
         *     than {@code 1e-10} radians, or if a full turn is written from {@code 180} to {@code
         *     -180} degrees
         */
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

    /**
     * Creates a validated angle group.
     *
     * @param parent primary rotation axis, one of {@link Axis#RX}, {@link Axis#RY}, or {@link
     *     Axis#RZ}
     * @param child follower rotation axis carried by the parent, or {@code null} for a single-axis
     *     group
     * @param bands one to sixteen parent-angle bands in priority order
     * @param overlap policy for overlapping parent-angle bands
     * @throws NullPointerException if {@code overlap}, {@code bands}, or an element of {@code
     *     bands} is null
     * @throws IllegalArgumentException if {@code parent} is null or not a rotation axis, if {@code
     *     child} is non-null and not a different rotation axis, if the band count is outside the
     *     range from {@code 1} to {@code 16}, if {@code child} is set and no band defines a
     *     follower range or nested group, if {@code child} is null and a band defines a follower
     *     range or nested group, if a nested group does not use the follower axis as its parent or
     *     reuses this group's parent axis, or if {@link Overlap#REJECT} is selected and two parent
     *     intervals overlap or match
     */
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

    /**
     * Returns the third rotation axis declared by the first nested group that has a follower axis.
     *
     * @return third rotation axis, or {@code null} when no nested group has a follower axis
     */
    public Axis third() {
        for (var band : bands)
            if (band.nested() != null && band.nested().child() != null)
                return band.nested().child();
        return null;
    }

    /**
     * Reports whether this group uses the given axis as its parent, follower, or third axis.
     *
     * @param axis axis to test, may be {@code null}
     * @return {@code true} when the axis is the parent, the child, or the axis from {@link
     *     #third()}
     */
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

    /**
     * Returns the merged parent-axis component closest to an angle. Touching intervals, including
     * those adjacent across the seam, are merged. Motion stops at a gap between components.
     *
     * @param angle parent-axis angle in radians
     * @return closest merged angular component
     */
    public AngleArc component(double angle) {
        return AngleArc.components(bands).stream()
                .min(Comparator.comparingDouble(a -> a.distance(angle)))
                .orElseThrow();
    }

    /**
     * Returns the band that applies at a parent-axis angle. Overlapping bands follow the {@link
     * #overlap()} policy. The first listed band owns shared endpoints unless {@link Overlap#LAST}
     * is selected.
     *
     * @param angle parent-axis angle in radians, finite
     * @return matching band, or {@code null} when the angle lies in a gap
     * @throws IllegalArgumentException if {@code angle} is not finite
     */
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
