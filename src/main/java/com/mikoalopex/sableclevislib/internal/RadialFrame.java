package com.mikoalopex.sableclevislib.internal;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;

import org.joml.Quaterniond;
import org.joml.Vector3d;

/** Orient linear X along the separation. All transverse and angular axes stay free. */
final class RadialFrame {
    private final Vector3d anchor, last = new Vector3d();
    private final Quaterniond base, frame = new Quaterniond();
    private long writes;

    RadialFrame(Anchor a) {
        anchor = a.point();
        base = a.frame();
    }

    void update(GenericConstraintHandle handle, Vector3d offset) {
        double d = offset.lengthSquared();
        if (!Double.isFinite(d))
            throw Diagnostic.invalid("separation", "Invalid attachment separation");
        if (d < 1e-16) return;
        offset.mul(1 / Math.sqrt(d));
        if (last.distanceSquared(offset) < 1e-14) return;
        last.set(offset);
        // Start from the nearer of +X and -X to avoid precision loss near a half turn.
        if (offset.x >= 0) frame.set(0, -offset.z, offset.y, 1 + offset.x);
        else frame.set(offset.y, 1 - offset.x, 0, -offset.z);
        frame.normalize().premul(base);
        handle.setFrame1(anchor, frame);
        writes++;
    }

    long writes() {
        return writes;
    }
}
