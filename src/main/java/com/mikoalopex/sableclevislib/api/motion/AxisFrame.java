package com.mikoalopex.sableclevislib.api.motion;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Point;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

import java.util.Objects;

/**
 * A reference space with an optional local orientation. X is exact and Y fixes the roll. The
 * directions are normalized, and the local Z axis is the normalized cross product of X and Y.
 * Directions that equal the canonical positive X and Y vectors produce the identity orientation.
 *
 * <p>Instances are immutable and safe for concurrent use.
 *
 * @param space reference space selection
 * @param x nonzero direction used as the local X axis
 * @param y nonzero direction that fixes roll around X
 */
public record AxisFrame(Space space, Point x, Point y) {
    /** Reference space selection. Some spaces require path or anchor context when resolved. */
    public enum Space {
        /** Automatic rotation axes that follow body A, or body B when anchor A is on the ground. */
        AUTO,
        /** Axes fixed to the local orientation of the first anchor. */
        ANCHOR,
        /** Axes fixed to the local coordinate axes of the first body. */
        BODY_A,
        /** Axes fixed to the local coordinate axes of the second body. */
        BODY_B,
        /** Axes fixed to world directions. */
        WORLD,
        /** Axes defined by the path travel tangent, with local X along travel. */
        TANGENT,
        /** Axes defined by the linked path attitude. */
        LINKED
    }

    private static final Point X = new Point(1, 0, 0), Y = new Point(0, 1, 0);

    /** Automatic rotation axes with canonical unit directions. */
    public static final AxisFrame AUTO = new AxisFrame(Space.AUTO, X, Y);

    /** Canonical unit axes fixed to the first anchor frame. */
    public static final AxisFrame ANCHOR = new AxisFrame(Space.ANCHOR, X, Y);

    /** Canonical unit axes fixed to body A. */
    public static final AxisFrame BODY_A = new AxisFrame(Space.BODY_A, X, Y);

    /** Canonical unit axes fixed to body B. */
    public static final AxisFrame BODY_B = new AxisFrame(Space.BODY_B, X, Y);

    /** Canonical unit axes fixed to world directions. */
    public static final AxisFrame WORLD = new AxisFrame(Space.WORLD, X, Y);

    /** Canonical unit axes based on the path tangent. */
    public static final AxisFrame TANGENT = new AxisFrame(Space.TANGENT, X, Y);

    /** Canonical unit axes based on the linked path attitude. */
    public static final AxisFrame LINKED = new AxisFrame(Space.LINKED, X, Y);

    /**
     * Validates the reference space and both directions.
     *
     * @param space reference space selection
     * @param x nonzero direction used as the local X axis
     * @param y nonzero direction that fixes roll around X
     * @throws NullPointerException if {@code space} is null
     * @throws IllegalArgumentException if {@code x} or {@code y} is null, zero length, or collinear
     *     with the other direction
     */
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

    /**
     * Returns the canonical frame for a reference space.
     *
     * @param space reference space selection
     * @return the predefined frame with unit directions for {@code space}
     * @throws NullPointerException if {@code space} is null
     */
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

    /**
     * Reports whether either direction differs from the canonical positive X or Y vector. Scaling
     * alone makes the frame custom because the stored directions differ.
     *
     * @return {@code true} if either direction is not the canonical vector
     */
    public boolean custom() {
        return !x.equals(X) || !y.equals(Y);
    }

    /**
     * Prefer the first structure's local axes. When the base is ground, use the moving structure.
     * Fixed spaces return this instance. Custom directions are kept when automatic selection is
     * resolved.
     *
     * @param a first anchor, consulted only for automatic axes
     * @return this frame for a fixed space, otherwise the resolved body frame
     * @throws NullPointerException if anchor A is null and automatic axes need to resolve
     */
    public AxisFrame forBase(Anchor a) {
        if (space != Space.AUTO) return this;
        var selected = a.isGround() ? BODY_B : BODY_A;
        return custom() ? new AxisFrame(selected.space, x, y) : selected;
    }

    /**
     * Whether the axes can change relative to A as the bodies move. Body B axes follow the second
     * body, and world axes change relative to a non-ground first body. Tangent and linked spaces
     * are driven by path data rather than body motion.
     *
     * @param a first anchor
     * @return {@code true} for body B axes or world axes with a non-ground first anchor
     * @throws NullPointerException if anchor A is needed for resolution and is null
     */
    public boolean dynamic(Anchor a) {
        var selected = forBase(a).space();
        return selected == Space.BODY_B || selected == Space.WORLD && !a.isGround();
    }

    /**
     * Preserve an explicit body choice when a conversion reverses the endpoints. Body A and body B
     * are exchanged, while directions and all other spaces are unchanged.
     *
     * @return a frame with body spaces exchanged, or this frame when no body space is selected
     */
    public AxisFrame swappedBodies() {
        return switch (space) {
            case BODY_A -> new AxisFrame(Space.BODY_B, x, y);
            case BODY_B -> new AxisFrame(Space.BODY_A, x, y);
            default -> this;
        };
    }

