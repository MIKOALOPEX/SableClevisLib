package com.mikoalopex.sableclevislib.api;

import java.util.Objects;

/** Installation and load settings shared by edits to a joint's motion. */
public record JointOptions(boolean contacts, LoadPolicy load, RopeSpec rope, Mount mount) {
    public static final JointOptions DEFAULT = new JointOptions(true, LoadPolicy.OFF, null, null);

    public JointOptions {
        Objects.requireNonNull(load);
    }
}
