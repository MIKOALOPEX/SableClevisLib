package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joint.Axis;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;

/** Describes motion axes and builds command suggestions for a selected joint. */
final class ProbeAxes {
    private ProbeAxes() {}

    static String label(Axis axis) {
        return switch (axis) {
            case TX -> Text.get("sableclevistest.probe_axes.move_along_x");
            case TY -> Text.get("sableclevistest.probe_axes.move_along_y");
            case TZ -> Text.get("sableclevistest.probe_axes.move_along_z");
            case RX -> Text.get("sableclevistest.probe_axes.rotate_around_x");
            case RY -> Text.get("sableclevistest.probe_axes.rotate_around_y");
            case RZ -> Text.get("sableclevistest.probe_axes.rotate_around_z");
        };
    }

    static String pathLabel(Axis axis) {
        return axis == Axis.TX
                ? Text.get("sableclevistest.joint_tree.move_along_path")
                : label(axis);
    }

    static String describe(Collection<Axis> axes) {
        if (axes.isEmpty()) return Text.get("sableclevistest.creation_motion.all_locked");
        if (axes.size() == 6) return Text.get("sableclevistest.probe_axes.all_movable");
        var labels = new StringJoiner(Text.get("sableclevistest.general.list_separator"));
        for (var axis : Axis.values()) if (axes.contains(axis)) labels.add(label(axis));
        return labels.toString();
    }

    private static String drive(Axis axis, Joint joint) {
        double target = axis.name().startsWith("T") ? 1 : 0.5;
        var range = joint.limits().get(axis);
        if (range != null) target = Math.clamp(target, range.min(), range.max());
        String number = target == 1 ? "1" : Double.toString(target);
        return "drive " + axis.name().toLowerCase(Locale.ROOT) + " " + number + " 1000 50";
    }

    static List<String> options(Joint joint) {
        var options = new ArrayList<String>();
        if (joint.rope() != null) return List.of("flex", "reel 6 1", "stopreel");
        if (joint.kind() == Joint.Kind.SPRING) return List.of("flex", "load");
        if (joint.kind() == Joint.Kind.DISTANCE) return List.of("distance 2 4", "distance 3 3");
        if (joint.path() != null) options.addAll(List.of("detach 0", "detach 2.5"));
        if (ParameterEdit.canTravel(joint)) {
            options.addAll(
                    List.of("speed 1", "speed -1", "speed 0", "autolock on", "autolock off"));
            options.add(joint.held() ? "resume" : "hold");
        }
        for (var axis : Axis.values()) {
            String name = axis.name().toLowerCase(Locale.ROOT);
            if (joint.canDrive(axis)) options.add(drive(axis, joint));
            if (joint.drives().containsKey(axis) || (axis == Axis.TX && joint.held()))
                options.add("release " + name);
            if (joint.layers() != null && axis.ordinal() >= 3) continue;
            if (joint.path() != null && (axis != Axis.RX || joint.freedoms().rotates())) continue;
            if (!joint.canDrive(axis)) {
                options.add("unlock " + name);
            } else {
                options.add("lock " + name);
                options.add("limit " + name + " -2 2");
                if (joint.limits().containsKey(axis)) options.add("unlimit " + name);
            }
        }
        if (joint.canDrive(Axis.RX)) options.addAll(List.of("spin 90", "spin -90", "spin 0"));
        return options;
    }

    static String hint(Joint joint) {
        if (joint.layers() != null)
            return Text.get(
                    "sableclevistest.probe_axes.motion_config_independent_rotation_angle_and");
        if (joint.kind() == Joint.Kind.DISTANCE)
            return Text.get("sableclevistest.probe_axes.clevis_distance_min_max_in_blocks");
        if (joint.rope() != null || joint.kind() == Joint.Kind.SPRING)
            return Text.get(
                    "sableclevistest.probe_axes.adjust_the_attachment_in_single_management");
        if (joint.freedoms().active())
            return Text.get("sableclevistest.probe_axes.in_motion_config_adjust_path_movement");
        if (joint.held())
            return Text.get(
                    "sableclevistest.probe_axes.travel_locked_resume_restores_original_control");
        var axes = new ArrayList<Axis>();
        for (var axis : Axis.values()) if (joint.canDrive(axis)) axes.add(axis);
        if (axes.isEmpty())
            return Text.get("sableclevistest.probe_axes.currently_fixed_add_movement_or_set");
        return Text.get("sableclevistest.probe_axes.controllable_actions")
                + describe(axes)
                + (axes.size() == 1
                        ? Text.get("sableclevistest.probe_axes.example_clevis")
                                + drive(axes.getFirst(), joint)
                        : "");
    }

    static void validate(Joint joint, int slot, String action, Axis axis) {
        String prefix = "#" + slot + " · " + label(axis);
        if (joint.path() != null
                && axis != Axis.RX
                && !action.equals("drive")
                && !action.equals("release"))
            throw Text.invalid(
                    "sableclevistest.probe_axes.path_manages_direction_and_travel_itself");
        if (joint.held() && (action.equals("lock") || action.equals("unlock")))
            throw Text.invalid("sableclevistest.probe_axes.please_resume_or_release_tx_first");
        if (action.equals("drive") || action.equals("release")) {
            if (!joint.canDrive(axis)) {
                String reason =
                        joint.locked().contains(axis)
                                ? Text.get("sableclevistest.probe_axes.locked")
                                : Text.get("sableclevistest.probe_axes.does_not_support_drive");
                throw new Text.Feedback(
                        prefix
                                + reason
                                + Text.get("sableclevistest.general.sentence_end")
                                + hint(joint));
            }
            if (action.equals("release")
                    && !joint.drives().containsKey(axis)
                    && !(axis == Axis.TX && joint.held()))
                throw new Text.Feedback(
                        prefix + Text.get("sableclevistest.probe_axes.has_no_drive"));
        } else if (action.equals("limit") || action.equals("unlimit")) {
            if (!ParameterEdit.editable(joint, axis) || !joint.canDrive(axis))
                throw new Text.Feedback(
                        prefix + Text.get("sableclevistest.probe_axes.is_locked_cannot_set_limit"));
        }
    }
}
