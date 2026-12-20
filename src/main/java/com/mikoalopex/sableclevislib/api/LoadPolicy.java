package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.Set;

/**
 * Immutable opt-in motor gain compensation. References use Sable mass and inertia units. Enabled
 * policies multiply motor stiffness and damping by the measured load ratio raised to the adaptation
 * strength.
 *
 * @param strength adaptation exponent from zero to one, zero disables adaptation
 * @param referenceMass positive reference mass in Sable mass units
 * @param referenceInertia positive reference moment of inertia in Sable inertia units
 * @param axes non-empty axes that use this policy, not null
 */
public record LoadPolicy(
        double strength, double referenceMass, double referenceInertia, Set<Joint.Axis> axes) {
    private static final Set<Joint.Axis> ALL = Set.of(Joint.Axis.values());

    /**
     * Create a policy for all axes using the supplied reference mass and moment of inertia.
     *
     * @param strength adaptation exponent from zero to one
     * @param referenceMass positive reference mass
     * @param referenceInertia positive reference inertia
     * @throws IllegalArgumentException if strength, referenceMass or referenceInertia is invalid
     */
    public LoadPolicy(double strength, double referenceMass, double referenceInertia) {
        this(strength, referenceMass, referenceInertia, ALL);
    }

    /**
     * Report whether adaptation is enabled and this policy lists the axis.
     *
     * @param axis axis to test, not null
     * @return true when the policy applies to the axis
     */
    public boolean appliesTo(Joint.Axis axis) {
        return enabled() && axes.contains(axis);
    }

    /**
     * Report whether every axis is listed, regardless of whether adaptation is enabled.
     *
     * @return true when all six axes are listed
     */
    public boolean allAxes() {
        return axes.size() == ALL.size();
    }

    /** Disabled policy with zero strength, unit references and all axes listed. */
    public static final LoadPolicy OFF = new LoadPolicy(0, 1, 1);

    /**
     * Validate and create a load policy.
     *
     * @param strength adaptation exponent from zero to one
     * @param referenceMass positive reference mass in Sable mass units
     * @param referenceInertia positive reference moment of inertia in Sable inertia units
     * @param axes non-empty axes that use this policy, not null and without null elements
     * @throws NullPointerException if axes is null or contains null
     * @throws IllegalArgumentException if axes is empty, strength is non-finite or outside zero to
     *     one, or a reference is non-positive or non-finite
     */
    public LoadPolicy {
        axes = Set.copyOf(axes);
        if (axes.isEmpty()) throw Diagnostic.invalid("load_axis", "Select at least one load axis");
        if (!Double.isFinite(strength) || strength < 0 || strength > 1)
            throw Diagnostic.invalid(
                    "adaptation_strength", "Adaptation strength must be between 0% and 100%");
        if (!(referenceMass > 0 && referenceInertia > 0)
                || !Double.isFinite(referenceMass)
                || !Double.isFinite(referenceInertia))
            throw Diagnostic.invalid(
                    "reference_mass",
                    "Reference mass and moment of inertia must be finite positive numbers");
    }

    /**
     * Create a policy for all axes with unit reference mass and inertia.
     *
     * @param strength adaptation exponent from zero to one
     * @return policy for all axes
     * @throws IllegalArgumentException if strength is non-finite or outside zero to one
     */
    public static LoadPolicy of(double strength) {
        return new LoadPolicy(strength, 1, 1);
    }

    /**
     * Report whether adaptation is enabled.
     *
     * @return true when strength is greater than zero
     */
    public boolean enabled() {
        return strength > 0;
    }

    /**
     * Compute the motor gain multiplier for a measured load. The multiplier is the measured ratio
     * to the selected reference raised to the adaptation strength.
     *
     * @param measured measured mass or moment of inertia in Sable units
     * @param angular true to compare against reference inertia, false to compare against reference
     *     mass
     * @return multiplier for motor stiffness and damping, one when the policy is disabled
     * @throws IllegalArgumentException if the policy is enabled and the load ratio is not positive
     *     and finite
     */
    public double factor(double measured, boolean angular) {
        if (!enabled()) return 1;
        double ratio = measured / (angular ? referenceInertia : referenceMass);
        if (!(ratio > 0) || !Double.isFinite(ratio))
            throw Diagnostic.invalid("load_ratio", "Invalid load ratio");
        return Math.pow(ratio, strength);
    }
}
