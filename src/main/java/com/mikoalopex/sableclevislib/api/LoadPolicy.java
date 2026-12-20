package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.Set;

/** Opt-in motor gain compensation. References use Sable mass and inertia units. */
public record LoadPolicy(
        double strength, double referenceMass, double referenceInertia, Set<Joint.Axis> axes) {
    private static final Set<Joint.Axis> ALL = Set.of(Joint.Axis.values());

    /** Apply one policy to all driven axes. */
    public LoadPolicy(double strength, double referenceMass, double referenceInertia) {
        this(strength, referenceMass, referenceInertia, ALL);
    }

    public boolean appliesTo(Joint.Axis axis) {
        return enabled() && axes.contains(axis);
    }

    public boolean allAxes() {
        return axes.size() == ALL.size();
    }

    public static final LoadPolicy OFF = new LoadPolicy(0, 1, 1);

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

    public static LoadPolicy of(double strength) {
        return new LoadPolicy(strength, 1, 1);
    }

    public boolean enabled() {
        return strength > 0;
    }

    public double factor(double measured, boolean angular) {
        if (!enabled()) return 1;
        double ratio = measured / (angular ? referenceInertia : referenceMass);
        if (!(ratio > 0) || !Double.isFinite(ratio))
            throw Diagnostic.invalid("load_ratio", "Invalid load ratio");
        return Math.pow(ratio, strength);
    }
}
