package com.mikoalopex.sableclevislib.api.motion;

import com.mikoalopex.sableclevislib.api.Anchor;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/** Reference for independent and grouped path rotations. One instance per observer. */
public final class RotationFrame {
    private final Freedoms axes;
    private final Quaterniond basis;
    private final Quaterniond first = new Quaterniond(),
            second = new Quaterniond(),
            relative = new Quaterniond();

    public RotationFrame(Anchor a, Anchor b, Freedoms axes) {
        this.axes = axes;
        basis = axes.basis();
        if (axes.reference() == Freedoms.Reference.BODY_A) basis.premul(a.frame().conjugate());
        if (followsB()) basis.premul(b.frame().conjugate());
    }

    public boolean followsB() {
        return axes.reference() == Freedoms.Reference.BODY_B;
    }

    /** Remove the prescribed attitude before measuring any additional rotation. */
    public void update(Quaterniondc tangent, Quaterniondc linked, Quaterniondc measured) {
        switch (axes.reference()) {
            case BODY_A -> first.set(basis);
            case BODY_B -> first.set(measured).mul(basis);
            case PATH -> {
                switch (axes.frame()) {
                    case HOST -> first.set(basis);
                    case TANGENT -> first.set(tangent).mul(basis);
                    case PARENT -> first.set(linked).mul(basis);
                }
            }
        }
        second.set(linked).conjugate().mul(first);
    }

    public Quaterniondc first() {
        return first;
    }

    public Quaterniondc second() {
        return second;
    }

    public Quaterniond relative(Quaterniondc measured) {
        return relative.set(first).conjugate().mul(measured).mul(second);
    }
}
