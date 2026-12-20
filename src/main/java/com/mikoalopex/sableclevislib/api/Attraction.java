package com.mikoalopex.sableclevislib.api;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.TX;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import net.minecraft.server.level.ServerLevel;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.Objects;

/**
 * Temporary pull settings for two anchors. FACE aligns the outward X normals in opposite directions
 * and leaves twist free. Times are game ticks, distances and tolerance are blocks, and angles are
 * radians. Stiffness, damping, and force cap use the native joint solver units. A zero force cap
 * means uncapped.
 *
 * @param approachTicks nonnegative game ticks over which the commanded separation reaches zero
 * @param maxDistance positive maximum anchor separation in blocks
 * @param holdTicks nonnegative game ticks to hold after arrival, zero removes the pull at arrival
 * @param stiffness positive linear pull stiffness in solver units
 * @param damping nonnegative linear pull damping in solver units
 * @param forceCap nonnegative linear drive force cap in solver units, zero means uncapped
 * @param timeoutTicks total lifetime in game ticks, at least 1
 * @param tolerance positive arrival distance tolerance in blocks
 * @param contacts whether temporary joints keep collisions between the bodies enabled
 * @param mode pull and alignment mode
 * @param twistRadians extra rotation around anchor A's outward X normal in radians, allowed only
 *     for {@link Mode#EXACT}
 */
