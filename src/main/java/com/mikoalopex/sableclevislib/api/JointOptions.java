package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.api.motion.AxisFrame;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.Objects;

/**
 * Installation and load settings shared by edits to a joint's motion. Movement ANCHOR and rotation
 * AUTO are stored as null. Reference frames must be rigid, and only rotation may use AUTO. Rope,
 * contact and kind compatibility is checked when the options are used in a Joint.
 *
 * @param contacts whether contacts between the two bodies are enabled
 * @param load load policy, not null
 * @param rope rope settings for a rope joint, or null
 * @param mount original pick history, or null
 * @param movement movement reference frame, null for ANCHOR
 * @param rotation rotation reference frame, null for AUTO
 */
public record JointOptions(
        boolean contacts,
        LoadPolicy load,
        RopeSpec rope,
        Mount mount,
        AxisFrame movement,
        AxisFrame rotation) {
    /**
     * Create options with default reference frames, ANCHOR for movement and AUTO for rotation.
     *
     * @param contacts whether contacts between the two bodies are enabled
     * @param load load policy, not null
     * @param rope rope settings, or null
     * @param mount original pick history, or null
     * @throws NullPointerException if load is null
     */
    public JointOptions(boolean contacts, LoadPolicy load, RopeSpec rope, Mount mount) {
        this(contacts, load, rope, mount, null, null);
    }

    /**
     * Options with contacts enabled, no load compensation, no rope, no mount and default frames.
     */
    public static final JointOptions DEFAULT = new JointOptions(true, LoadPolicy.OFF, null, null);

    /**
     * Normalize reference frames and validate the options.
     *
     * @param contacts whether contacts between the two bodies are enabled
     * @param load load policy, not null
     * @param rope rope settings, or null
     * @param mount original pick history, or null
     * @param movement movement reference frame, null or ANCHOR for the default
     * @param rotation rotation reference frame, null or AUTO for the default
     * @throws NullPointerException if load is null
     * @throws IllegalArgumentException if a frame is non-rigid or movement uses AUTO
     */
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
