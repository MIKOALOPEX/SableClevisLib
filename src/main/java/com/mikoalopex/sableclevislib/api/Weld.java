package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;
import com.mikoalopex.sableclevislib.internal.Binding;
import com.mikoalopex.sableclevislib.internal.LiveBinding;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import net.minecraft.server.level.ServerLevel;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

import java.util.Objects;
import java.util.function.BiFunction;

/**
 * Settings for a one-time alignment of a moving body to a base anchor. Only the resulting joint is
 * saved after attachment. Angles are radians and tick values are game ticks.
 *
 * @param orientation how the moving side is oriented relative to the base
 * @param twistRadians extra rotation around the base outward X normal in radians, zero for {@link
 *     Orientation#KEEP_ROTATION}
 * @param ticks nonnegative movement ticks, zero moves the moving body in one step
 * @param resetMovingVelocity whether to reset the moving body's velocity after movement and when
 *     alignment is verified
 * @param timeoutTicks nonnegative loaded verification ticks after the approach, zero waits without
 *     a timeout
 */
public record Weld(
        Orientation orientation,
        double twistRadians,
        int ticks,
        boolean resetMovingVelocity,
        int timeoutTicks) {
    /**
     * Creates weld settings without a verification timeout.
     *
     * @param orientation how the moving side is oriented relative to the base
     * @param twistRadians extra rotation around the base outward X normal in radians
     * @param ticks nonnegative movement ticks, zero moves the moving body in one step
     * @param resetMovingVelocity whether to reset the moving body's velocity after movement and
     *     when alignment is verified
     * @throws NullPointerException if {@code orientation} is null
     * @throws IllegalArgumentException if {@code twistRadians} is not finite, {@code ticks} is
     *     negative, or {@code KEEP_ROTATION} has a nonzero twist
     */
    public Weld(
            Orientation orientation, double twistRadians, int ticks, boolean resetMovingVelocity) {
        this(orientation, twistRadians, ticks, resetMovingVelocity, 0);
    }

    /**
     * Creates weld settings that reset the moving body's velocity and have no verification timeout.
     *
     * @param orientation how the moving side is oriented relative to the base
     * @param twistRadians extra rotation around the base outward X normal in radians
     * @param ticks nonnegative movement ticks, zero moves the moving body in one step
     * @throws NullPointerException if {@code orientation} is null
     * @throws IllegalArgumentException if {@code twistRadians} is not finite, {@code ticks} is
     *     negative, or {@code KEEP_ROTATION} has a nonzero twist
     */
    public Weld(Orientation orientation, double twistRadians, int ticks) {
        this(orientation, twistRadians, ticks, true);
    }

    /** Orientation applied to the moving side during a weld. */
    public enum Orientation {
        /** Mate the picked faces with their outward X normals opposite. */
        MATCH_FACES,
        /**
         * Preserve the moving body's orientation and move only its picked point to the base point.
         * Face normals are ignored.
         */
        KEEP_ROTATION
    }

    /**
     * Default settings with face matching, zero twist, immediate movement, velocity reset, and no
     * verification timeout.
     */
    public static final Weld DEFAULT = new Weld(Orientation.MATCH_FACES, 0, 0);

    /**
     * Creates validated weld settings.
     *
     * @param orientation how the moving side is oriented relative to the base
     * @param twistRadians extra rotation around the base outward X normal in radians, zero for
     *     {@link Orientation#KEEP_ROTATION}
     * @param ticks nonnegative movement ticks, zero moves the moving body in one step
     * @param resetMovingVelocity whether to reset the moving body's velocity after movement and
     *     when alignment is verified
     * @param timeoutTicks nonnegative loaded verification ticks after the approach, zero waits
     *     without a timeout
     * @throws NullPointerException if {@code orientation} is null
     * @throws IllegalArgumentException if {@code twistRadians} is not finite, {@code ticks} or
     *     {@code timeoutTicks} is negative, or {@code KEEP_ROTATION} has a nonzero twist
     */
    public Weld {
        Objects.requireNonNull(orientation);
        if (!Double.isFinite(twistRadians) || ticks < 0 || timeoutTicks < 0)
            throw Diagnostic.invalid(
                    "weld_settings",
                    "Weld angle must be finite. Movement and wait times cannot be negative");
        if (orientation == Orientation.KEEP_ROTATION && twistRadians != 0)
            throw Diagnostic.invalid(
                    "rotation_locked", "Rotation cannot be added when keeping orientation");
    }

    /**
     * Returns a copy with a verification timeout after the approach. A positive value limits loaded
     * verification ticks. Zero keeps the temporary lock until aligned or cancelled.
     *
     * @param timeoutTicks nonnegative verification tick limit
     * @return copy with the supplied timeout
     * @throws IllegalArgumentException if {@code timeoutTicks} is negative
     */
    public Weld withTimeout(int timeoutTicks) {
        return new Weld(orientation, twistRadians, ticks, resetMovingVelocity, timeoutTicks);
    }

    /**
     * Plans the fixed alignment joint from two anchors. The base is stationary and the moving
     * anchor identifies the body to align. For {@link Orientation#MATCH_FACES}, the picked faces
     * are mated with their outward X normals opposite and the configured twist. For {@link
     * Orientation#KEEP_ROTATION}, the moving point is placed on the base point while the moving
     * orientation is preserved and face normals are ignored.
     *
     * <p>The result is a fixed joint with contacts disabled, using the base anchor and the final
     * moving-side anchor. The original moving pick is retained in the mount. This method builds a
     * request and does not move either body. Live body poses are read on the server thread.
     *
     * @param level server level that contains the anchors
     * @param base stationary base anchor
     * @param moving moving-side anchor, must not be a ground anchor
     * @return fixed joint request carrying this weld's mount
     * @throws NullPointerException if {@code level}, {@code base}, or {@code moving} is null
     * @throws IllegalArgumentException if {@code moving} is a ground anchor, the level dimension
     *     differs from the anchor dimension, or both anchors refer to the same body
     * @throws IllegalStateException if the base or moving body is not loaded or is removed
     */
    public Joint plan(ServerLevel level, Anchor base, Anchor moving) {
        return plan(level, base, moving, (a, b) -> Joints.fixed(a, b).contacts(false));
    }

    Joint plan(
            ServerLevel level,
            Anchor base,
            Anchor moving,
            BiFunction<Anchor, Anchor, Joint> factory) {
        if (moving.isGround())
            throw Diagnostic.invalid("weld_ground", "Weld must use the ground as its base");
        var target =
                base.world(level)
                        .orElseThrow(() -> Diagnostic.state("base_missing", "Base is not loaded"));
        var current =
                moving.world(level)
                        .orElseThrow(
                                () ->
                                        Diagnostic.state(
                                                "moving_missing", "Moving side is not loaded"));
        var frame =
                orientation == Orientation.MATCH_FACES
                        ? faceFrame(base, moving)
                        : moving.atWorld(level, new Anchor.Pose(current.point(), target.frame()))
                                .frame();
        var end = Anchor.local(level, moving.body(), moving.point(), frame);
        var method =
                orientation == Orientation.MATCH_FACES
                        ? Mount.Method.FACE_WELD
                        : Mount.Method.POINT_WELD;
        return finish(base, end, moving, method, factory.apply(base, end));
    }

    static Joint finish(Anchor base, Anchor end, Anchor pick, Mount.Method method, Joint result) {
        Objects.requireNonNull(result);
        if (!base.equals(result.a())
                || !end.equals(result.b())
                || result.guide() != null
                || (result.kind() != Joint.Kind.GENERIC
                        && result.kind() != Joint.Kind.ROTARY
                        && result.kind() != Joint.Kind.FIXED))
            throw Diagnostic.invalid(
                    "assembly_pivot",
                    "Assembly must use the given pivot to create a fixed, rotary, or pathless generic joint");
        return result.mounted(new Mount(base, pick, method));
    }

    /**
     * Returns the moving-side orientation for face mating. The picked X axes are the outward face
     * normals. The normals are mated opposite each other, with the configured twist around the base
     * normal.
     *
     * @param base base-side anchor
     * @param moving moving-side anchor
     * @return unit quaternion for the moving attachment frame
     * @throws NullPointerException if {@code base} or {@code moving} is null
     */
    public Quaterniond faceFrame(Anchor base, Anchor moving) {
        return faceFrame(base.frame(), moving.frame(), twistRadians);
    }

    /**
     * Computes the moving attachment frame from two local pick orientations before moving either
     * body. The positive X axes are treated as outward face normals and are mated opposite each
     * other, with the twist applied around the base normal. The input rotations are expected to be
     * unit quaternions.
     *
     * @param base base-side local rotation quaternion
     * @param moving moving-side local rotation quaternion
     * @param twistRadians extra rotation around the base outward X normal in radians
     * @return unit quaternion for the moving attachment frame
     * @throws NullPointerException if {@code base} or {@code moving} is null
     * @throws IllegalArgumentException if {@code twistRadians} is not finite
     */
    public static Quaterniond faceFrame(
            Quaterniondc base, Quaterniondc moving, double twistRadians) {
        if (!Double.isFinite(twistRadians))
            throw Diagnostic.invalid("weld_settings", "Weld angle must be finite");
        var normal = base.transformPositiveX(new Vector3d());
        var other = moving.transformPositiveX(new Vector3d());
        var relative =
                new Quaterniond()
                        .rotationAxis(twistRadians, normal.x, normal.y, normal.z)
                        .mul(new Quaterniond().rotationTo(other, new Vector3d(normal).negate()));
        return relative.invert().mul(base).normalize();
    }

    /** Interpolate the picked point and attitude, then reconstruct the body origin. */
    static Anchor.Pose sample(
            Anchor.Pose start,
            Anchor.Pose target,
            Quaterniond localFrame,
            Vector3d localOffset,
            double t) {
        double weight = t * t * (3 - 2 * t);
        var attitude =
                new Quaterniond(start.frame())
                        .slerp(target.frame(), weight)
                        .mul(new Quaterniond(localFrame).invert())
                        .normalize();
        var origin =
                new Vector3d(start.point())
                        .lerp(target.point(), weight)
                        .sub(attitude.transform(new Vector3d(localOffset)));
        if (!origin.isFinite() || !attitude.isFinite())
            throw Diagnostic.state("weld_pose", "Invalid Weld pose");
        return new Anchor.Pose(origin, attitude);
    }

    static final class Alignment {
        private final Weld settings;
        private boolean verifying;
        private int waited;
        private static final double MIN_DOT = Math.cos(Math.toRadians(.5) / 2);

        // The solver frames encode the full requested pose, including the twist around the normal.
        static boolean aligned(Anchor.Pose first, Anchor.Pose second) {
            return first.point().distanceSquared(second.point()) <= 1.0 / 1024
                    && Math.abs(first.frame().normalize().dot(second.frame().normalize()))
                            >= MIN_DOT;
        }

        private LiveBinding guard;

        void release() {
            var previous = guard;
            discard();
            if (previous != null) previous.remove();
        }

        void discard() {
            guard = null;
            verifying = false;
            start = null;
            elapsed = 0;
            waited = 0;
        }

        private Anchor.Pose start;
        private int elapsed;

        Alignment(Weld settings) {
            this.settings = settings;
        }

        boolean advance(ServerSubLevelContainer scene, Joint request) {
            var level = scene.getLevel();
            var a = request.a();
            var b = request.b();
            if (!(scene.getSubLevel(b.body()) instanceof ServerSubLevel body)
                    || body.isRemoved()
                    || body.getMassTracker() == null
                    || body.getMassTracker().isInvalid())
                throw Diagnostic.state("moving_unavailable", "Moving side is unavailable");
            var target =
                    a.world(level)
                            .orElseThrow(
                                    () ->
                                            Diagnostic.state(
                                                    "base_unavailable", "Base is unavailable"));
            if (verifying) {
                if (guard == null || !guard.valid())
                    throw Diagnostic.state("temporary_weld", "Temporary Weld positioning failed");
                if (aligned(target, b.project(body.logicalPose()))) {
                    // Discard the correction impulse before handing the body to free axes.
                    if (settings.resetMovingVelocity)
                        scene.physicsSystem().getPipeline().resetVelocity(body);
                    return true;
                }
                // A pinned body may be released much later. Keep the same native lock, never
                // teleport again.
                if (settings.timeoutTicks > 0 && ++waited >= settings.timeoutTicks)
                    throw Diagnostic.state(
                            "weld_timeout",
                            "Timed out waiting for Weld alignment. Not saved. Check fixed constraints, collisions, or other constraints");
                return false;
            }
            // Do not move either endpoint until the no-contact pair exists. Keep it through
            // handoff.
            if (!request.contacts() && (guard == null || !guard.valid())) {
                release();
                guard = Binding.connect(scene, Joints.free(a, b).contacts(false), Double.NaN);
                if (guard == null) throw Diagnostic.state("weld_side", "Weld side is not ready");
            }
            var pose = body.logicalPose();
            var point = pose.transformPosition(b.point());
            var offset =
                    new Quaterniond(pose.orientation())
                            .transformInverse(new Vector3d(point).sub(pose.position()));
            if (start == null)
                start = new Anchor.Pose(point, new Quaterniond(pose.orientation()).mul(b.frame()));
            double t = settings.ticks == 0 ? 1 : Math.min(1, (double) ++elapsed / settings.ticks);
            var next = sample(start, target, b.frame(), offset, t);
            var pipeline = scene.physicsSystem().getPipeline();
            pipeline.teleport(body, next.point(), next.frame());
            if (t >= 1 && settings.resetMovingVelocity) pipeline.resetVelocity(body);
            pipeline.wakeUp(body);
            if (t < 1) return false;
            // Hold the intended pose through the next physics step. Opening the requested
            // axes earlier would let the part swivel before alignment can be verified.
            var lock =
                    Binding.connect(
                            scene, Joints.open(a, b).contacts(request.contacts()), Double.NaN);
            if (lock == null) throw Diagnostic.state("weld_position", "Weld positioning failed");
            var previous = guard;
            guard = lock;
            verifying = true;
            if (previous != null) previous.remove();
            return false;
        }
    }
}
