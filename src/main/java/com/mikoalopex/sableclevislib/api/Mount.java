package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import net.minecraft.server.level.ServerLevel;

import java.util.Objects;
import java.util.function.BiFunction;

/**
 * Original mounting references, independent of the frames used by the physics solver. The first
 * anchor is the base or pivot and the second anchor is the moving side. Both anchors must use the
 * same dimension and must refer to different body identities, where a {@code null} body denotes
 * ground. The method records how the picks are attached.
 *
 * @param first base or pivot selection
 * @param second moving-side selection
 * @param method attachment method
 */
public record Mount(Anchor first, Anchor second, Method method) {
    /** Attachment method recorded by a pick pair. */
    public enum Method {
        /** Both frames use the first anchor's world pose as a shared pivot. */
        SHARED_PIVOT,
        /**
         * Join the moving pick point to the base point and align the frames, ignoring face normals.
         */
        POINT_WELD,
        /** Join the picked faces with their outward X normals opposite. */
        FACE_WELD
    }

    /**
     * Creates a mount for two picks in the same dimension.
     *
     * @param first base or pivot selection
     * @param second moving-side selection
     * @param method attachment method
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if the anchors use different dimensions or refer to the same
     *     body, including two ground anchors
     */
    public Mount {
        Objects.requireNonNull(method);
        if (!first.dimension().equals(second.dimension())
                || Objects.equals(first.body(), second.body()))
            throw Diagnostic.invalid(
                    "distinct_pair", "Requires two different bodies in the same dimension");
    }

    /**
     * Creates a shared-pivot mount. The first anchor supplies the shared pivot and zero pose. On
     * bind, the second anchor is expressed at that pose.
     *
     * @param pivot first anchor that supplies the shared pivot and zero pose
     * @param target second anchor on the other side
     * @return shared-pivot mount
     * @throws NullPointerException if {@code pivot} or {@code target} is null
     * @throws IllegalArgumentException if the anchors use different dimensions or the same body
     */
    public static Mount shared(Anchor pivot, Anchor target) {
        return new Mount(pivot, target, Method.SHARED_PIVOT);
    }

    /**
     * Creates a shared-pivot mount from a moving anchor's current world pose to the ground. The
     * ground anchor is first and stores the current world pose. The moving anchor is second. The
     * moving body is read, not changed. Live body pose is read on the server thread.
     *
     * @param level server level that contains the moving body
     * @param moving moving anchor, must not be a ground anchor
     * @return shared-pivot mount with a ground first anchor at the current world pose
     * @throws NullPointerException if {@code level} or {@code moving} is null
     * @throws IllegalArgumentException if {@code moving} is already a ground anchor or uses another
     *     dimension
     * @throws IllegalStateException if the moving body is not loaded or is removed
     */
    public static Mount toGround(ServerLevel level, Anchor moving) {
        if (moving.isGround())
            throw Diagnostic.invalid(
                    "ground_order", "To Connect to the ground, click a movable body");
        var pose =
                moving.world(level)
                        .orElseThrow(() -> Diagnostic.state("body_missing", "Body is not loaded"));
        return shared(Anchor.ground(level, pose.point(), pose.frame()), moving);
    }

    /**
     * Constructs a joint around the first pick without losing the original second pick. The second
     * anchor is first aligned to the first anchor's current world pose, then both anchors are
     * passed to the factory. The returned joint carries this mount through {@link
     * Joint#mounted(Mount)}. No body is moved. Live body state is read on the server thread.
     *
     * @param level server level that contains the anchors
     * @param factory function that builds a joint from the first anchor and the aligned second
     *     anchor
     * @return joint from the factory with this mount attached
     * @throws NullPointerException if {@code level} or {@code factory} is null, or if the factory
     *     returns null
     * @throws IllegalArgumentException if the anchors use another dimension or the returned joint
     *     does not keep the supplied anchor dimensions or body identities
     * @throws IllegalStateException if this is not a shared-pivot mount or a required body is not
     *     loaded or is removed
     */
    public Joint bind(ServerLevel level, BiFunction<Anchor, Anchor, Joint> factory) {
        return factory.apply(first, alignedSecond(level)).mounted(this);
    }

    /**
     * Expresses the second anchor at the first anchor's current world pose without moving either
     * body. The result keeps the second anchor's body. A ground second anchor stores the pose in
     * world space. A body second anchor converts the pose with the inverse of the body's logical
     * pose. Live body state is read on the server thread.
     *
     * @param level server level that contains the anchors
     * @return second anchor with the first anchor's current world pose
     * @throws NullPointerException if {@code level} is null
     * @throws IllegalArgumentException if the anchors use another dimension
     * @throws IllegalStateException if this is not a shared-pivot mount or a required body is not
     *     loaded or is removed
     */
    public Anchor alignedSecond(ServerLevel level) {
        if (method != Method.SHARED_PIVOT)
            throw Diagnostic.state("shared_pivot", "Expected shared pivot");
        var pose =
                first.world(level)
                        .orElseThrow(
                                () -> Diagnostic.state("pivot_missing", "Pivot is not loaded"));
        return second.atWorld(level, pose);
    }

    /** The solver frames have already been checked. The first declaration owns the pick history. */
    static Mount merge(Mount left, Mount right) {
        if (left == null) return right;
        if (right == null || left.equals(right)) return left;
        if (left.method == right.method
                && left.first.equals(right.first)
                && Objects.equals(left.second.body(), right.second.body())) {
            // A shared pivot derives the second frame from A. A point weld ignores the clicked
            // normal.
            if (left.method == Method.SHARED_PIVOT
                    || left.method == Method.POINT_WELD
                            && left.second.point().equals(right.second.point())) return left;
        }
        throw Diagnostic.invalid(
                "mount_conflict", "Conflicting mount geometry or attachment method");
    }

    void validate(Anchor a, Anchor b) {
        if (!first.dimension().equals(a.dimension())
                || !Objects.equals(first.body(), a.body())
                || !Objects.equals(second.body(), b.body()))
            throw Diagnostic.invalid(
                    "attachment_owner", "Attachment point belongs to the wrong body");
    }
}
