package com.mikoalopex.sableclevislib.internal;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.core.ConstraintSet.StepResult;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;

import org.joml.Vector3d;

import java.util.List;

/** Owns the native handles for one live request and reports changes after a physics step. */
public interface LiveBinding {
    boolean valid();

    boolean reusable(Joint next);

    void update(ServerSubLevelContainer container, Joint next);

    /** A null drive restores the declaration. A NaN rate selects position mode. */
    default void runtimeMotor(Joint.Axis axis, Joint.Drive drive, double rate) {
        throw new IllegalArgumentException("Binding has no motor");
    }

    boolean controlled();

    StepResult step(ServerSubLevelContainer container, double dt);

    void remove();

    double position();

    /** Optional travel seed for a new handle on the same path and anchors. */
    default double continuation(Joint next) {
        return Double.NaN;
    }

    default List<Vector3d> points(int maxPoints) {
        return List.of();
    }

    default double gain(Joint.Axis axis) {
        return 1;
    }

    default long frames() {
        return 0;
    }

    default long motors() {
        return 0;
    }

    default long transitions() {
        return 0;
    }
}
