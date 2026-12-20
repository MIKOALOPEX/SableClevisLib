package com.mikoalopex.sableclevislib.internal;

import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.ANGULAR_X;
import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.ANGULAR_Y;
import static dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis.ANGULAR_Z;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.motion.Freedoms;
import com.mikoalopex.sableclevislib.api.motion.Freedoms.Item;
import com.mikoalopex.sableclevislib.api.motion.RotationFrame;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.function.DoubleSupplier;

/** Per-binding native coordinates. Angular and travel bases need not coincide. */
final class AxisRig {
    private final GenericConstraintHandle travel;
    private final GenericConstraintHandle angular;
    private final Freedoms axes;
    private final RotationFrame frame;
    private final Quaterniond aFrame = new Quaterniond(), bFrame = new Quaterniond();
    private final Vector3d aPosition, bPosition;
    private final Quaterniond first = new Quaterniond(), second = new Quaterniond();
    private final List<Item> channels, dynamic;
    private final Quaterniond heldTangent, heldAttitude;
    private final boolean dynamicFrame;
    private final double[] references;
    private final boolean linearSpeed, angularSpeed;
    private final Joint joint;
    private long writes, frames;
    private boolean initialized;

    static GenericConstraintConfiguration angularConfiguration(Joint j) {
        var locks = EnumSet.of(ANGULAR_X, ANGULAR_Y, ANGULAR_Z);
        boolean constrained = false;
        for (var item : j.freedoms().items()) {
            if (!item.enabled() || !item.angular()) continue;
            locks.remove(Binding.axis(item.axis()));
            constrained |= item.limits() != null || item.control() != Freedoms.Control.FREE;
        }
        if (!constrained && locks.isEmpty()) return null;
        return new GenericConstraintConfiguration(
                j.a().point(), j.b().point(), j.a().frame(), j.b().frame(), locks);
    }

    AxisRig(
            Joint j,
            GenericConstraintHandle travel,
            GenericConstraintHandle angular,
            Quaterniond measured,
            Quaterniond worldA,
            DoubleSupplier initialTravel) {
        this.joint = j;
        aPosition = j.a().point();
        bPosition = j.b().point();
        this.travel = travel;
        this.angular = angular;
        axes = j.freedoms();
        frame = new RotationFrame(j.a(), j.b(), j.rotationFrame());
        dynamicFrame = frame.dynamic() && axes.rotates();
        heldTangent =
                j.held() ? GuideController.basis(j.path().at(j.guide().held()).tangent()) : null;
        heldAttitude = j.held() ? j.path().orientation(j.guide().held()) : null;
        channels =
                axes.channels(
                        axis -> {
                            double distance =
                                    j.held() ? j.guide().held() : initialTravel.getAsDouble();
                            var linked = j.path().orientation(distance);
                            frame.update(
                                    GuideController.basis(j.path().at(distance).tangent()),
                                    linked,
                                    measured,
                                    worldA);
                            return coordinate(axis, 0, null, frame.relative(measured));
                        });
        dynamic =
                channels.stream()
                        .filter(
                                i ->
                                        i.enabled()
                                                && (i.control() == Freedoms.Control.SPEED
                                                        || i.control() == Freedoms.Control.FOLLOW))
                        .toList();
        references = new double[dynamic.size()];
        Arrays.fill(references, Double.NaN);
        angularSpeed =
                dynamic.stream().anyMatch(i -> measured(i).ordinal() >= Joint.Axis.RX.ordinal());
        linearSpeed =
                dynamic.stream()
                        .anyMatch(
                                i -> measured(i) == Joint.Axis.TY || measured(i) == Joint.Axis.TZ);
        for (var item : channels) {
            if (!item.enabled()) continue;
            var h = item.angular() ? angular : travel;
            var limit = item.limits();
            if (limit != null) h.setLimit(Binding.axis(item.axis()), limit.min(), limit.max());
            if (item.control() == Freedoms.Control.POSITION) motor(item, item.target());
        }
    }

    boolean dynamicFrame() {
        return dynamicFrame && (angular != null || angularSpeed);
    }

