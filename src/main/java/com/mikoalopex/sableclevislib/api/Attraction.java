package com.mikoalopex.sableclevislib.api;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.TX;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import net.minecraft.server.level.ServerLevel;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.Objects;

/**
 * Temporary pull. FACE aligns the outward X normals in opposite directions, leaving twist free.
 * Times are game ticks. A zero force cap means uncapped.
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
    public enum Mode {
        POINT,
        FACE,
        EXACT
    }

    private static final double EXACT_DOT = Math.cos(Math.toRadians(.5) / 2);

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
     * Use face centres as anchors. Zero lines up square block edges; twist is around A's outward
     * normal.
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

    public Quaterniond matingFrame(Anchor a, Anchor b) {
        return new Weld(Weld.Orientation.MATCH_FACES, twistRadians, 0).faceFrame(a, b);
    }

    private static final double FACING_DOT = -Math.cos(Math.toRadians(2));
    public static final Attraction DEFAULT =
            new Attraction(20, 16, 40, 1000, 60, 5000, 200, 0.0625, false);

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

    /** Keeping the same mode preserves twist. Leaving exact alignment clears it. */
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
