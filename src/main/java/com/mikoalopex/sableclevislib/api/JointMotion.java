package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.Joint.Drive;
import com.mikoalopex.sableclevislib.api.Joint.Guide;
import com.mikoalopex.sableclevislib.api.Joint.Kind;
import com.mikoalopex.sableclevislib.api.Joint.Range;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Immutable degrees of freedom and controllers shared by edits that only change installation.
 * Collections are copied into unmodifiable sets and maps. Cross-field compatibility is validated
 * when the motion is placed in a Joint.
 *
 * @param locked locked axes, not null
 * @param limits inclusive ranges in blocks or radians, not null
 * @param drives motors keyed by axis, not null
 * @param guide optional travel controller, or null
 * @param layers optional angle group, or null
 */
public record JointMotion(
        Set<Axis> locked,
        Map<Axis, Range> limits,
        Map<Axis, Drive> drives,
        Guide guide,
        RotationLayers layers) {
    /** Motion with no locked axes, limits, drives, guide or angle group. */
    public static final JointMotion FREE =
            new JointMotion(Set.of(), Map.of(), Map.of(), null, null);

    /**
     * Create motion settings and copy the collections into unmodifiable sets and maps.
     *
     * @param locked locked axes, not null and without null elements
     * @param limits inclusive ranges keyed by axis, not null and without null keys or values
     * @param drives motors keyed by axis, not null and without null keys or values
     * @param guide optional travel controller, or null
     * @param layers optional angle group, or null
     * @throws NullPointerException if a required collection is null or contains null
     */
    public JointMotion {
        locked = Set.copyOf(locked);
        limits = Map.copyOf(limits);
        drives = Map.copyOf(drives);
    }

    void validate(Kind kind, boolean groundFollower, boolean activeLoad) {
        if (kind == Kind.SPRING
                && (!drives.containsKey(Axis.TX) || drives.get(Axis.TX).target() < 0))
            throw Diagnostic.invalid(
                    "spring_settings",
                    "Springs need a non-negative rest length. Use Remove to delete the spring");
        if (layers != null) {
            if (kind != Kind.GENERIC)
                throw Diagnostic.invalid(
                        "unsupported_action", "This constraint does not support angle groups");
            var open = EnumSet.allOf(Axis.class);
            open.removeAll(locked);
            layers.validate(open, limits);
        }
        if (kind == Kind.DISTANCE) {
            // TX is the separation along the live line of centres of the two attachment points.
            Range span = limits.get(Axis.TX);
            if (span == null
                    || limits.size() != 1
                    || !locked.isEmpty()
                    || !drives.isEmpty()
                    || guide != null
                    || activeLoad)
                throw Diagnostic.invalid(
                        "distance_range_count", "A distance constraint accepts only one range");
            if (span.min() < 0 || span.max() <= 0)
                throw Diagnostic.invalid(
                        "negative_minimum",
                        "Minimum distance cannot be negative, and maximum distance must be greater than zero");
        } else if (kind != Kind.GENERIC && (!locked.isEmpty() || !limits.isEmpty()))
            throw Diagnostic.invalid(
                    "generic_required", "Only generic joints have configurable locks and limits");
        if (!Collections.disjoint(locked, limits.keySet())
                || !Collections.disjoint(locked, drives.keySet()))
            throw Diagnostic.invalid("locked_axis", "Axis is locked");
        for (Axis axis : drives.keySet()) {
            if (drives.get(axis).angularRate() != 0 && axis != Axis.RX)
                throw Diagnostic.invalid("angular_rate_axis", "Angular rate requires RX");
            if (!Joint.supportsMotor(kind, axis))
                throw Diagnostic.invalid("unsupported_axis", "Unsupported drive axis");
        }
        if (guide != null) {
            if (kind != Kind.GENERIC
                    || locked.contains(Axis.TX)
                    || !locked.containsAll(EnumSet.of(Axis.TY, Axis.TZ)))
                throw Diagnostic.invalid(
                        "guide_axes", "Guide requires a free TX and locked TY, TZ");
            if (guide.path() != null
                    && (layers == null && !locked.containsAll(EnumSet.of(Axis.RY, Axis.RZ))
                            || groundFollower
                            || limits.containsKey(Axis.TX)))
                throw Diagnostic.invalid(
                        "guide_body", "Use a moving B and the path's own travel limits");
            if (guide.path() != null && guide.path().settings().freedoms().rotates()) {
                if (layers != null)
                    throw Diagnostic.invalid(
                            "rotation_conflict",
                            "Independent rotation and band linkage cannot both be enabled. Disable one first");
                if (!locked.contains(Axis.RX))
                    throw Diagnostic.invalid(
                            "tangent_rotation", "Remove path-tangent rotation first");
            }
            if (guide.rate() != 0
                    && (!drives.containsKey(Axis.TX) || drives.get(Axis.TX).stiffness() == 0))
                throw Diagnostic.invalid("tracking_mode", "Speed tracking needs a position motor");
        }
    }
}
