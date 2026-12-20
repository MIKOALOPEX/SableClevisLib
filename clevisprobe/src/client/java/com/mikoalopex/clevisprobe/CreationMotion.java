package com.mikoalopex.clevisprobe;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.RX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RY;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RZ;

import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.RotationLayers;

import net.minecraft.client.gui.GuiGraphics;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Locale;
import java.util.StringJoiner;

/** One draft per creation operation. Editing a different axis never discards typed values. */
final class CreationMotion {
    private static final Axis[] ROTATIONS = {RX, RY, RZ};
    private static final String[] FIELDS = {
        "sableclevistest.creation_motion.min_angle",
        "sableclevistest.creation_motion.max_angle",
        "sableclevistest.creation_motion.target_angle",
        "sableclevistest.creation_motion.strength",
        "sableclevistest.connection_menu.damping",
        "sableclevistest.creation_motion.torque_limit"
    };
    private final EnumSet<Axis> open = EnumSet.noneOf(Axis.class);
    private final EnumMap<Axis, Turn> turns = new EnumMap<>(Axis.class);
    private Axis selected = RX;
    private RotationLayers layers;

    private void setAngles(AngleChange change) {
        var next = change.group();
        if (change.single() != null) {
            var turn = turns.get(change.single());
            var range = change.range();
            if (turn.drive
                    && range != null
                    && range.violation(Math.toRadians(DecimalField.parse(turn.values[2]))) > 1e-9)
                throw Text.invalid(
                        "sableclevistest.creation_motion.move_the_drive_target_into_the");
            selected = change.single();
            open.add(selected);
            turn.limit = range != null;
            if (turn.limit) {
                turn.values[0] = DecimalField.degrees(range.min());
                turn.values[1] = DecimalField.degrees(range.max());
            }
        }
        if (next != null) {
            for (var axis : ROTATIONS)
                if (!next.uses(axis) && turns.get(axis).drive)
                    throw new Text.Feedback(
                            Text.get("sableclevistest.creation_motion.please_disable_the")
                                    + ProbeAxes.label(axis)
                                    + Text.get("sableclevistest.creation_motion.drive_first"));
            for (var axis : ROTATIONS) {
                if (next.uses(axis)) open.add(axis);
                else open.remove(axis);
                turns.get(axis).limit = false;
            }
            selected = next.parent();
        }
        layers = next;
    }

    private static final class Turn {
        boolean limit, drive;
        final String[] values = {"-90", "90", "0", "500", "40", "1000"};

        String suffix() {
            if (!limit && !drive) return "";
            String range = limit ? ":" + values[0] + ":" + values[1] : "::";
            return drive
                    ? range + ":" + String.join(":", values[2], values[3], values[4], values[5])
                    : range;
        }
    }

    CreationMotion() {
        for (var axis : ROTATIONS) turns.put(axis, new Turn());
    }

    String command() {
        if (open.isEmpty()) return "none";
        var result = new StringJoiner(",");
        for (var axis : open) {
            var turn = turns.get(axis);
            result.add(axis.name().toLowerCase(Locale.ROOT) + (turn == null ? "" : turn.suffix()));
        }
        return result + (layers == null ? "" : "@" + LayerMessage.encode(layers));
    }

    private boolean moving;
    private boolean rotating = true;

    private int rotationY() {
        return moving ? 145 : 122;
    }

    private int fieldsY() {
        return rotationY() + 66;
    }

    private int bottom() {
        var turn = turns.get(selected);
        return rotating ? fieldsY() + (turn.drive ? 33 : 0) : rotationY() + 22;
    }

    int extraHeight() {
        return Math.max(0, bottom() - 178);
    }

    private String summary(boolean angular) {
        var names = new StringJoiner(" ");
        for (var a : open) if ((a.ordinal() >= 3) == angular) names.add(a.name().substring(1));
        return names.length() == 0
                ? Text.get("sableclevistest.creation_motion.all_locked")
                : names + Text.get("sableclevistest.creation_motion.movable");
    }

