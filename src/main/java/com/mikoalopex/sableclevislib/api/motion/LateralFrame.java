package com.mikoalopex.sableclevislib.api.motion;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.RailPath;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/**
 * One follower's transverse axes shared by projection, drive measurement and guide placement. The
 * frame combines the movement reference choice with the latest measured anchor poses.
 *
 * <p>Instances hold mutable measurement state for one follower and are not thread-safe.
 */
public final class LateralFrame {
    private final RailPath path;
    private final AxisFrame.Resolver resolver;
    private final boolean preferZ, linked, dynamic;
    private final Quaterniond attitude = new Quaterniond();
    private final Quaterniond world = new Quaterniond(), measured = new Quaterniond();

    private LateralFrame(Joint joint) {
        path = joint.path();
        var frame = joint.movementFrame();
        resolver = new AxisFrame.Resolver(frame, joint.a(), joint.b());
        preferZ = joint.freedoms().preferZ();
        linked = frame.space() == AxisFrame.Space.LINKED;
        dynamic = frame.dynamic(joint.a());
    }

    /**
     * Creates the lateral frame for a joint that has a path, a movement frame other than the
     * canonical {@link AxisFrame#TANGENT} frame, and at least one enabled transverse coordinate.
     *
     * @param joint joint to inspect
     * @return a new lateral frame, or {@code null} when no lateral frame is needed
     * @throws NullPointerException if {@code joint} is null
     */
    public static LateralFrame forJoint(Joint joint) {
        return joint.path() != null
                        && !joint.movementFrame().equals(AxisFrame.TANGENT)
                        && joint.freedoms().lateral()
                ? new LateralFrame(joint)
                : null;
    }

    /**
     * Reports whether the movement frame can change relative to anchor A as the bodies move.
     *
     * @return {@code true} for body B axes or world axes with a non-ground first anchor
     */
    public boolean dynamic() {
        return dynamic;
    }

    /**
     * Stores the measured anchor poses used to resolve lateral axes. Both rotations are copied and
     * are used by later {@link #orient} calls.
     *
     * @param worldA world orientation of the first anchor frame
     * @param relative rotation from the first anchor frame to the second
     * @throws NullPointerException if either rotation is null
     */
    public void pose(Quaterniondc worldA, Quaterniondc relative) {
        world.set(worldA);
        measured.set(relative);
    }

    /**
     * Resolves the orientation used for lateral coordinates at a path cursor. When the movement
     * frame uses {@link AxisFrame.Space#LINKED}, the path attitude at the cursor supplies the
     * linked rotation. The selected lateral axis is projected into the plane normal to the tangent
     * and the result is the tangent frame rotated around its local X axis. The preferred transverse
     * axis comes from the joint's freedom settings. The stored poses must describe the same
     * follower state as the cursor.
     *
     * @param cursor cursor on this frame's path, used only by a linked movement frame
     * @param tangent travel frame with local X along the path tangent, may be the same instance as
     *     {@code out}
     * @param out destination orientation
     * @throws NullPointerException if {@code tangent} or {@code out} is null, or if {@code cursor}
     *     is null for a linked movement frame
     */
    public void orient(RailPath.Cursor cursor, Quaterniondc tangent, Quaterniond out) {
        if (linked) path.orientation(cursor, attitude);
        resolver.lateral(world, measured, tangent, attitude, preferZ, out);
    }
}
