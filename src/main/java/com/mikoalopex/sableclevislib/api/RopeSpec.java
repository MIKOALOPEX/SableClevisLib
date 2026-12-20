package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.Objects;

/** Initial payout, commanded payout, positive reel speed in blocks/s and collision radius. */
public record RopeSpec(double length, double target, double speed, double radius, End winch) {
    public enum End {
        A,
        B
    }

    public RopeSpec(double length, double target, double speed, double radius) {
        this(length, target, speed, radius, End.A);
    }

    public RopeSpec winch(End side) {
        return new RopeSpec(length, target, speed, radius, Objects.requireNonNull(side));
    }

    public static final int MAX_SEGMENTS = 4096;

    public RopeSpec {
        if (winch == null) winch = End.A;
        if (!(length >= 1 && target >= 1 && length <= MAX_SEGMENTS && target <= MAX_SEGMENTS))
            throw Diagnostic.invalid(
                    "rope_length", "A single native rope must be 1 to 4096 blocks long");
        if (!Double.isFinite(speed) || speed <= 0 || !Double.isFinite(radius) || radius <= 0)
            throw Diagnostic.invalid(
                    "reel_settings",
                    "Reel speed and collision radius must be finite positive numbers");
    }

    public int segments() {
        return (int) Math.ceil(length);
    }

    public RopeSpec reel(double to, double rate) {
        return new RopeSpec(length, to, rate, radius, winch);
    }

    public RopeSpec at(double current) {
        return new RopeSpec(current, target, speed, radius, winch);
    }

    public double advance(double current, double dt) {
        double step = speed * dt;
        return current < target
                ? Math.min(target, current + step)
                : Math.max(target, current - step);
    }
}
