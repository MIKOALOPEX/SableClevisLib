package com.mikoalopex.clevisprobe;

import static com.mikoalopex.clevisprobe.ParameterEdit.Mode;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TY;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TZ;

import com.mikoalopex.sableclevislib.api.Joint;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;

/** Local drafts are never submitted by a refresh, a tab switch or a keystroke. */
final class ProbeEditor {
    private final ProbePanel panel;
    private final String[] draft = new String[6];
    private final String[] initial = new String[6];
    private final double[] raw = new double[6];
    private final String[] labels = new String[6];
    private final boolean[] active = new boolean[6];
    private Joint.Axis axis;
    private Joint joint;
    private long revision;
    private Mode mode;
    private boolean limited;
    private String position, speed, distance;

    ProbeEditor(ProbePanel panel) {
        this.panel = panel;
    }

    void begin(Joint j, long version, Joint.Axis selected) {
        joint = j;
        revision = version;
        axis = selected;
        if (axis != null) select(axis);
        else distance = number(j.guide().releaseDistance());
    }

    static String number(double value) {
        return DecimalField.format(value);
    }

    private boolean angular(int i) {
        return axis.ordinal() >= RX.ordinal() && (i == 0 || i >= 4);
    }

    private void put(int index, double value) {
        raw[index] = value;
        draft[index] = initial[index] = number(angular(index) ? Math.toDegrees(value) : value);
    }

    private void select(Joint.Axis selected) {
        axis = selected;
        var drive = joint.drives().get(axis);
        var range = joint.limits().get(axis);
        double velocity =
                axis == TX && joint.guide() != null
                        ? joint.guide().rate()
                        : axis == RX && drive != null ? drive.angularRate() : 0;
        boolean rate = velocity != 0;
        limited = range != null;
        mode = drive == null ? Mode.PASSIVE : rate ? Mode.SPEED : Mode.POSITION;
        double extent = axis.ordinal() >= RX.ordinal() ? Math.PI / 2 : 2;
        double goal = range == null ? 0 : Math.clamp(0.0, range.min(), range.max());
        put(0, rate ? velocity : drive == null ? goal : drive.target());
        position = rate ? number(goal) : draft[0];
        speed = rate ? draft[0] : axis == RX ? "90" : "3";
        put(1, drive == null ? 1000 : drive.stiffness());
        put(2, drive == null ? 50 : drive.damping());
        put(3, drive == null ? 0 : drive.cap());
        put(4, range == null ? -extent : range.min());
        put(5, range == null ? extent : range.max());
    }

    private void choose(Mode next) {
        if (mode == next) return;
        if (mode == Mode.SPEED) speed = draft[0];
        if (mode == Mode.POSITION) position = draft[0];
        mode = next;
        draft[0] = mode == Mode.SPEED ? speed : position;
        panel.refreshEditor();
    }

    private void field(int i, String name, boolean enabled, double step) {
        int x = 8 + i % 3 * 97;
        int y = 113 + i / 3 * 36;
        labels[i] = name;
        active[i] = enabled;
        if (!enabled) return;
        var box = panel.input(x + 18, y, 58, name, draft[i], enabled, text -> draft[i] = text);
        panel.button(x, y - 1, 16, "−", enabled, () -> nudge(box, -step));
        panel.button(x + 78, y - 1, 16, "+", enabled, () -> nudge(box, step));
    }

    private void nudge(EditBox box, double step) {
        try {
            box.setValue(DecimalField.step(box.getValue(), step));
        } catch (IllegalArgumentException e) {
            panel.feedback(Text.get("sableclevistest.probe_editor.enter_a_valid_number_first"));
        }
    }