    /**
     * Rejects axes that require path data.
     *
     * @return this frame
     * @throws IllegalArgumentException if the space is {@link Space#TANGENT} or {@link
     *     Space#LINKED}
     */
    public AxisFrame requireRigid() {
        if (space == Space.TANGENT || space == Space.LINKED)
            throw Diagnostic.invalid("path_required", "A path is required");
        return this;
    }

    /**
     * Builds the unit orientation described by the stored directions. Local X follows {@code x},
     * local Z follows the normalized cross product of X and Y, and Y is recomputed to complete a
     * right-handed frame. Canonical directions return the identity rotation.
     *
     * @return a new orientation for these axes
     */
    public Quaterniond basis() {
        if (!custom()) return new Quaterniond();
        var first = x.vector().normalize();
        var third = first.cross(y.vector(), new Vector3d()).normalize();
        var second = third.cross(first, new Vector3d());
        return new Quaterniond().setFromNormalized(new Matrix3d(first, second, third)).normalize();
    }

    /**
     * Resolve relative to the first picked frame. The measured rotation is inverse(A) times B. The
     * frame's space selects which anchors and rotations contribute, and unused inputs may be null.
     * The result is the solver-local orientation for the resolved space.
     *
     * @param a first anchor
     * @param b second anchor
     * @param worldA world orientation of the first anchor frame
     * @param measured rotation from the first anchor frame to the second
     * @param tangent travel frame with local X along the path tangent
     * @param linked linked path attitude
     * @param out destination orientation
     * @throws NullPointerException if a required anchor, rotation, or {@code out} is null
     */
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
     * The returned orientation has local X along the tangent. The normal component of its positive
     * Z axis follows the projected lateral direction when {@code preferZ} is true, and the normal
     * component of its positive Y axis follows it otherwise. If that normal component is nearly
     * zero, the other transverse axis is used.
     *
     * <p>The lateral direction comes from the resolved reference frame. The result is the tangent
     * frame rotated around its local X axis.
     *
     * @param a first anchor
     * @param b second anchor
     * @param worldA world orientation of the first anchor frame
     * @param measured rotation from the first anchor frame to the second
     * @param tangent travel frame with local X along the path tangent
     * @param linked linked path attitude
     * @param preferZ whether positive Z is the preferred lateral axis
     * @param out destination orientation
     * @throws NullPointerException if a required anchor, rotation, tangent, or {@code out} is null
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

    /**
     * Precomputed body offsets and reusable scratch for one controller or observer. The selected
     * space and anchor offsets are fixed at construction. Scratch fields are reused by method
     * calls, so instances are not thread-safe.
     */
    public static final class Resolver {
        private final Space space;
        private final Quaterniond offset;
        private final Quaterniond candidate = new Quaterniond();
        private final Vector3d direction = new Vector3d();

        /**
         * Prepares resolution for a frame and two anchors. Automatic axes resolve against the first
         * anchor, and a ground first anchor makes world axes use body A. Body-space offsets absorb
         * the selected anchor frame.
         *
         * @param frame reference axes
         * @param a first anchor
         * @param b second anchor
         * @throws NullPointerException if a required argument is null
         */
        public Resolver(AxisFrame frame, Anchor a, Anchor b) {
            var selected = frame.forBase(a).space;
            space = selected == Space.WORLD && a.isGround() ? Space.BODY_A : selected;
            offset = frame.basis();
            if (space == Space.BODY_A) offset.premul(a.frame().conjugate());
            if (space == Space.BODY_B) offset.premul(b.frame().conjugate());
        }

        /**
         * Writes the orientation resolved for the configured space. Inputs that the configured
         * space does not use may be null.
         *
         * @param worldA world orientation of the first anchor frame
         * @param measured rotation from the first anchor frame to the second
         * @param tangent travel frame with local X along the path tangent
         * @param linked linked path attitude
         * @param out destination orientation
         * @throws NullPointerException if a required rotation or {@code out} is null
         */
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

        /**
         * Aligns the configured lateral axis with a tangent frame. The result has local X along the
         * tangent. The normal component of its positive Z axis follows the projected lateral
         * direction when {@code preferZ} is true, and the normal component of its positive Y axis
         * follows it otherwise. If that normal component is nearly zero, the other transverse axis
         * is used.
         *
         * @param worldA world orientation of the first anchor frame
         * @param measured rotation from the first anchor frame to the second
         * @param tangent travel frame with local X along the path tangent
         * @param linked linked path attitude
         * @param preferZ whether positive Z is the preferred lateral axis
         * @param out destination orientation
         * @throws NullPointerException if a required rotation, tangent, or {@code out} is null
         */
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
