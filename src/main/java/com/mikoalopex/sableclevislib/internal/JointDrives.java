package com.mikoalopex.sableclevislib.internal;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joint.Axis;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/** Integrates bounded position references for native motors without a guide or angle group. */
final class JointDrives {
    private static final Axis[] AXES = Axis.values();
    private final Channel[] channels = new Channel[AXES.length];
    private final Quaterniond scratch = new Quaterniond();
    private int linear, angular;

    private static final class Channel {
        double reference = Double.NaN;
        double gain;
        Joint.Drive last;
    }

    boolean linear() {
        return linear != 0;
    }

    boolean angular() {
        return angular != 0;
    }

    boolean has(Axis axis) {
        return channels[axis.ordinal()] != null;
    }

    void set(Axis axis, boolean enabled) {
        if (enabled == has(axis)) return;
        channels[axis.ordinal()] = enabled ? new Channel() : null;
        if (axis.ordinal() < 3) linear += enabled ? 1 : -1;
        else angular += enabled ? 1 : -1;
    }

    static double advance(
            double previous, double measured, double rate, double dt, Joint.Range limit) {
        double lead =
                Double.isNaN(previous) ? 0 : Math.IEEEremainder(previous - measured, 2 * Math.PI);
        double next = measured + Math.clamp(lead + dt * rate, -Math.PI / 3, Math.PI / 3);
        if (limit != null) return Math.clamp(next, limit.min(), limit.max());
        return Math.IEEEremainder(next, 2 * Math.PI);
    }

    void move(MotionBinding binding, Vector3d position, double dt) {
        for (int i = 0; i < 3; i++) {
            if (channels[i] != null) update(binding, AXES[i], position.get(i), dt);
        }
    }

    void spin(MotionBinding binding, Quaterniond relative, Quaterniondc orientation, double dt) {
        if (orientation != null)
            relative = scratch.set(orientation).conjugate().mul(relative).mul(orientation);
        for (int i = 3; i < AXES.length; i++) {
            if (channels[i] == null) continue;
            double component = i == 3 ? relative.x : i == 4 ? relative.y : relative.z;
            double angle = Math.IEEEremainder(2 * Math.atan2(component, relative.w), 2 * Math.PI);
            update(binding, AXES[i], angle, dt);
        }
    }

    private void update(MotionBinding binding, Axis key, double measured, double dt) {
        var channel = channels[key.ordinal()];
        var motor = binding.drive(key);
        var command = binding.command(key);
        var range = binding.source.limits().get(key);
        double rate = command == null ? motor.angularRate() : command.rate;
        double previous = channel.reference;
        double next;
        if (key.ordinal() >= 3) next = advance(previous, measured, rate, dt, range);
        else {
            double lead = Double.isNaN(previous) ? 0 : previous - measured;
            next = measured + Math.clamp(lead + dt * rate, -1, 1);
            if (range != null) next = Math.clamp(next, range.min(), range.max());
        }
        double gain = binding.gain(key);
        if (next == previous && motor == channel.last && gain == channel.gain) return;
        binding.motor(key, motor, next);
        channel.last = motor;
        channel.reference = next;
        channel.gain = gain;
    }
}