    void update(
            Quaterniond tangent,
            Quaterniond linked,
            Quaterniond measured,
            Quaterniond worldA,
            Quaterniond linear) {
        if (heldTangent != null) {
            tangent = heldTangent;
            linked = heldAttitude;
        }
        if (linearSpeed) travelFrame.set(linear == null ? tangent : linear);
        if (angular == null && !angularSpeed) return;
        frame.update(tangent, linked, measured, worldA);
        var h = frame.first();
        var target = frame.second();
        if (angular == null) {
            first.set(h);
            second.set(target);
            return;
        }
        if (!initialized || Math.abs(first.dot(h)) < 1 - 1e-13) {
            first.set(h);
            var a = joint.a();
            angular.setFrame1(aPosition, aFrame.set(a.qx(), a.qy(), a.qz(), a.qw()).mul(h));
            frames++;
        }
        if (!initialized || Math.abs(second.dot(target)) < 1 - 1e-13) {
            second.set(target);
            var b = joint.b();
            angular.setFrame2(bPosition, bFrame.set(b.qx(), b.qy(), b.qz(), b.qw()).mul(target));
            frames++;
        }
        initialized = true;
    }

    private final RailPath.Cursor cursor = new RailPath.Cursor();
    private final Quaterniond travelFrame = new Quaterniond(), relativeScratch = new Quaterniond();

    private MotorGains gains = MotorGains.RAW;

    void angularDirection(Vector3d vector) {
        first.transform(vector);
    }

    void retune(MotorGains gains) {
        this.gains = gains;
        for (var item : axes.items())
            if (item.enabled() && item.control() == Freedoms.Control.POSITION)
                motor(item, item.target());
        for (int i = 0; i < dynamic.size(); i++)
            if (Double.isFinite(references[i])) motor(dynamic.get(i), references[i]);
    }

    private void motor(Item item, double reference) {
        var h = item.angular() ? angular : travel;
        double gain = gains.get(item.axis());
        h.setMotor(
                Binding.axis(item.axis()),
                reference,
                MotorGains.scale(item.stiffness(), gain),
                MotorGains.scale(item.damping(), gain),
                item.cap() > 0,
                item.cap());
        writes++;
    }

    private static Joint.Axis measured(Item i) {
        return i.control() == Freedoms.Control.FOLLOW ? i.input() : i.axis();
    }

    private static double coordinate(
            Joint.Axis axis, double travel, Vector3d position, Quaterniond q) {
        return switch (axis) {
            case TX -> travel;
            case TY -> position.y;
            case TZ -> position.z;
            default -> {
                double component =
                        switch (axis) {
                            case RX -> q.x;
                            case RY -> q.y;
                            default -> q.z;
                        };
                yield Math.IEEEremainder(2 * Math.atan2(component, q.w), 2 * Math.PI);
            }
        };
    }

    boolean angularSpeed() {
        return angularSpeed;
    }

    boolean linearSpeed() {
        return linearSpeed;
    }

    void drive(Quaterniond measuredFrame, double dt, Vector3d position, double s) {
        if (dynamic.isEmpty()) return;
        Quaterniond relative = null;
        if (angularSpeed) {
            relative = relativeScratch.set(first).conjugate().mul(measuredFrame).mul(second);
        }
        if (linearSpeed) {
            travelFrame.transformInverse(position.sub(joint.path().at(s, cursor).point()));
        }
        for (int i = 0; i < dynamic.size(); i++) {
            var item = dynamic.get(i);
            double ref = references[i], next;
            double measured = coordinate(measured(item), s, position, relative);
            if (item.control() == Freedoms.Control.FOLLOW) {
                next = item.target() + item.gain() * measured;
                if (!Double.isFinite(next))
                    throw Diagnostic.invalid("linked_reference", "Invalid linked reference");
                if (item.limits() != null)
                    next = Math.clamp(next, item.limits().min(), item.limits().max());
            } else if (item.angular()) {
                next = JointDrives.advance(ref, measured, item.target(), dt, item.limits());
            } else {
                double lead = Double.isNaN(ref) ? 0 : ref - measured;
                next = measured + Math.clamp(lead + dt * item.target(), -1, 1);
                if (item.limits() != null)
                    next = Math.clamp(next, item.limits().min(), item.limits().max());
            }
            if (Double.isNaN(ref) || Math.abs(next - ref) > 1e-10) {
                motor(item, next);
                references[i] = next;
            }
        }
    }

    boolean driven() {
        return !dynamic.isEmpty();
    }

    long writes() {
        return writes;
    }

    long frames() {
        return frames;
    }
}
