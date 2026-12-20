package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.Objects;

/**
 * Surface picking in block storage space, independent of world pose and rendering. The record
 * stores the snapping mode and the grid point count per side.
 *
 * @param mode surface snapping mode
 * @param count grid point count per side, at least 2
 */
public record FacePick(Mode mode, int count) {
    /** Surface snapping modes. */
    public enum Mode {
        /** Keep the exact picked point. */
        FREE,
        /** Move the two in-face coordinates to {@code 0.5} and keep the normal coordinate. */
        FACE,
        /** Move the point to the block center at {@code 0.5} on every axis. */
        CENTER,
        /**
         * Snap the two in-face coordinates to a uniform grid with {@code count} points per side.
         */
        GRID
    }

    /** Default setting with {@link Mode#FREE} and three grid points per side. */
    public static final FacePick DEFAULT = new FacePick(Mode.FREE, 3);

    /**
     * Creates a pick setting.
     *
     * @param mode surface snapping mode
     * @param count grid point count per side, at least 2
     * @throws NullPointerException if {@code mode} is null
     * @throws IllegalArgumentException if {@code count} is less than 2
     */
    public FacePick {
        Objects.requireNonNull(mode);
        if (count < 2)
            throw Diagnostic.invalid(
                    "insufficient_points", "At least two points are required per side");
    }

    /**
     * A picked block face and the resulting point. U and V follow the two positive storage axes in
     * XYZ order.
     *
     * @param block block position of the hit
     * @param face picked face direction
     * @param point picked point in blocks
     * @param u U grid index for {@link Mode#GRID}, otherwise {@code -1}
     * @param v V grid index for {@link Mode#GRID}, otherwise {@code -1}
     */
    public record Hit(BlockPos block, Direction face, Vector3d point, int u, int v) {
        /**
         * Returns a rotation that maps local positive X to the outward face normal.
         *
         * @return new rotation quaternion for the picked face
         * @throws NullPointerException if the face is null
         */
        public Quaterniond frame() {
            return new Quaterniond()
                    .rotationTo(1, 0, 0, face.getStepX(), face.getStepY(), face.getStepZ());
        }
    }

    /**
     * Returns the component index for U on a face. U is the lower of the two axes other than the
     * face normal in XYZ order.
     *
     * @param face face normal
     * @return component index from {@code 0} to {@code 2}
     * @throws NullPointerException if {@code face} is null
     */
    public static int uAxis(Direction face) {
        return face.getAxis() == Direction.Axis.X ? 1 : 0;
    }

    /**
     * Returns the component index for V on a face. V is the higher of the two axes other than the
     * face normal in XYZ order.
     *
     * @param face face normal
     * @return component index from {@code 0} to {@code 2}
     * @throws NullPointerException if {@code face} is null
     */
    public static int vAxis(Direction face) {
        return face.getAxis() == Direction.Axis.Z ? 1 : 2;
    }

    /**
     * Resolves a hit point on a block and applies this setting's snapping. The hit is relative to
     * the supplied block origin.
     *
     * <p>FREE keeps the point. FACE sets the U and V coordinates to {@code 0.5} and keeps the
     * normal coordinate. CENTER sets all three coordinates to {@code 0.5}. GRID clamps the U and V
     * inputs to the block range, snaps them to the nearest of {@code count} evenly spaced values,
     * and keeps the normal coordinate. Grid ties choose the lower index.
     *
     * @param block block position of the hit
     * @param face picked face direction
     * @param hit hit point in the same coordinate space as the block
     * @return immutable block position, snapped point, and grid indices for GRID
     * @throws NullPointerException if {@code block} or {@code hit} is null, or if FACE or GRID
     *     snapping uses a null {@code face}
     * @throws IllegalArgumentException if the hit is not finite or lies outside {@code x} and
     *     {@code z} from {@code -1e-4} to {@code 1.0001} or {@code y} from {@code -1e-4} to {@code
     *     1.5001} relative to the block origin
     */
    public Hit resolve(BlockPos block, Direction face, Vector3dc hit) {
        var p = new Vector3d(hit).sub(block.getX(), block.getY(), block.getZ());
        if (!p.isFinite()
                || p.x < -1e-4
                || p.x > 1.0001
                || p.y < -1e-4
                || p.y > 1.5001
                || p.z < -1e-4
                || p.z > 1.0001)
            throw Diagnostic.invalid(
                    "hit_bounds", "Hit point is outside the block. Please pick again");
        int u = -1, v = -1;
        if (mode == Mode.CENTER) p.set(.5);
        if (mode == Mode.GRID || mode == Mode.FACE) {
            int i = uAxis(face), j = vAxis(face);
            if (mode == Mode.GRID) {
                u = index(p.get(i));
                v = index(p.get(j));
                p.setComponent(i, coordinate(u)).setComponent(j, coordinate(v));
            } else p.setComponent(i, .5).setComponent(j, .5);
        }
        return new Hit(
                block.immutable(), face, p.add(block.getX(), block.getY(), block.getZ()), u, v);
    }

    private int index(double x) {
        return (int) Math.ceil(Math.clamp(x, 0, 1) * (count - 1) - .5);
    }

    /**
     * Returns the normalized coordinate of a grid point. Valid indices run from {@code 0} to {@code
     * count - 1} and give coordinates from {@code 0} to {@code 1}. Out-of-range indices are not
     * validated.
     *
     * @param index grid point index
     * @return coordinate {@code index / (count - 1)}
     */
    public double coordinate(int index) {
        return (double) index / (count - 1);
    }
}
