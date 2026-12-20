package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Joint.Axis;

import org.joml.Vector3dc;

/** Local axis identity is independent of camera, body pose and rotation order. */
final class AxisColors {
    static final int X = 0xFFFF0000, Y = 0xFF00FF00, Z = 0xFF0000FF, SELECTED = 0xFFFFFF00;

    private AxisColors() {}

    static int of(Axis axis) {
        return switch (axis) {
            case TX, RX -> X;
            case TY, RY -> Y;
            case TZ, RZ -> Z;
        };
    }

    /** Path layers can also specify an arbitrary local vector instead of a named axis. */
    static int direction(Vector3dc unit) {
        if (Math.abs(unit.x()) > 1 - 1e-9) return X;
        if (Math.abs(unit.y()) > 1 - 1e-9) return Y;
        if (Math.abs(unit.z()) > 1 - 1e-9) return Z;
        return 0xFFFFFFFF;
    }
}
