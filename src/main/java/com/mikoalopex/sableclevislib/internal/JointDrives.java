package com.mikoalopex.sableclevislib.internal;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.RX;

import com.mikoalopex.sableclevislib.api.Joint;

import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;

import org.joml.Quaterniond;

/** Native motor tuning and angular position references. No body forces are injected. */
final class JointDrives {
    private double gain = 1;
    private boolean dirty;

    void retune(double scale) {
        if (gain != scale) dirty = true;
        gain = scale;
    }

    private double reference = Double.NaN;
    private long writes;

    long writes() {
        return writes;
    }

    static double advance(
            double previous, double measured, double rate, double dt, Joint.Range limit) {
        double lead =
                Double.isNaN(previous) ? 0 : Math.IEEEremainder(previous - measured, 2 * Math.PI);
        double next = measured + Math.clamp(lead + dt * rate, -Math.PI / 3, Math.PI / 3);
        if (limit != null) return Math.clamp(next, limit.min(), limit.max());
        return Math.IEEEremainder(next, 2 * Math.PI);
    }

    void spin(
            Joint j,
            PhysicsConstraintHandle handle,
            ServerSubLevelContainer world,
            double s,
            double dt) {
        var motor = j.drives().get(RX);
        var a = j.a().world(world.getLevel()).orElseThrow();
        var b = j.b().world(world.getLevel()).orElseThrow();
        Quaterniond relative = a.frame().conjugate().mul(b.frame());
        if (j.path() != null) {
            var q = GuideController.basis(j.path().at(s).tangent());
            relative =
                    new Quaterniond(q)
                            .conjugate()
                            .mul(relative)
                            .mul(j.path().orientation(s).invert())
                            .mul(q);
        }
        double measured = Math.IEEEremainder(2 * Math.atan2(relative.x, relative.w), 2 * Math.PI);
        double next = advance(reference, measured, motor.angularRate(), dt, j.limits().get(RX));
        if (!dirty && reference == next) return;
        dirty = false;
        reference = next;
        handle.setMotor(
                ConstraintJointAxis.ANGULAR_X,
                next,
                MotorGains.scale(motor.stiffness(), gain),
                MotorGains.scale(motor.damping(), gain),
                motor.cap() > 0,
                motor.cap());
        writes++;
    }
}
