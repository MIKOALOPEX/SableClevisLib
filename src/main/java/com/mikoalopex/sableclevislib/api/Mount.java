package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import net.minecraft.server.level.ServerLevel;

import java.util.Objects;
import java.util.function.BiFunction;

/** Original mounting references, independent of the frames used by the physics solver. */
public record Mount(Anchor first, Anchor second, Method method) {
    public enum Method {
        SHARED_PIVOT,
        POINT_WELD,
        FACE_WELD
    }

    public Mount {
        Objects.requireNonNull(method);
        if (!first.dimension().equals(second.dimension())
                || Objects.equals(first.body(), second.body()))
            throw Diagnostic.invalid(
                    "distinct_pair", "Requires two different bodies in the same dimension");
    }

    public static Mount shared(Anchor pivot, Anchor target) {
        return new Mount(pivot, target, Method.SHARED_PIVOT);
    }

    public static Mount toGround(ServerLevel level, Anchor moving) {
        if (moving.isGround())
            throw Diagnostic.invalid(
                    "ground_order", "To Connect to the ground, click a movable body");
        var pose =
                moving.world(level)
                        .orElseThrow(() -> Diagnostic.state("body_missing", "Body is not loaded"));
        return shared(Anchor.ground(level, pose.point(), pose.frame()), moving);
    }

    /** Construct a joint around the first pick without losing the original second pick. */
    public Joint bind(ServerLevel level, BiFunction<Anchor, Anchor, Joint> factory) {
        return factory.apply(first, alignedSecond(level)).mounted(this);
    }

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
