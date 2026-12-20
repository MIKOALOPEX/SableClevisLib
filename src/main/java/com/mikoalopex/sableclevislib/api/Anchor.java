package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3dc;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/** A joint frame in Sable plot coordinates, or world coordinates for the static end (null body). */
public record Anchor(
        String dimension,
        UUID body,
        double x,
        double y,
        double z,
        double qx,
        double qy,
        double qz,
        double qw) {
    public Anchor {
        Objects.requireNonNull(dimension);
        double norm = qx * qx + qy * qy + qz * qz + qw * qw;
        if (!Double.isFinite(x)
                || !Double.isFinite(y)
                || !Double.isFinite(z)
                || !Double.isFinite(norm)
                || Math.abs(norm - 1) > 1e-6)
            throw Diagnostic.invalid(
                    "nonfinite_frame", "Expected finite coordinates and a unit rotation");
    }

    public static Anchor local(
            ServerLevel level, UUID body, Vector3dc position, Quaterniondc frame) {
        return new Anchor(
                level.dimension().location().toString(),
                body,
                position.x(),
                position.y(),
                position.z(),
                frame.x(),
                frame.y(),
                frame.z(),
                frame.w());
    }

    /** A point fixed in this dimension. No numerical physics ID or block is required. */
    public static Anchor ground(ServerLevel level, Vector3dc worldPoint, Quaterniondc worldFrame) {
        return local(level, null, worldPoint, worldFrame);
    }

    public boolean isGround() {
        return body == null;
    }

    /** The supplied block is a storage position, not a projected world block. */
    public static Anchor at(
            ServerLevel level, BlockPos block, Vector3dc position, Quaterniondc frame) {
        var sub = Sable.HELPER.getContaining(level, block);
        if (sub != null) return local(level, sub.getUniqueId(), position, frame);
        var container = SubLevelContainer.getContainer(level);
        if (container == null || container.inBounds(block))
            throw Diagnostic.invalid("unloaded_plot", "Unloaded plot or container");
        return ground(level, position, frame);
    }

    public Vector3d point() {
        return new Vector3d(x, y, z);
    }

    public Quaterniond frame() {
        return new Quaterniond(qx, qy, qz, qw);
    }

    public record Pose(Vector3d point, Quaterniond frame) {}

    /** Use the same model-to-world mapping for logical and interpolated poses. */
    public Pose project(Pose3dc transform) {
        if (isGround()) return new Pose(point(), frame());
        return new Pose(
                transform.transformPosition(point()),
                new Quaterniond(transform.orientation()).mul(frame()));
    }

    public Optional<Pose> world(ServerLevel level) {
        checkLevel(level);
        if (body == null) return Optional.of(new Pose(point(), frame()));
        var container = SubLevelContainer.getContainer(level);
        if (container == null
                || !(container.getSubLevel(body) instanceof ServerSubLevel sub)
                || sub.isRemoved()) return Optional.empty();
        return Optional.of(project(sub.logicalPose()));
    }

    /** Convert a common world pivot to this body's storage frame without moving either body. */
    public Anchor atWorld(ServerLevel level, Pose world) {
        checkLevel(level);
        if (isGround()) return ground(level, world.point, world.frame);
        var container = SubLevelContainer.getContainer(level);
        var sub = container == null ? null : container.getSubLevel(body);
        if (sub == null || sub.isRemoved())
            throw Diagnostic.state("body_unloaded", "Body not loaded");
        var pose = sub.logicalPose();
        return local(
                level,
                body,
                pose.transformPositionInverse(new Vector3d(world.point)),
                new Quaterniond(pose.orientation()).invert().mul(world.frame).normalize());
    }

    void checkLevel(ServerLevel level) {
        if (!dimension.equals(level.dimension().location().toString()))
            throw Diagnostic.invalid("wrong_dimension", "Wrong dimension");
    }
}
