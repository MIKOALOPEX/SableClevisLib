package com.mikoalopex.clevisprobe;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Stores client preferences for previews, overlays and motion trails. */
final class DisplayOptions {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    static final ModConfigSpec.BooleanValue ENABLED = BUILDER.define("enabled", true);
    static final ModConfigSpec.BooleanValue PICK = BUILDER.define("placementPreview", true);
    static final ModConfigSpec.BooleanValue POINTS = BUILDER.define("anchorsAndControls", true);
    static final ModConfigSpec.BooleanValue LINKS = BUILDER.define("connections", true);
    static final ModConfigSpec.BooleanValue TRACK = BUILDER.define("plannedPath", true);
    static final ModConfigSpec.BooleanValue AXIS = BUILDER.define("axisAndLimits", true);
    static final ModConfigSpec.BooleanValue TARGET = BUILDER.define("driveAndLock", true);
    static final ModConfigSpec.BooleanValue TRAIL = BUILDER.define("actualTrail", false);
    static final ModConfigSpec.BooleanValue OTHERS = BUILDER.define("otherOwnSlots", false);
    static final ModConfigSpec.BooleanValue HUD = BUILDER.define("wandHud", true);
    static final ModConfigSpec.BooleanValue HIDDEN = BUILDER.define("showOccluded", false);
    static final ModConfigSpec SPEC = BUILDER.build();

    static void toggle(ModConfigSpec.BooleanValue option) {
        option.set(!option.get());
        SPEC.save();
    }

    private DisplayOptions() {}
}
