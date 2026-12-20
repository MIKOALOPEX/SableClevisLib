package com.mikoalopex.sableclevislib.api.motion;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Point;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

import java.util.Objects;

/** A reference space with an optional local orientation. X is exact and Y fixes the roll. */
public record AxisFrame(Space space, Point x, Point y) {
    public enum Space {
        AUTO,
        ANCHOR,
        BODY_A,
        BODY_B,
        WORLD,
        TANGENT,
        LINKED
    }

    private static final Point X = new Point(1, 0, 0), Y = new Point(0, 1, 0);
    public static final AxisFrame AUTO = new AxisFrame(Space.AUTO, X, Y);
    public static final AxisFrame ANCHOR = new AxisFrame(Space.ANCHOR, X, Y);
    public static final AxisFrame BODY_A = new AxisFrame(Space.BODY_A, X, Y);
    public static final AxisFrame BODY_B = new AxisFrame(Space.BODY_B, X, Y);
    public static final AxisFrame WORLD = new AxisFrame(Space.WORLD, X, Y);
    public static final AxisFrame TANGENT = new AxisFrame(Space.TANGENT, X, Y);
    public static final AxisFrame LINKED = new AxisFrame(Space.LINKED, X, Y);

    public AxisFrame {
        Objects.requireNonNull(space);
        if (x == null
                || y == null
                || x.vector().lengthSquared() < 1e-14
                || y.vector().lengthSquared() < 1e-14
                || x.vector().normalize().cross(y.vector().normalize()).lengthSquared() < 1e-12)
            throw Diagnostic.invalid(
                    "reference_axes", "Reference axes must be nonzero and not collinear");
    }

    public static AxisFrame of(Space space) {
        return switch (space) {
            case AUTO -> AUTO;
            case ANCHOR -> ANCHOR;
            case BODY_A -> BODY_A;
            case BODY_B -> BODY_B;
            case WORLD -> WORLD;
            case TANGENT -> TANGENT;
            case LINKED -> LINKED;
        };
    }

    public boolean custom() {
        return !x.equals(X) || !y.equals(Y);
    }

    /**
     * Prefer the first structure's local axes. When the base is ground, use the moving structure.
     */
    public AxisFrame forBase(Anchor a) {
        if (space != Space.AUTO) return this;
        var selected = a.isGround() ? BODY_B : BODY_A;
        return custom() ? new AxisFrame(selected.space, x, y) : selected;
    }

    /** Whether the axes can change relative to A as the bodies move. */
    public boolean dynamic(Anchor a) {
        var selected = forBase(a).space();
        return selected == Space.BODY_B || selected == Space.WORLD && !a.isGround();
    }

    /** Preserve an explicit body choice when a conversion reverses the endpoints. */
    public AxisFrame swappedBodies() {
        return switch (space) {
            case BODY_A -> new AxisFrame(Space.BODY_B, x, y);
            case BODY_B -> new AxisFrame(Space.BODY_A, x, y);
            default -> this;
        };
    }

    public AxisFrame requireRigid() {
        if (space == Space.TANGENT || space == Space.LINKED)
            throw Diagnostic.invalid("path_required", "A path is required");
        return this;
    }

    public Quaterniond basis() {
        if (!custom()) return new Quaterniond();
        var first = x.vector().normalize();
        var third = first.cross(y.vector(), new Vector3d()).normalize();
        var second = third.cross(first, new Vector3d());
        return new Quaterniond().setFromNormalized(new Matrix3d(first, second, third)).normalize();
    }

    /** Resolve relative to the first picked frame. The measured rotation is inverse(A) times B. */
    public void resolve(
            Anchor a,
            Anchor b,
            Quaterniondc worldA,
            Quaterniondc measured,
            Quaterniondc tangent,
            Quaterniondc linked,
            Quaterniond out) {
        new Resolver(this, a, b).resolve(worldA, measured, tangent, linked, out);
    }

    /**
     * Keep travel tangent to the path and project the selected lateral axis into its normal plane.
     */
    public void lateral(
            Anchor a,
            Anchor b,
            Quaterniondc worldA,
            Quaterniondc measured,
            Quaterniondc tangent,
            Quaterniondc linked,
            boolean preferZ,
            Quaterniond out) {
        new Resolver(this, a, b).lateral(worldA, measured, tangent, linked, preferZ, out);
    }

    /** Precomputed body offsets and reusable scratch for one controller or observer. */
    public static final class Resolver {
        private final Space space;
        private final Quaterniond offset;
        private final Quaterniond candidate = new Quaterniond();
        private final Vector3d direction = new Vector3d();

        public Resolver(AxisFrame frame, Anchor a, Anchor b) {
            var selected = frame.forBase(a).space;
            space = selected == Space.WORLD && a.isGround() ? Space.BODY_A : selected;
            offset = frame.basis();
            if (space == Space.BODY_A) offset.premul(a.frame().conjugate());
            if (space == Space.BODY_B) offset.premul(b.frame().conjugate());
        }

        public void resolve(
                Quaterniondc worldA,
                Quaterniondc measured,
                Quaterniondc tangent,
                Quaterniondc linked,
                Quaterniond out) {
            switch (space) {
                case AUTO -> throw new AssertionError(space);
                case ANCHOR, BODY_A -> out.set(offset);
                case BODY_B -> out.set(measured).mul(offset);
                case WORLD -> out.set(worldA).conjugate().mul(offset);
                case TANGENT -> out.set(tangent).mul(offset);
                case LINKED -> out.set(linked).mul(offset);
            }
        }

        public void lateral(
                Quaterniondc worldA,
                Quaterniondc measured,
                Quaterniondc tangent,
                Quaterniondc linked,
                boolean preferZ,
                Quaterniond out) {
            resolve(worldA, measured, tangent, linked, candidate);
            project(tangent, preferZ);
            if (direction.y * direction.y + direction.z * direction.z < 1e-12) {
                preferZ = !preferZ;
                project(tangent, preferZ);
            }
            double roll =
                    preferZ
                            ? Math.atan2(-direction.y, direction.z)
                            : Math.atan2(direction.z, direction.y);
            out.set(tangent).rotateX(roll);
        }

        private void project(Quaterniondc tangent, boolean z) {
            if (z) candidate.transformPositiveZ(direction);
            else candidate.transformPositiveY(direction);
            tangent.transformInverse(direction);
        }
    }
}
