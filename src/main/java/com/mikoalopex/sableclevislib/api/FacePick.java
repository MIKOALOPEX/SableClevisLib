package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.Objects;

/** Surface picking in block storage space, independent of world pose and rendering. */
public record FacePick(Mode mode, int count) {
    public enum Mode {
        FREE,
        FACE,
        CENTER,
        GRID
    }

    public static final FacePick DEFAULT = new FacePick(Mode.FREE, 3);

    public FacePick {
        Objects.requireNonNull(mode);
        if (count < 2)
            throw Diagnostic.invalid(
                    "insufficient_points", "At least two points are required per side");
    }

    /** U and V follow the two positive storage axes in XYZ order. */
    public record Hit(BlockPos block, Direction face, Vector3d point, int u, int v) {
        public Quaterniond frame() {
            return new Quaterniond()
                    .rotationTo(1, 0, 0, face.getStepX(), face.getStepY(), face.getStepZ());
        }
    }

    public static int uAxis(Direction face) {
        return face.getAxis() == Direction.Axis.X ? 1 : 0;
    }

    public static int vAxis(Direction face) {
        return face.getAxis() == Direction.Axis.Z ? 1 : 2;
    }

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

    public double coordinate(int index) {
        return (double) index / (count - 1);
    }
}
