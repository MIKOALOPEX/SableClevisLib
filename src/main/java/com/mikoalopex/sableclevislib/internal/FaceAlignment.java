package com.mikoalopex.sableclevislib.internal;

import com.mikoalopex.sableclevislib.api.Attraction;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.core.NativePair;

import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.EnumSet;

/**
 * Swing the flipped B normal onto A without coupling translation or twist to the pull direction.
 */
final class FaceAlignment {
    private final GenericConstraintHandle angular;
    private final Vector3d anchor;
    private final Quaterniond start, end, current = new Quaterniond();
    private final double duration;
    private double elapsed;
    private long writes;

    FaceAlignment(NativePair pair, Joint joint, Attraction pull) {
        var a = joint.a();
        var b = joint.b();
        anchor = a.point();
        boolean exact = pull.mode() == Attraction.Mode.EXACT;
        var flipped = exact ? pull.matingFrame(a, b) : b.frame().rotateY(Math.PI);
        // Begin with coincident frames even when both players picked the same side.
        start = new Quaterniond(flipped);
        if (pair.second() != null) start.premul(pair.second().logicalPose().orientation());
        if (pair.first() != null)
            start.premul(new Quaterniond(pair.first().logicalPose().orientation()).conjugate());
        start.normalize();
        var from = start.transformPositiveX(new Vector3d());
        var to = a.frame().transformPositiveX(new Vector3d());
        end = exact ? a.frame() : new Quaterniond().rotationTo(from, to).mul(start).normalize();
        // Even an immediate pull must not give the angular solver a half-turn in a single step.
        duration =
                Math.abs(start.dot(end)) >= 1 - 1e-12
                        ? 0
                        : Math.max(pull.approachTicks(), 2) / 20.0;
        var locked = EnumSet.of(ConstraintJointAxis.ANGULAR_Y, ConstraintJointAxis.ANGULAR_Z);
        if (exact) locked.add(ConstraintJointAxis.ANGULAR_X);
        angular =
                pair.add(
                        new GenericConstraintConfiguration(
                                anchor, b.point(), start, flipped, locked));
        angular.setContactsEnabled(joint.contacts());
    }

    void step(double dt) {
        if (elapsed >= duration) return;
        elapsed = Math.min(duration, elapsed + dt);
        double t = elapsed / duration;
        start.slerp(end, t * t * (3 - 2 * t), current);
        angular.setFrame1(anchor, current);
        writes++;
    }

    long writes() {
        return writes;
    }
}
