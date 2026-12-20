package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.Objects;

/**
 * Immutable native rope description. Lengths and radius are in blocks, and speed is a positive
 * magnitude in blocks per second. A rope starts with {@code ceil(length)} segments. Only the
 * segment at the winch can be shorter than one block.
 *
 * @param length initial payout in blocks, from {@code 1} to {@link #MAX_SEGMENTS} inclusive
 * @param target commanded payout in blocks, from {@code 1} to {@link #MAX_SEGMENTS} inclusive
 * @param speed positive finite reel speed in blocks per second
 * @param radius positive finite collision radius in blocks
 * @param winch winch end, with {@code null} normalized to {@link End#A}
 */
public record RopeSpec(double length, double target, double speed, double radius, End winch) {
    /** Anchor that carries the rope winch and serves as the transfer guide point. */
    public enum End {
        /** Winch at anchor A. */
        A,
        /** Winch at anchor B. */
        B
    }

    /**
     * Creates a rope description with the winch at {@link End#A}.
     *
     * @param length initial payout in blocks, from {@code 1} to {@link #MAX_SEGMENTS} inclusive
     * @param target commanded payout in blocks, from {@code 1} to {@link #MAX_SEGMENTS} inclusive
     * @param speed positive finite reel speed in blocks per second
     * @param radius positive finite collision radius in blocks
     * @throws IllegalArgumentException if {@code length} or {@code target} is outside the allowed
     *     range or the speed or radius is not finite and positive
     */
    public RopeSpec(double length, double target, double speed, double radius) {
        this(length, target, speed, radius, End.A);
    }

    /**
     * Returns a copy with the supplied winch end. The payout, target, speed, and radius are
     * unchanged.
     *
     * @param side winch end
     * @return copy with the supplied winch end
     * @throws NullPointerException if {@code side} is null
     */
    public RopeSpec winch(End side) {
        return new RopeSpec(length, target, speed, radius, Objects.requireNonNull(side));
    }

    /** Inclusive maximum rope length and target in blocks, and the maximum segment count. */
    public static final int MAX_SEGMENTS = 4096;

    /**
     * Creates a validated rope description. A null winch becomes {@link End#A}.
     *
     * @param length initial payout in blocks, from {@code 1} to {@link #MAX_SEGMENTS} inclusive
     * @param target commanded payout in blocks, from {@code 1} to {@link #MAX_SEGMENTS} inclusive
     * @param speed positive finite reel speed in blocks per second
     * @param radius positive finite collision radius in blocks
     * @param winch winch end, with {@code null} normalized to {@link End#A}
     * @throws IllegalArgumentException if {@code length} or {@code target} is outside the inclusive
     *     range from {@code 1} to {@link #MAX_SEGMENTS}, or if {@code speed} or {@code radius} is
     *     not finite and positive
     */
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

    /**
     * Returns the number of segments required for the initial payout.
     *
     * @return {@code ceil(length)}, from {@code 1} to {@link #MAX_SEGMENTS} inclusive
     */
    public int segments() {
        return (int) Math.ceil(length);
    }

    /**
     * Returns a copy with a new commanded payout and reel speed. The current length, radius, and
     * winch end are unchanged.
     *
     * @param to commanded payout in blocks, from {@code 1} to {@link #MAX_SEGMENTS} inclusive
     * @param rate reel speed in blocks per second, finite and positive
     * @return copy with the supplied target and speed
     * @throws IllegalArgumentException if {@code to} is outside the allowed range or {@code rate}
     *     is not finite and positive
     */
    public RopeSpec reel(double to, double rate) {
        return new RopeSpec(length, to, rate, radius, winch);
    }

    /**
     * Returns a copy with a new current payout. The target, speed, radius, and winch end are
     * unchanged.
     *
     * @param current current payout in blocks, from {@code 1} to {@link #MAX_SEGMENTS} inclusive
     * @return copy with the supplied current payout
     * @throws IllegalArgumentException if {@code current} is outside the allowed range
     */
    public RopeSpec at(double current) {
        return new RopeSpec(current, target, speed, radius, winch);
    }

    /**
     * Advances a payout toward the target by at most {@code speed} times {@code dt}, stopping at
     * the target instead of overshooting. Inputs are not validated, and a negative {@code dt} moves
     * the result away from the target.
     *
     * @param current current payout in blocks
     * @param dt elapsed time in seconds
     * @return next payout in blocks
     */
    public double advance(double current, double dt) {
        double step = speed * dt;
        return current < target
                ? Math.min(target, current + step)
                : Math.max(target, current - step);
    }
}
