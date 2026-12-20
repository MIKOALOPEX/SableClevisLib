package com.mikoalopex.sableclevislib.api.motion;

import com.mikoalopex.sableclevislib.api.Anchor;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/** Resolves independent and grouped angular coordinates without changing the installation pose. */
public final class RotationFrame {
    private final AxisFrame.Resolver resolver;
    private final boolean dynamic;
    private final Quaterniond first = new Quaterniond(),
            second = new Quaterniond(),
            relative = new Quaterniond();

    public RotationFrame(Anchor a, Anchor b, AxisFrame axes) {
        resolver = new AxisFrame.Resolver(axes, a, b);
        dynamic = axes.dynamic(a);
    }

    public boolean dynamic() {
        return dynamic;
    }

    /** Remove prescribed path attitude before measuring additional rotation. */
    public void update(
            Quaterniondc tangent, Quaterniondc linked, Quaterniondc measured, Quaterniondc worldA) {
        resolver.resolve(worldA, measured, tangent, linked, first);
        if (linked == null) second.set(first);
        else second.set(linked).conjugate().mul(first);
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
