package com.mikoalopex.sableclevislib.api.motion;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.RailPath;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/** One follower's transverse axes shared by projection, drive measurement and guide placement. */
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

    public static LateralFrame forJoint(Joint joint) {
        return joint.path() != null
                        && !joint.movementFrame().equals(AxisFrame.TANGENT)
                        && joint.freedoms().lateral()
                ? new LateralFrame(joint)
                : null;
    }

    public boolean dynamic() {
        return dynamic;
    }

    public void pose(Quaterniondc worldA, Quaterniondc relative) {
        world.set(worldA);
        measured.set(relative);
    }

    public void orient(RailPath.Cursor cursor, Quaterniondc tangent, Quaterniond out) {
        if (linked) path.orientation(cursor, attitude);
        resolver.lateral(world, measured, tangent, attitude, preferZ, out);
    }
}
