package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.Attraction;
import com.mikoalopex.sableclevislib.api.FacePick;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.JointActions;
import com.mikoalopex.sableclevislib.api.RopeSpec;
import com.mikoalopex.sableclevislib.api.Weld;

import java.util.Locale;
import java.util.Set;

/** One creation gesture. Picking precision can change independently between clicks. */
record PlacementOptions(
        Attraction pull,
        RopeSpec.End winch,
        double slack,
        Weld weld,
        JointActions actions,
        boolean centerWeld) {
    Set<Axis> axes() {
        return actions.axes();
    }

    Joint joint(Anchor a, Anchor b) {
        return actions.between(a, b).contacts(false);
    }

    static String pullLabel(Attraction.Mode mode) {
        return switch (mode) {
            case POINT -> Text.get("sableclevistest.connection_menu.point_to_point");
            case FACE -> Text.get("sableclevistest.connection_menu.face_to_face");
            case EXACT -> Text.get("sableclevistest.placement_options.exact_fit");
        };
    }

    // Axis[:min:max[:target:stiffness:damping:cap]], optional !frame suffix, then @angles.
    static JointActions parseActions(String text) {
        int separator = text.indexOf('@');
        String axes = separator >= 0 ? text.substring(0, separator) : text;
        int marker = axes.indexOf(FrameChange.MARKER);
        String basic = marker >= 0 ? axes.substring(0, marker) : axes;
        var result = basicActions(basic);
        if (separator >= 0)
            result = result.layered(LayerMessage.parse(text.substring(separator + 1)));
        if (marker >= 0) result = FrameChange.applySuffix(result, axes.substring(marker), false);
        return result;
    }

    private static JointActions basicActions(String text) {
        var result = JointActions.NONE;
        if (text.equalsIgnoreCase("none")) return result;
        for (var field : text.split(",", -1)) {
            var parts = field.split(":", -1);
            Axis axis;
            try {
                axis = Axis.valueOf(parts[0].toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException invalid) {
                throw Text.invalid(
                        "sableclevistest.placement_options.comma_separated_movable_axes_tx_ty");
            }
            if (result.axes().contains(axis))
                throw new Text.Feedback(
                        Text.get("sableclevistest.placement_options.duplicate_axis") + axis);
            if (parts.length == 1) {
                result = result.add(axis);
                continue;
            }
            if (parts.length != 3 && parts.length != 7)
                throw Text.invalid(
                        "sableclevistest.placement_options.angle_range_example_rx_30_60");
            Joint.Range range = null;
            if (parts.length == 3 || !parts[1].isEmpty() || !parts[2].isEmpty()) {
                double min = DecimalField.parse(parts[1]), max = DecimalField.parse(parts[2]);
                if (min > max)
                    throw Text.invalid(
                            "sableclevistest.placement_options.minimum_angle_cannot_exceed_maximum_angle");
                range = new Joint.Range(Math.toRadians(min), Math.toRadians(max));
            }
            var motor =
                    parts.length == 3
                            ? null
                            : new Joint.Drive(
                                    Math.toRadians(DecimalField.parse(parts[3])),
                                    DecimalField.parse(parts[4]),
                                    DecimalField.parse(parts[5]),
                                    DecimalField.parse(parts[6]));
            result = result.rotation(axis, range, motor);
        }
        return result;
    }

    static final PlacementOptions DEFAULT =
            new PlacementOptions(
                    Attraction.DEFAULT, RopeSpec.End.A, 0, Weld.DEFAULT, JointActions.NONE, false);

    static PlacementOptions parse(Bench.Mode mode, String[] words) {
        if (words.length == 2 || mode.spatial() || mode == Bench.Mode.LOOP) return DEFAULT;
        if (mode == Bench.Mode.ATTRACT) {
            var style = Attraction.Mode.POINT;
            int k = 2;
            double twist = 0;
            if (words[k].equalsIgnoreCase("exact")) {
                style = Attraction.Mode.EXACT;
                k++;
                if (words.length > k) twist = Math.toRadians(DecimalField.parse(words[k++]));
            } else if (words[k].equalsIgnoreCase("face") || words[k].equalsIgnoreCase("point"))
                style = Attraction.Mode.valueOf(words[k++].toUpperCase(Locale.ROOT));
            if (words.length != k && words.length != k + 8)
                throw Text.invalid(
                        "sableclevistest.placement_options.attract_mode_point_face_or_exact");
            var pull =
                    words.length == k
                            ? Attraction.DEFAULT.withMode(style)
                            : new Attraction(
                                    Integer.parseInt(words[k]),
                                    DecimalField.parse(words[k + 1]),
                                    Integer.parseInt(words[k + 2]),
                                    DecimalField.parse(words[k + 3]),
                                    DecimalField.parse(words[k + 4]),
                                    DecimalField.parse(words[k + 5]),
                                    Integer.parseInt(words[k + 6]),
                                    DecimalField.parse(words[k + 7]),
                                    false,
                                    style);
            if (style == Attraction.Mode.EXACT) pull = pull.exact(twist);
            return new PlacementOptions(
                    pull, RopeSpec.End.A, 0, Weld.DEFAULT, JointActions.NONE, false);
        }
        if (mode.custom()) {
            if (!mode.welding() && words.length != 3)
                throw Text.invalid(
                        "sableclevistest.placement_options.connect_example_new_custom_tx_rx");
            var weld = words.length == 3 ? Weld.DEFAULT : alignment(words, 3);
            return new PlacementOptions(
                    Attraction.DEFAULT,
                    RopeSpec.End.A,
                    0,
                    weld,
                    parseActions(words[2]),
                    words.length > 3 && words[3].equals("square"));
        }
        if (mode == Bench.Mode.ROPE && (words.length == 3 || words.length == 4)) {
            double slack = DecimalField.parse(words[2]);
            if (!(slack >= 0 && slack < RopeSpec.MAX_SEGMENTS))
                throw Text.invalid(
                        "sableclevistest.placement_options.slack_rope_must_be_between_0");
            return new PlacementOptions(
                    Attraction.DEFAULT,
                    words.length == 4
                            ? RopeSpec.End.valueOf(words[3].toUpperCase(Locale.ROOT))
                            : RopeSpec.End.A,
                    slack,
                    Weld.DEFAULT,
                    JointActions.NONE,
                    false);
        }
        throw Text.invalid("sableclevistest.placement_options.this_connect_mode_does_not_support");
    }

    private static Weld alignment(String[] words, int offset) {
        if (words.length > offset + 5)
            throw Text.invalid("sableclevistest.placement_options.too_many_weld_parameters");
        var orientation =
                switch (words[offset]) {
                    case "face", "square" -> Weld.Orientation.MATCH_FACES;
                    case "keep" -> Weld.Orientation.KEEP_ROTATION;
                    default ->
                            throw Text.invalid(
                                    "sableclevistest.placement_options.for_weld_choose_face_to_align");
                };
        double degrees = words.length > offset + 1 ? DecimalField.parse(words[offset + 1]) : 0;
        int ticks = words.length > offset + 2 ? Integer.parseInt(words[offset + 2]) : 0;
        boolean reset =
                words.length <= offset + 3
                        || switch (words[offset + 3]) {
                            case "reset" -> true;
                            case "preserve" -> false;
                            default ->
                                    throw Text.invalid(
                                            "sableclevistest.placement_options.for_speed_handling_choose_reset_or");
                        };
        int timeout = words.length > offset + 4 ? Integer.parseInt(words[offset + 4]) : 0;
        return new Weld(orientation, Math.toRadians(degrees), ticks, reset, timeout);
    }

    static FacePick snap(String[] words, FacePick previous) {
        var mode = FacePick.Mode.valueOf(words[1].toUpperCase(Locale.ROOT));
        if (words.length != 2 && (mode != FacePick.Mode.GRID || words.length != 3))
            throw Text.invalid("sableclevistest.placement_options.point_mode_free_center_face_or");
        return new FacePick(
                mode, words.length == 3 ? Integer.parseInt(words[2]) : previous.count());
    }

    static String label(FacePick pick) {
        return switch (pick.mode()) {
            case FREE -> Text.get("sableclevistest.placement_options.free_hit");
            case FACE -> Text.get("sableclevistest.placement_options.face_center");
            case CENTER -> Text.get("sableclevistest.placement_options.block_center");
            case GRID -> Text.get("sableclevistest.placement_options.grid_1") + (pick.count() - 1);
        };
    }
}
