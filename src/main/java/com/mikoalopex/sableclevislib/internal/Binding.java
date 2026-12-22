package com.mikoalopex.sableclevislib.internal;

import com.mikoalopex.sableclevislib.api.Attraction;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.core.Diagnostic;
import com.mikoalopex.sableclevislib.core.NativePair;

import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.FixedConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.FreeConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.api.physics.constraint.RotaryConstraintConfiguration;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.EnumSet;

/** Shared convenience-layer translation and native resource ownership. */
public abstract class Binding implements LiveBinding {
    final NativePair pair;
    final PhysicsConstraintHandle handle;
    final ServerSubLevel host, follower;
    final Quaterniond relative = new Quaterniond();
    private final Vector3d localPoint = new Vector3d();
    MotorGains gains = MotorGains.RAW;
    long staticWrites;
    double nextSample;
    Joint source;
    private Command[] overrides;

    /** A channel is allocated only while the owner is overriding this axis. */
    static final class Command {
        Joint.Drive drive;
        double rate;

        boolean velocity() {
            return Double.isFinite(rate);
        }
    }

    final Command command(Joint.Axis key) {
        return overrides == null ? null : overrides[key.ordinal()];
    }

    final Joint.Drive drive(Joint.Axis key) {
        var command = command(key);
        return command == null ? source.drives().get(key) : command.drive;
    }

    final boolean resetOverrides() {
        boolean changed = overrides != null;
        overrides = null;
        return changed;
    }

    @Override
    public final void runtimeMotor(Joint.Axis key, Joint.Drive drive, double rate) {
        var command = command(key);
        if (drive == null) {
            if (command == null) return;
            overrides[key.ordinal()] = null;
            boolean empty = true;
            for (var remaining : overrides)
                if (remaining != null) {
                    empty = false;
                    break;
                }
            if (empty) overrides = null;
        } else {
            if (command == null) {
                if (overrides == null) overrides = new Command[Joint.Axis.values().length];
                command = overrides[key.ordinal()] = new Command();
            } else if (drive.equals(command.drive) && Double.compare(rate, command.rate) == 0)
                return;
            command.drive = drive;
            command.rate = rate;
        }
        applyOverride(key);
        pair.wake();
    }

    void applyOverride(Joint.Axis key) {
        motor(key, drive(key));
    }

    Binding(NativePair pair, Joint effective, Joint request) {
        this.pair = pair;
        host = pair.first();
        follower = pair.second();
        handle = pair.add(configuration(effective, request));
    }

    public static LiveBinding connect(
            ServerSubLevelContainer container, Joint joint, double initialTravel) {
        return connect(container, joint, initialTravel, null);
    }

    public static LiveBinding connect(
            ServerSubLevelContainer container, Joint joint, double initialTravel, Attraction pull) {
        var pair = NativePair.open(container, joint.a().body(), joint.b().body());
        if (pair == null) return null;
        try {
            if (joint.rope() != null) return new RopeBinding(container, joint, pair);
            if (joint.radial()) return new RadialBinding(container, joint, pair, pull);
            return new MotionBinding(container, joint, pair, initialTravel);
        } catch (RuntimeException ex) {
            try {
                pair.close();
            } catch (RuntimeException cleanup) {
                ex.addSuppressed(cleanup);
            }
            throw ex;
        }
    }

    @Override
    public final boolean valid() {
        return pair.valid();
    }

    @Override
    public final void remove() {
        pair.close();
    }

    @Override
    public final double gain(Joint.Axis axis) {
        return gains.get(axis);
    }

    PhysicsConstraintHandle motorHandle(Joint.Axis key) {
        return handle;
    }

    final void motor(Joint.Axis key, Joint.Drive drive) {
        motor(key, drive, drive.target());
    }

    final void motor(Joint.Axis key, Joint.Drive drive, double target) {
        double gain = gains.get(key);
        motorHandle(key)
                .setMotor(
                        axis(key),
                        target,
                        MotorGains.scale(drive.stiffness(), gain),
                        MotorGains.scale(drive.damping(), gain),
                        drive.cap() > 0,
                        drive.cap());
        staticWrites++;
    }

    // Both endpoints belong to this binding until the container invalidates it.
    final Vector3d local(Joint j) {
        var a = j.a();
        var b = j.b();
        localPoint.set(b.x(), b.y(), b.z());
        if (follower != null) localPoint.set(follower.logicalPose().transformPosition(localPoint));
        if (host != null) localPoint.set(host.logicalPose().transformPositionInverse(localPoint));
        localPoint.sub(a.x(), a.y(), a.z());
        return relative.set(a.qx(), a.qy(), a.qz(), a.qw()).transformInverse(localPoint);
    }

    static ConstraintJointAxis axis(Joint.Axis axis) {
        return switch (axis) {
            case TX -> ConstraintJointAxis.LINEAR_X;
            case TY -> ConstraintJointAxis.LINEAR_Y;
            case TZ -> ConstraintJointAxis.LINEAR_Z;
            case RX -> ConstraintJointAxis.ANGULAR_X;
            case RY -> ConstraintJointAxis.ANGULAR_Y;
            case RZ -> ConstraintJointAxis.ANGULAR_Z;
        };
    }

    private static PhysicsConstraintConfiguration<?> configuration(Joint joint, Joint source) {
        var a = joint.a();
        var b = joint.b();
        var first = a.frame();
        var second = b.frame();
        return switch (joint.kind()) {
            case FIXED ->
                    new FixedConstraintConfiguration(
                            a.point(), b.point(), first.mul(second.invert()));
            case FREE ->
                    new FreeConstraintConfiguration(
                            a.point(), b.point(), first.mul(second.invert()));
            case ROTARY ->
                    new RotaryConstraintConfiguration(
                            a.point(),
                            b.point(),
                            first.transform(new Vector3d(1, 0, 0)),
                            second.transform(new Vector3d(1, 0, 0)));
            case ROPE ->
                    throw Diagnostic.invalid("rope_binding", "Rope requires an object binding");
            case GENERIC, SPRING, DISTANCE -> {
                var axes = EnumSet.noneOf(ConstraintJointAxis.class);
                for (var lock : joint.locked()) axes.add(axis(lock));
                var freedoms = source.freedoms();
                if (JointBasis.separate(source)
                        || freedoms.rotates()
                        || source.layers() != null
                                && (source.path() != null
                                        || source.layers().child() != null
                                                && !RotationRig.shared(source))) {
                    axes.remove(ConstraintJointAxis.ANGULAR_X);
                    axes.remove(ConstraintJointAxis.ANGULAR_Y);
                    axes.remove(ConstraintJointAxis.ANGULAR_Z);
                }
                for (var item : freedoms.items())
                    if (item.enabled() && !item.angular()) axes.remove(axis(item.axis()));
                yield new GenericConstraintConfiguration(a.point(), b.point(), first, second, axes);
            }
        };
    }

    static void applyLimits(GenericConstraintHandle handle, Joint next, Joint previous) {
        applyLimits(handle, null, next, previous);
    }

    static void applyLimits(
            GenericConstraintHandle handle,
            GenericConstraintHandle angular,
            Joint next,
            Joint previous) {
        next.limits()
                .forEach(
                        (key, range) -> {
                            if (previous != null && range.equals(previous.limits().get(key)))
                                return;
                            double lower = next.radial() ? RadialBinding.lower(range) : range.min();
                            var target = angular != null && key.ordinal() >= 3 ? angular : handle;
                            target.setLimit(axis(key), lower, range.max());
                        });
    }
}