public record Attraction(
        int approachTicks,
        double maxDistance,
        int holdTicks,
        double stiffness,
        double damping,
        double forceCap,
        int timeoutTicks,
        double tolerance,
        boolean contacts,
        Mode mode,
        double twistRadians) {
    /** Pull and alignment mode. */
    public enum Mode {
        /**
         * Control only the distance between the points, pulling it to zero. Orientation stays free.
         */
        POINT,
        /**
         * Pull the points together while aligning the outward X normals opposite within 2 degrees,
         * leaving twist around the normal free. Arrival requires the distance and facing
         * tolerances.
         */
        FACE,
        /**
         * Pull the points together and align the full orientation to the face-weld mating frame,
         * with the configured twist around A's outward normal. Arrival requires the distance
         * tolerance and an orientation error of at most 0.5 degrees. A positive hold keeps the
         * reached pose with a temporary fixed joint.
         */
        EXACT
    }

    private static final double EXACT_DOT = Math.cos(Math.toRadians(.5) / 2);

    /**
     * Creates attraction settings with the supplied mode and zero twist.
     *
     * @param approachTicks nonnegative game ticks over which the commanded separation reaches zero
     * @param maxDistance positive maximum anchor separation in blocks
     * @param holdTicks nonnegative game ticks to hold after arrival
     * @param stiffness positive linear pull stiffness in solver units
     * @param damping nonnegative linear pull damping in solver units
     * @param forceCap nonnegative linear drive force cap in solver units, zero means uncapped
     * @param timeoutTicks total lifetime in game ticks, at least 1
     * @param tolerance positive arrival distance tolerance in blocks
     * @param contacts whether temporary joints keep collisions between the bodies enabled
     * @param mode pull and alignment mode
     * @throws NullPointerException if {@code mode} is null
     * @throws IllegalArgumentException if any setting is rejected by the canonical constructor
     */
    public Attraction(
            int approachTicks,
            double maxDistance,
            int holdTicks,
            double stiffness,
            double damping,
            double forceCap,
            int timeoutTicks,
            double tolerance,
            boolean contacts,
            Mode mode) {
        this(
                approachTicks,
                maxDistance,
                holdTicks,
                stiffness,
                damping,
                forceCap,
                timeoutTicks,
                tolerance,
                contacts,
                mode,
                0);
    }

    /**
     * Returns a copy in exact face mating mode with the supplied twist. Use face centers as
     * anchors. Zero twist lines up square block edges, and the twist rotates around anchor A's
     * outward normal.
     *
     * @param twistRadians extra rotation around anchor A's outward normal in radians, finite
     * @return copy in {@link Mode#EXACT} with the supplied twist
     * @throws IllegalArgumentException if {@code twistRadians} is not finite
     */
    public Attraction exact(double twistRadians) {
        return new Attraction(
                approachTicks,
                maxDistance,
                holdTicks,
                stiffness,
                damping,
                forceCap,
                timeoutTicks,
                tolerance,
                contacts,
                Mode.EXACT,
                twistRadians);
    }

    /**
     * Computes anchor B's attachment frame for face mating. Anchor A's outward X normal is the
     * mating normal, and the configured twist is applied around it.
     *
     * @param a base anchor whose local positive X axis points outward
     * @param b moving anchor whose local positive X axis points outward
     * @return unit quaternion for B's attachment frame
     * @throws NullPointerException if {@code a} or {@code b} is null
     */
    public Quaterniond matingFrame(Anchor a, Anchor b) {
        return new Weld(Weld.Orientation.MATCH_FACES, twistRadians, 0).faceFrame(a, b);
    }

    private static final double FACING_DOT = -Math.cos(Math.toRadians(2));

    /**
     * Default settings with point mode, a 20-tick approach, a maximum distance of 16 blocks, a
     * 40-tick hold, stiffness 1000, damping 60, a force cap of 5000, a 200-tick timeout, a
     * tolerance of 0.0625 blocks, and contacts disabled.
     */
    public static final Attraction DEFAULT =
            new Attraction(20, 16, 40, 1000, 60, 5000, 200, 0.0625, false);

    /**
     * Creates attraction settings in {@link Mode#POINT} with zero twist.
     *
     * @param approachTicks nonnegative game ticks over which the commanded separation reaches zero
     * @param maxDistance positive maximum anchor separation in blocks
     * @param holdTicks nonnegative game ticks to hold after arrival
     * @param stiffness positive linear pull stiffness in solver units
     * @param damping nonnegative linear pull damping in solver units
     * @param forceCap nonnegative linear drive force cap in solver units, zero means uncapped
     * @param timeoutTicks total lifetime in game ticks, at least 1
     * @param tolerance positive arrival distance tolerance in blocks
     * @param contacts whether temporary joints keep collisions between the bodies enabled
     * @throws IllegalArgumentException if any setting is rejected by the canonical constructor
     */
    public Attraction(
            int approachTicks,
            double maxDistance,
            int holdTicks,
            double stiffness,
            double damping,
            double forceCap,
            int timeoutTicks,
            double tolerance,
            boolean contacts) {
        this(
                approachTicks,
                maxDistance,
                holdTicks,
                stiffness,
                damping,
                forceCap,
                timeoutTicks,
                tolerance,
                contacts,
                Mode.POINT);
    }

    /**
     * Returns a copy with the requested mode. Keeping the same mode preserves twist. Leaving exact
     * alignment clears the twist to zero.
     *
     * @param mode new pull and alignment mode
     * @return this when the mode is unchanged, otherwise a copy with the mode and zero twist
     * @throws NullPointerException if {@code mode} is null
     */
    public Attraction withMode(Mode mode) {
        if (mode == this.mode) return this;
        return new Attraction(
                approachTicks,
                maxDistance,
                holdTicks,
                stiffness,
                damping,
                forceCap,
                timeoutTicks,
                tolerance,
                contacts,
                mode);
    }

    /**
     * Creates validated attraction settings.
     *
     * @param approachTicks nonnegative game ticks over which the commanded separation reaches zero
     * @param maxDistance positive maximum anchor separation in blocks
     * @param holdTicks nonnegative game ticks to hold after arrival
     * @param stiffness positive linear pull stiffness in solver units
     * @param damping nonnegative linear pull damping in solver units
     * @param forceCap nonnegative linear drive force cap in solver units, zero means uncapped
     * @param timeoutTicks total lifetime in game ticks, at least 1
     * @param tolerance positive arrival distance tolerance in blocks
     * @param contacts whether temporary joints keep collisions between the bodies enabled
     * @param mode pull and alignment mode
     * @param twistRadians extra rotation around anchor A's outward X normal in radians, allowed
     *     only for {@link Mode#EXACT}
     * @throws NullPointerException if {@code mode} is null
     * @throws IllegalArgumentException if {@code twistRadians} is not finite or is nonzero outside
     *     {@link Mode#EXACT}, if {@code approachTicks} or {@code holdTicks} is negative, if {@code
     *     timeoutTicks} is less than {@code 1}, if a numeric setting or its sum is not finite, if
     *     {@code maxDistance}, {@code stiffness}, or {@code tolerance} is not positive, or if
     *     {@code damping} or {@code forceCap} is negative
     */
    public Attraction {
        Objects.requireNonNull(mode);
        if (!Double.isFinite(twistRadians) || (mode != Mode.EXACT && twistRadians != 0))
            throw Diagnostic.invalid("twist_mode", "Extra rotation is only for exact alignment");
        if (approachTicks < 0
                || holdTicks < 0
                || timeoutTicks < 1
                || !Double.isFinite(maxDistance + stiffness + damping + forceCap + tolerance)
                || maxDistance <= 0
                || stiffness <= 0
                || damping < 0
                || forceCap < 0
                || tolerance <= 0)
            throw Diagnostic.invalid(
                    "attraction_settings",
                    "Attraction distance, strength, tolerance and timeout must be positive. Other values must be nonnegative.");
    }

    Joint joint(Anchor a, Anchor b, double start) {
        var drive = new Joint.Drive(approachTicks == 0 ? 0 : start, stiffness, damping, forceCap);
        return Joints.spring(a, b, drive.target(), stiffness, damping)
                .drive(TX, drive)
                .contacts(contacts);
    }

    static final class Run {
        final Attraction settings;
        final double start;
        final long created;
        Joint target;
        final Quaterniond correction;
        long arrived = -1;

        Run(Attraction settings, double start, long created, Joint target) {
            this.target = target;
            correction =
                    settings.mode == Mode.EXACT
                            ? target.b()
                                    .frame()
                                    .invert()
                                    .mul(settings.matingFrame(target.a(), target.b()))
                                    .normalize()
                            : null;
            this.settings = settings;
            this.start = start;
            this.created = created;
        }

        private boolean facing(Anchor.Pose a, Anchor.Pose b) {
            return switch (settings.mode) {
                case POINT -> true;
                case FACE ->
                        a.frame()
                                        .transformPositiveX(new Vector3d())
                                        .dot(b.frame().transformPositiveX(new Vector3d()))
                                <= FACING_DOT;
                case EXACT ->
                        Math.abs(a.frame().normalize().dot(b.frame().mul(correction).normalize()))
                                >= EXACT_DOT;
            };
        }

        // Replace both approach handles with one temporary lock after mating.
        // The request exposed to observers keeps the two original pick frames.
        void holdFaces(ServerLevel level) {
            var a = target.a();
            var b = target.b();
            var aligned = Anchor.local(level, b.body(), b.point(), settings.matingFrame(a, b));
            target = Joints.open(a, aligned).contacts(settings.contacts);
        }

        // A negative target terminates the request. Never pull outwards after a fast approach.
        double update(long now, Anchor.Pose a, Anchor.Pose b) {
            double gap = a.point().distance(b.point());
            long age = now - created;
            if (!Double.isFinite(gap) || gap > settings.maxDistance || age >= settings.timeoutTicks)
                return -1;
            if (arrived < 0 && gap <= settings.tolerance && facing(a, b)) arrived = now;
            if (arrived >= 0) return now - arrived >= settings.holdTicks ? -1 : 0;
            if (age >= settings.approachTicks) return 0;
            double u = (double) age / settings.approachTicks;
            return Math.min(gap, start * (1 - u * u * (3 - 2 * u)));
        }
    }
}
