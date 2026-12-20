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

/**
 * A joint frame in Sable plot coordinates, or world coordinates for the static end whose body is
 * {@code null}. The position is in blocks and the quaternion maps the frame's local axes into body
 * plot space or world space. The record is immutable and validates finite coordinates and a unit
 * rotation quaternion within {@code 1e-6}.
 *
 * @param dimension dimension resource location string
 * @param body Sable body UUID, or {@code null} for the static end
 * @param x x position in blocks
 * @param y y position in blocks
 * @param z z position in blocks
 * @param qx x component of the unit rotation quaternion
 * @param qy y component of the unit rotation quaternion
 * @param qz z component of the unit rotation quaternion
 * @param qw w component of the unit rotation quaternion
 */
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
    /**
     * Creates an anchor with validated coordinates and rotation.
     *
     * @param dimension dimension resource location string
     * @param body Sable body UUID, or {@code null} for the static end
     * @param x x position in blocks
     * @param y y position in blocks
     * @param z z position in blocks
     * @param qx x component of the unit rotation quaternion
     * @param qy y component of the unit rotation quaternion
     * @param qz z component of the unit rotation quaternion
     * @param qw w component of the unit rotation quaternion
     * @throws NullPointerException if {@code dimension} is null
     * @throws IllegalArgumentException if {@code x}, {@code y}, or {@code z} is not finite, or the
     *     quaternion is not a unit rotation within {@code 1e-6}
     */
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

    /**
     * Creates an anchor in the dimension of the server level. The level supplies only the dimension
     * id. The body is not looked up, loaded, or validated.
     *
     * @param level server level that supplies the dimension id
     * @param body Sable body UUID, or {@code null} for the static end
     * @param position position in blocks in body plot space or world space for the static end
     * @param frame unit rotation quaternion in the same coordinate space as the position
     * @return anchor for the supplied body and frame
     * @throws NullPointerException if {@code level}, {@code position}, or {@code frame} is null
     * @throws IllegalArgumentException if the position is not finite or the frame is not a unit
     *     quaternion within {@code 1e-6}
     */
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

    /**
     * Creates a point fixed in this dimension in world space. No body, numerical physics ID, or
     * block is required.
     *
     * @param level server level that supplies the dimension id
     * @param worldPoint world-space position in blocks
     * @param worldFrame world-space unit rotation quaternion
     * @return static anchor with a {@code null} body
     * @throws NullPointerException if {@code level}, {@code worldPoint}, or {@code worldFrame} is
     *     null
     * @throws IllegalArgumentException if the point is not finite or the frame is not a unit
     *     quaternion within {@code 1e-6}
     */
    public static Anchor ground(ServerLevel level, Vector3dc worldPoint, Quaterniondc worldFrame) {
        return local(level, null, worldPoint, worldFrame);
    }

    /**
     * Reports whether this anchor is the static end fixed in world space.
     *
     * @return {@code true} when the body is {@code null}
     */
    public boolean isGround() {
        return body == null;
    }

    /**
     * Resolves an anchor from a picked block position. The supplied block is a storage position,
     * not a projected world block.
     *
     * <p>A loaded Sable sublevel that contains the block supplies the body UUID, and the point and
     * frame stay in plot space. If no sublevel contains the block and the block lies outside the
     * plot bounds of the level container, the result is a ground anchor with the point and frame in
     * world space. A missing container or a block position inside plot bounds without a loaded
     * sublevel is rejected. Live sublevel state is read on the server thread.
     *
     * @param level server level that owns the container
     * @param block block position in storage space
     * @param position point in blocks in the selected coordinate space
     * @param frame unit rotation quaternion in the same coordinate space as the position
     * @return body anchor for the containing sublevel or a ground anchor in world space
     * @throws NullPointerException if {@code level}, {@code block}, {@code position}, or {@code
     *     frame} is null
     * @throws IllegalArgumentException if the container is missing, the block lies in plot bounds
     *     without a loaded sublevel, the position is not finite, or the frame is not a unit
     *     quaternion
     */
    public static Anchor at(
            ServerLevel level, BlockPos block, Vector3dc position, Quaterniondc frame) {
        var sub = Sable.HELPER.getContaining(level, block);
        if (sub != null) return local(level, sub.getUniqueId(), position, frame);
        var container = SubLevelContainer.getContainer(level);
        if (container == null || container.inBounds(block))
            throw Diagnostic.invalid("unloaded_plot", "Unloaded plot or container");
        return ground(level, position, frame);
    }

    /**
     * Returns the position as a new mutable vector.
     *
     * @return new vector with the stored coordinates in blocks
     */
    public Vector3d point() {
        return new Vector3d(x, y, z);
    }

    /**
     * Returns the rotation as a new mutable quaternion.
     *
     * @return new unit quaternion with the stored components
     */
    public Quaterniond frame() {
        return new Quaterniond(qx, qy, qz, qw);
    }

    /**
     * A point and orientation in one coordinate space. The vector and quaternion are mutable
     * objects and are not copied by the record.
     *
     * @param point position in blocks
     * @param frame unit rotation quaternion
     */
    public record Pose(Vector3d point, Quaterniond frame) {}

    /**
     * Applies a body-to-world transform to this frame. The same model-to-world mapping is used for
     * logical and interpolated poses. A static anchor ignores the transform and may receive a
     * {@code null} argument.
     *
     * @param transform body-to-world transform, ignored for a static anchor
     * @return transformed point and orientation, or a copy for a static anchor
     * @throws NullPointerException if this is a body anchor and {@code transform} is null
     */
    public Pose project(Pose3dc transform) {
        if (isGround()) return new Pose(point(), frame());
        return new Pose(
                transform.transformPosition(point()),
                new Quaterniond(transform.orientation()).mul(frame()));
    }

    /**
     * Projects this frame into world space with the loaded body's logical pose. The level dimension
     * must match this anchor's dimension. Live body state is read on the server thread.
     *
     * @param level server level that contains the body
     * @return world-space pose, or {@link Optional#empty()} when the container or body is missing
     *     or the sublevel is removed
     * @throws NullPointerException if {@code level} is null
     * @throws IllegalArgumentException if the level dimension differs from this anchor's dimension
     */
    public Optional<Pose> world(ServerLevel level) {
        checkLevel(level);
        if (body == null) return Optional.of(new Pose(point(), frame()));
        var container = SubLevelContainer.getContainer(level);
        if (container == null
                || !(container.getSubLevel(body) instanceof ServerSubLevel sub)
                || sub.isRemoved()) return Optional.empty();
        return Optional.of(project(sub.logicalPose()));
    }

    /**
     * Converts a common world pivot to this body's storage frame without moving either body. A
     * static anchor stores the supplied world pose unchanged. A body anchor converts the pose with
     * the inverse of the body's logical pose. Live body state is read on the server thread.
     *
     * @param level server level that contains the body
     * @param world world-space pose to store in this anchor's coordinate space
     * @return anchor with this anchor's body and the supplied pose in this anchor's coordinate
     *     space
     * @throws NullPointerException if {@code level}, {@code world}, {@code world.point}, or {@code
     *     world.frame} is null
     * @throws IllegalArgumentException if the level dimension differs from this anchor's dimension
     *     or the resulting frame or point is invalid
     * @throws IllegalStateException if this anchor has a body that is not loaded or is removed
     */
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