    void build() {
        if (axis == null) {
            var box =
                    panel.input(
                            24,
                            99,
                            151,
                            Text.get("sableclevistest.probe_editor.release_distance_blocks"),
                            distance,
                            true,
                            text -> distance = text);
            panel.button(
                    181,
                    98,
                    98,
                    Text.get("sableclevistest.probe_editor.never_release"),
                    true,
                    () -> box.setValue("0"));
            return;
        }
        boolean custom = joint.path() == null || axis == RX;
        boolean free = mode != Mode.LOCK;
        boolean drive = mode == Mode.POSITION || mode == Mode.SPEED;
        String unit = angular(0) ? "°" : Text.get("sableclevistest.freedom_editor.blocks");
        boolean speedAxis =
                axis == RX
                        || axis == TX
                                && (ParameterEdit.canTravel(joint)
                                        || custom && !joint.canDrive(TY) && !joint.canDrive(TZ));
        panel.button(
                8,
                78,
                47,
                (mode == Mode.PASSIVE ? "§e" : "")
                        + Text.get("sableclevistest.creation_motion.free"),
                true,
                () -> choose(Mode.PASSIVE));
        panel.button(
                57,
                78,
                47,
                (mode == Mode.POSITION ? "§e" : "")
                        + Text.get("sableclevistest.freedom_editor.position"),
                true,
                () -> choose(Mode.POSITION));
        if (speedAxis)
            panel.button(
                    106,
                    78,
                    47,
                    (mode == Mode.SPEED ? "§e" : "")
                            + Text.get("sableclevistest.freedom_editor.speed"),
                    speedAxis,
                    () -> choose(Mode.SPEED));
        boolean grouped = joint.layers() != null && joint.layers().uses(axis);
        if (custom && !grouped)
            panel.button(
                    155,
                    78,
                    55,
                    (mode == Mode.LOCK ? "§e" : "")
                            + Text.get("sableclevistest.probe_editor.remove_action"),
                    custom && joint.canDrive(axis) && !grouped,
                    () -> choose(Mode.LOCK));

        if (!grouped && (!angular(0) && custom || axis == RX && joint.path() != null))
            panel.button(
                    214,
                    78,
                    82,
                    limited && free
                            ? Text.get("sableclevistest.probe_editor.limit_on")
                            : Text.get("sableclevistest.probe_editor.limit_off"),
                    free,
                    () -> {
                        limited = !limited;
                        panel.refreshEditor();
                    });
        field(
                0,
                mode == Mode.SPEED
                        ? (axis == RX
                                ? Text.get("sableclevistest.probe_editor.angular_speed_s")
                                : Text.get("sableclevistest.probe_editor.speed_blocks_s"))
                        : Text.get("sableclevistest.freedom_editor.target") + unit,
                drive,
                angular(0) ? 15 : mode == Mode.SPEED ? 1 : .25);
        field(1, Text.get("sableclevistest.dynamics_editor.stiffness"), drive, 100);
        field(2, Text.get("sableclevistest.connection_menu.damping"), drive, 5);
        field(3, Text.get("sableclevistest.freedom_editor.max_0_means_no_limit"), drive, 100);
        boolean nativeRange = free && limited && (!angular(0) || joint.path() != null);
        field(
                4,
                Text.get("sableclevistest.probe_editor.lower_limit") + unit,
                nativeRange,
                angular(4) ? 15 : .25);
        field(
                5,
                Text.get("sableclevistest.probe_editor.upper_limit") + unit,
                nativeRange,
                angular(5) ? 15 : .25);
    }

    ParameterEdit read() {
        double[] values = new double[6];
        if (axis == null) {
            values[0] =
                    distance.equals(number(joint.guide().releaseDistance()))
                            ? joint.guide().releaseDistance()
                            : DecimalField.parse(distance);
            return new ParameterEdit(revision, Mode.RELEASE_DISTANCE, TX, false, values);
        }
        if (limited) {
            values[4] = raw[4];
            values[5] = raw[5];
        }
        for (int i = 0; i < values.length; i++) {
            if (!active[i]) continue;
            try {
                double v = DecimalField.parse(draft[i]);
                if (!Double.isFinite(v)) throw new NumberFormatException();
                values[i] =
                        initial[i].equals(draft[i]) ? raw[i] : angular(i) ? Math.toRadians(v) : v;
            } catch (IllegalArgumentException e) {
                throw new Text.Feedback(
                        labels[i] + Text.get("sableclevistest.probe_editor.needs_a_valid_number"));
            }
        }
        return new ParameterEdit(revision, mode, axis, limited, values);
    }

