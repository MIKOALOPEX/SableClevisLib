package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.AngleArc;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.JointActions;
import com.mikoalopex.sableclevislib.api.RotationLayers;

/** A single native range edits only its axis. A tree replaces the rotation order explicitly. */
record AngleChange(Axis single, AngleArc arc, RotationLayers group) implements DraftMessage.Step {
    static final AngleChange CLEAR = new AngleChange(null, null, null);

    AngleChange {
        if (single != null && (single.ordinal() < 3 || group != null || arc == null || arc.wraps()))
            throw Text.invalid("sableclevistest.angle_change.check_the_single_axis_angle");
    }

    Joint.Range range() {
        return arc.equals(AngleArc.FULL) ? null : new Joint.Range(arc.start(), arc.end());
    }

    String encode() {
        if (single != null)
            return "one:"
                    + single
                    + ":"
                    + DecimalField.degrees(arc.start())
                    + ":"
                    + DecimalField.degrees(arc.end());
        return group == null ? "" : LayerMessage.encode(group);
    }

    static AngleChange decode(String text) {
        if (text.isEmpty()) return CLEAR;
        if (!text.startsWith("one:")) return new AngleChange(null, null, LayerMessage.parse(text));
        var parts = text.split(":", -1);
        if (parts.length != 4)
            throw Text.invalid(
                    "sableclevistest.angle_change.single_axis_angle_parameters_are_incomplete");
        return new AngleChange(
                Axis.valueOf(parts[1]),
                AngleArc.degrees(DecimalField.parse(parts[2]), DecimalField.parse(parts[3])),
                null);
    }

    public Joint apply(Joint original) {
        if (single == null) return LayerMessage.replace(original, group);
        var j = LayerMessage.replace(original, null);
        var range = range();
        var drive = j.drives().get(single);
        if (range != null
                && drive != null
                && drive.angularRate() == 0
                && range.violation(drive.target()) > 1e-9)
            throw Text.invalid("sableclevistest.creation_motion.move_the_drive_target_into_the");
        j = JointActions.from(j).add(single).applyTo(j);
        return range == null ? j.unlimited(single) : j.limit(single, range.min(), range.max());
    }
}