    void build(ProbePanel panel) {
        panel.branch(
                8,
                100,
                288,
                Text.get("sableclevistest.creation_motion.move") + summary(false),
                moving,
                () -> {
                    moving = !moving;
                    panel.refreshEditor();
                });
        int y = rotationY();
        panel.branch(
                8,
                y,
                288,
                Text.get("sableclevistest.creation_motion.rotate") + summary(true),
                rotating,
                () -> {
                    rotating = !rotating;
                    panel.refreshEditor();
                });
        for (var axis : Axis.values()) {
            var turn = turns.get(axis);
            boolean angular = turn != null;
            if (angular ? !rotating : !moving) continue;
            boolean active = open.contains(axis);
            String state =
                    !active
                            ? Text.get("sableclevistest.creation_motion.locked")
                            : !angular
                                    ? Text.get("sableclevistest.creation_motion.move_2")
                                    : turn.drive
                                            ? Text.get("sableclevistest.creation_motion.drive")
                                            : layers != null
                                                    ? Text.get(
                                                            "sableclevistest.creation_motion.segments")
                                                    : turn.limit
                                                            ? Text.get(
                                                                    "sableclevistest.creation_motion.limit")
                                                            : Text.get(
                                                                    "sableclevistest.creation_motion.free");
            String title = axis.name().substring(1) + " · " + state;
            panel.button(
                    18 + 93 * (axis.ordinal() % 3),
                    angular ? y + 22 : 122,
                    91,
                    (active ? "§a" : "") + title,
                    !angular || layers == null || active,
                    () -> {
                        if (angular) selected = axis;
                        if (angular && layers != null) {
                            panel.refreshEditor();
                            return;
                        }
                        if (active) {
                            open.remove(axis);
                            if (angular) {
                                turn.limit = false;
                                turn.drive = false;
                            }
                        } else open.add(axis);
                        panel.refreshEditor();
                    });
        }
        if (!rotating) return;
        var t = turns.get(selected);
        panel.button(
                18,
                y + 44,
                54,
                selected.name().substring(1) + " ▼",
                true,
                () ->
                        panel.dropdown(
                                Text.get("sableclevistest.creation_motion.set_rotation_axis"),
                                new String[] {
                                    Text.get("sableclevistest.creation_motion.around_x"),
                                    Text.get("sableclevistest.creation_motion.around_y"),
                                    Text.get("sableclevistest.creation_motion.around_z")
                                },
                                n -> {
                                    selected = ROTATIONS[n];
                                    panel.refreshEditor();
                                }));
        panel.button(
                74,
                y + 44,
                128,
                AngleEditor.label(layers),
                true,
                () -> {
                    try {
                        panel.angles(
                                PlacementOptions.parseActions(command()),
                                selected,
                                this::setAngles);
                    } catch (IllegalArgumentException e) {
                        panel.feedback(Text.error(e));
                    }
                });
        panel.button(
                204,
                y + 44,
                91,
                t.drive
                        ? Text.get("sableclevistest.creation_motion.drive_on")
                        : Text.get("sableclevistest.creation_motion.drive_off"),
                layers == null || layers.uses(selected),
                () -> {
                    open.add(selected);
                    t.drive = !t.drive;
                    panel.refreshEditor();
                });
        if (t.drive) fields(panel, null, 2, 4, fieldsY());
    }

    void draw(ProbePanel panel, GuiGraphics g) {
        if (!rotating) return;
        var t = turns.get(selected);
        if (t.drive) fields(panel, g, 2, 4, fieldsY());
    }

    private void fields(ProbePanel panel, GuiGraphics g, int start, int count, int y) {
        int stride = 292 / count;
        var values = turns.get(selected).values;
        for (int k = 0; k < count; k++) {
            int at = start + k, x = 9 + k * stride;
            if (g == null)
                panel.input(
                        x,
                        y + 11,
                        stride - 6,
                        Text.get(FIELDS[at]),
                        values[at],
                        true,
                        v -> values[at] = v);
            else panel.caption(g, Text.get(FIELDS[at]), x, y, 0xFFFFFFFF);
        }
    }
}