    void draw(GuiGraphics g) {
        if (axis == null) {
            double current = joint.guide().releaseDistance();
            panel.caption(
                    g,
                    Text.get("sableclevistest.probe_editor.off_track_release_current")
                            + (current == 0
                                    ? Text.get("sableclevistest.probe_editor.never_release")
                                    : Text.get("sableclevistest.probe_editor.beyond")
                                            + number(current)
                                            + Text.get("sableclevistest.general.blocks")),
                    24,
                    62,
                    0xFFFFDF85);
            panel.caption(
                    g,
                    Text.get("sableclevistest.probe_editor.release_distance_blocks"),
                    24,
                    85,
                    0xFFDDDDDD);
            panel.caption(
                    g,
                    Text.get("sableclevistest.probe_editor.0_means_never_release_for_leaving"),
                    24,
                    125,
                    0xFFDDDDDD);
            panel.caption(
                    g,
                    Text.get("sableclevistest.probe_editor.released_when_the_limit_is_exceeded"),
                    24,
                    139,
                    0xFFDDDDDD);
            return;
        }
        for (int i = 0; i < 6; i++) {
            if (!active[i]) continue;
            int y = 101 + i / 3 * 36;
            panel.caption(g, labels[i], 10 + i % 3 * 97, y, active[i] ? 0xFFDDDDDD : 0xFFAAAAAA);
        }
        if (!active[0]) {
            boolean locked = mode == Mode.LOCK;
            panel.caption(
                    g,
                    locked
                            ? Text.get("sableclevistest.probe_editor.lock_at_zero")
                            : joint.layers() != null && joint.layers().uses(axis)
                                    ? Text.get("sableclevistest.probe_editor.rotate_by_angle_group")
                                    : limited
                                            ? Text.get(
                                                    "sableclevistest.probe_editor.move_freely_within_limits")
                                            : Text.get(
                                                    "sableclevistest.probe_editor.allow_free_motion"),
                    12,
                    107,
                    0xFFF4C47C);
            panel.caption(
                    g,
                    locked
                            ? Text.get(
                                    "sableclevistest.probe_editor.applying_removes_the_drive_and_limit")
                            : Text.get(
                                    "sableclevistest.probe_editor.choose_position_or_speed_to_enable"),
                    12,
                    122,
                    0xFFDDDDDD);
        } else if (!active[4]) {
            panel.caption(
                    g,
                    Text.get(
                            "sableclevistest.probe_editor.stiffness_controls_response_damping_suppresses_oscillation"),
                    109,
                    146,
                    0xFFDDDDDD);
            panel.caption(
                    g,
                    Text.get(
                            "sableclevistest.probe_editor.see_physics_settings_for_load_adaptation"),
                    109,
                    159,
                    0xFFDDDDDD);
        }
    }

    String hint() {
        if (axis == null)
            return Text.get("sableclevistest.probe_editor.auto_release_the_constraint_when_it");
        if (mode == Mode.LOCK)
            return Text.get("sableclevistest.probe_editor.after_removal_the_axis_returns_to");
        if (mode == Mode.SPEED && axis == RX)
            return Text.get("sableclevistest.probe_editor.angular_speed_is_in_degrees_s");
        if (mode == Mode.SPEED)
            return Text.get("sableclevistest.probe_editor.speed_range_is_16_blocks_s");
        return Text.get("sableclevistest.probe_editor.free_disables_the_drive_but_keeps");
    }
}
