package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.api.motion.AxisFrame;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.Objects;

/** Installation and load settings shared by edits to a joint's motion. */
public record JointOptions(
        boolean contacts,
        LoadPolicy load,
        RopeSpec rope,
        Mount mount,
        AxisFrame movement,
        AxisFrame rotation) {
    public JointOptions(boolean contacts, LoadPolicy load, RopeSpec rope, Mount mount) {
        this(contacts, load, rope, mount, null, null);
    }

    public static final JointOptions DEFAULT = new JointOptions(true, LoadPolicy.OFF, null, null);

    public JointOptions {
        Objects.requireNonNull(load);
        // The default needs no extra data in saved requests and view packets.
        if (AxisFrame.ANCHOR.equals(movement)) movement = null;
        if (AxisFrame.AUTO.equals(rotation)) rotation = null;
        if (movement != null && movement.space() == AxisFrame.Space.AUTO)
            throw Diagnostic.invalid("auto_rotation", "Automatic axes apply to rotation only");
        if (movement != null) movement.requireRigid();
        if (rotation != null) rotation.requireRigid();
    }

    JointOptions withFrames(AxisFrame linear, AxisFrame angular) {
        return new JointOptions(contacts, load, rope, mount, linear, angular);
    }

    JointOptions settings(boolean enabled, LoadPolicy policy, RopeSpec cable, Mount installation) {
        return new JointOptions(enabled, policy, cable, installation, movement, rotation);
    }
}
