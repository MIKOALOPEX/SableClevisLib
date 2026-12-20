package com.mikoalopex.sableclevislib.internal;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.LoadPolicy;
import com.mikoalopex.sableclevislib.api.motion.Freedoms;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.EnumSet;

/** Per-binding coefficients. Sample only enabled motor axes, outside the hot motor write path. */
final class MotorGains {
    static final MotorGains RAW = new MotorGains(LoadPolicy.OFF);
    private final double[] factors = {1, 1, 1, 1, 1, 1};
    private final LoadPolicy policy;
    private final EnumSet<Joint.Axis> axes = EnumSet.noneOf(Joint.Axis.class);

    private MotorGains(LoadPolicy policy) {
        this.policy = policy;
    }

    static MotorGains forJoint(Joint j) {
        var policy = j.load();
        if (!policy.enabled()) return RAW;
        var result = new MotorGains(policy);
        for (var axis : j.drives().keySet()) {
            if (!(j.held() && axis == Joint.Axis.TX) && policy.appliesTo(axis))
                result.axes.add(axis);
        }
        for (var item : j.freedoms().items()) {
            if (item.enabled()
                    && item.control() != Freedoms.Control.FREE
                    && policy.appliesTo(item.axis())) result.axes.add(item.axis());
        }
        return result.axes.isEmpty() ? RAW : result;
    }

    double get(Joint.Axis key) {
        return factors[key.ordinal()];
    }

    static double scale(double value, double gain) {
        double output = value * gain;
        if (!Double.isFinite(output))
            throw Diagnostic.invalid("gain_overflow", "Motor gain overflow");
        return output;
    }

    boolean sample(
            Joint j,
            ServerSubLevel host,
            ServerSubLevel follower,
            Quaterniond tangent,
            AxisRig rig) {
        return sample(j, host, follower, tangent, rig, null, null);
    }

    boolean sample(
            Joint j,
            ServerSubLevel host,
            ServerSubLevel follower,
            Quaterniond tangent,
            AxisRig rig,
            RotationRig rotations,
            JointBasis basis) {
        if (this == RAW) return false;
        var body = follower == null ? host : follower;
        var mass = body.getMassTracker();
        if (mass == null || mass.isInvalid()) return false;
        boolean changed = false;
        for (var key : axes) {
            int i = key.ordinal();
            boolean angular = i >= 3;
            double measured = mass.getMass();
            if (angular && rotations != null) {
                var axis = new Vector3d().setComponent(i - 3, 1);
                rotations.direction(key, axis);
                if (follower != null) {
                    if (host != null) host.logicalPose().orientation().transform(axis);
                    follower.logicalPose().orientation().transformInverse(axis);
                }
                measured = axis.dot(mass.getInertiaTensor().transform(axis, new Vector3d()));
            } else if (angular) {
                var axis = new Vector3d().setComponent(i - 3, 1);
                // Transform the actual joint axis from A into the load's local coordinate space.
                if (basis != null) basis.angular().transform(axis);
                else if (rig != null && j.freedoms().rotates()) rig.angularDirection(axis);
                else if (tangent != null) tangent.transform(axis);
                else if (j.held() && j.path() != null)
                    GuideController.basis(j.path().at(j.guide().held()).tangent()).transform(axis);
                j.a().frame().transform(axis);
                if (follower != null) {
                    if (host != null) host.logicalPose().orientation().transform(axis);
                    follower.logicalPose().orientation().transformInverse(axis);
                }
                measured = axis.dot(mass.getInertiaTensor().transform(axis, new Vector3d()));
            }
            changed |= record(key, measured);
        }
        return changed;
    }

    boolean record(Joint.Axis key, double measured) {
        if (!(measured > 0) || !Double.isFinite(measured) || !axes.contains(key)) return false;
        int i = key.ordinal();
        double next = policy.factor(measured, i >= 3);
        if (Math.abs(next - factors[i]) <= 1e-5 * factors[i]) return false;
        factors[i] = next;
        return true;
    }
}
