package com.mikoalopex.clevisprobe;

import static com.mikoalopex.clevisprobe.ParameterEdit.Mode;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.LoadPolicy;

import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;

/** Draft editor shared by load compensation and two-point attachments. */
final class DynamicsEditor {
    private final ProbePanel panel;
    private Joint joint;
    private long revision = -1;
    private Mode mode;
    private String[] labels;
    private final String[] fields = new String[4];
    private double[] original;
    private static final int INK = 0xFFDDDDDD, MUTED = 0xFFDDDDDD, BRASS = 0xFFF4C47C;
    private boolean partial;
    private double mass = Double.NaN;
    private String preview = "";
    private String lengthLabel;
    private double lastPayout = Double.NaN;
    private long nextMeasurement;

    void measure(ProbeLink.LoadView live) {
        if (mode != Mode.LOAD || original == null) return;
        mass = live != null && live.revision() == revision ? live.mass() : Double.NaN;
        preview = Text.get("sableclevistest.dynamics_editor.waiting_for_load_data");
        if (!Double.isFinite(mass)) return;
        preview =
                Text.get("sableclevistest.dynamics_editor.current_mass")
                        + DecimalField.format(mass);
        try {
            var policy =
                    new LoadPolicy(
                            DecimalField.parse(fields[0]) / 100,
                            DecimalField.parse(fields[1]),
                            DecimalField.parse(fields[2]));
            preview +=
                    Text.get("sableclevistest.dynamics_editor.translation_gain_preview")
                            + DecimalField.format(policy.factor(mass, false));
        } catch (IllegalArgumentException ignored) {
            preview += Text.get("sableclevistest.dynamics_editor.check_input");
        }
    }

    private void useCurrentMass() {
        if (!Double.isFinite(mass)) {
            panel.feedback(
                    Text.get("sableclevistest.dynamics_editor.waiting_for_the_current_body_s"));
            return;
        }
        fields[1] = DecimalField.format(mass);
        panel.refreshEditor();
    }

    DynamicsEditor(ProbePanel panel) {
        this.panel = panel;
    }

    private void reset() {
        for (int i = 0; i < original.length; i++) fields[i] = DecimalField.format(original[i]);
    }

    void begin(Joint j, long version, boolean load) {
        Mode next =
                load
                        ? Mode.LOAD
                        : j != null && j.kind() == Joint.Kind.DISTANCE
                                ? Mode.DISTANCE
                                : j != null && j.rope() != null ? Mode.REEL : Mode.SPRING;
        mode = next;
        revision = version;
        joint = j;
        partial = j != null && j.load().enabled() && !j.load().allAxes();
        original = null;
        if (mode == Mode.DISTANCE) {
            labels =
                    new String[] {
                        Text.get("sableclevistest.dynamics_editor.min_distance_blocks"),
                        Text.get("sableclevistest.dynamics_editor.max_distance_blocks")
                    };
            var range = j.distanceRange();
            original = new double[] {range.min(), range.max()};
            nextMeasurement = 0;
        } else if (mode == Mode.LOAD
                && j != null
                && j.rope() == null
                && j.kind() != Joint.Kind.FIXED
                && j.kind() != Joint.Kind.DISTANCE) {
            labels =
                    new String[] {
                        Text.get("sableclevistest.dynamics_editor.strength"),
                        Text.get("sableclevistest.dynamics_editor.reference_mass"),
                        Text.get("sableclevistest.dynamics_editor.reference_inertia")
                    };
            var policy = j.load();
            original =
                    new double[] {
                        policy.strength() * 100, policy.referenceMass(), policy.referenceInertia()
                    };
        } else if (mode == Mode.REEL) {
            labels =
                    new String[] {
                        Text.get("sableclevistest.dynamics_editor.target_rope_length_blocks"),
                        Text.get("sableclevistest.dynamics_editor.reel_speed_blocks_s")
                    };
            original = new double[] {j.rope().target(), j.rope().speed()};
        } else if (mode == Mode.SPRING && j != null && j.kind() == Joint.Kind.SPRING) {
            var d = j.drives().get(Joint.Axis.TX);
            labels =
                    new String[] {
                        Text.get("sableclevistest.dynamics_editor.rest_length_blocks"),
                        Text.get("sableclevistest.dynamics_editor.stiffness"),
                        Text.get("sableclevistest.connection_menu.damping"),
                        Text.get("sableclevistest.dynamics_editor.drive_cap_0_unlimited")
                    };
            original = new double[] {d.target(), d.stiffness(), d.damping(), d.cap()};
        }
        if (original != null) reset();
    }

    void build(boolean stop) {
        boolean load = mode == Mode.LOAD;
        if (original == null) return;
        if (load) {
            measure(ProbeClient.measured);
            for (int i = 0; i < 5; i++) {
                String v = Integer.toString(i * 25);
                panel.button(
                        8 + i * 58,
                        81,
                        55,
                        (v.equals(fields[0]) ? "§e" : "")
                                + (i == 0
                                        ? Text.get("sableclevistest.dynamics_editor.off")
                                        : v + "%"),
                        true,
                        () -> {
                            fields[0] = v;
                            panel.refreshEditor();
                        });
            }
        }
        for (int i = 0; i < labels.length; i++) {
            int index = i;
            int x = load ? 8 + 97 * i : 8 + 146 * (i % 2);
            int y = load ? 119 : 89 + 39 * (i / 2);
            panel.input(
                    x,
                    y,
                    load ? 94 : 142,
                    labels[i],
                    fields[i],
                    !stop || i != 0,
                    t -> {
                        fields[index] = t;
                        if (load) measure(ProbeClient.measured);
                    });
        }
        if (mode == Mode.REEL) {
            panel.button(
                    8,
                    116,
                    68,
                    Text.get("sableclevistest.dynamics_editor.1_block"),
                    !stop,
                    () -> nudge(-1));
            panel.button(
                    81,
                    116,
                    69,
                    Text.get("sableclevistest.dynamics_editor.1_block_2"),
                    !stop,
                    () -> nudge(1));
            panel.button(
                    154,
                    116,
                    142,
                    stop
                            ? Text.get("sableclevistest.dynamics_editor.cancel_stop")
                            : Text.get("sableclevistest.dynamics_editor.stop_reeling_on_apply"),
                    true,
                    () -> panel.capture(DraftMessage.Capture.STOP));
        }
        if (mode == Mode.REEL) {
            String nextEnd = joint.rope().winch().name().equals("A") ? "B" : "A";
            panel.button(
                    8,
                    180,
                    132,
                    Text.get("sableclevistest.dynamics_editor.reel_from")
                            + nextEnd
                            + Text.get("sableclevistest.dynamics_editor.end"),
                    true,
                    () -> panel.change(DraftMessage.Switch.WINCH));
        }
        if (load)
            panel.button(
                    8,
                    180,
                    132,
                    Text.get("sableclevistest.dynamics_editor.use_current_mass_as_reference"),
                    true,
                    this::useCurrentMass);
    }

    private void nudge(int delta) {
        try {
            fields[0] = DecimalField.step(fields[0], delta);
            panel.refreshEditor();
        } catch (IllegalArgumentException ex) {
            panel.feedback(
                    Text.get("sableclevistest.dynamics_editor.enter_a_target_rope_length_first"));
        }
    }

    ParameterEdit read() {
        double[] values = new double[6];
        boolean changed = false;
        for (int i = 0; i < labels.length; i++) {
            values[i] =
                    fields[i].equals(DecimalField.format(original[i]))
                            ? original[i]
                            : DecimalField.parse(fields[i]);
            changed |= values[i] != original[i];
        }
        return changed ? new ParameterEdit(revision, mode, Joint.Axis.TX, false, values) : null;
    }

    void draw(GuiGraphics g) {
        boolean load = mode == Mode.LOAD;
        if (original == null) {
            panel.caption(
                    g,
                    load
                            ? Text.get(
                                    "sableclevistest.dynamics_editor.the_selected_constraint_has_no_drive")
                            : Text.get("sableclevistest.dynamics_editor.start_with_two_anchors"),
                    12,
                    73,
                    BRASS);
            panel.caption(
                    g,
                    load
                            ? Text.get(
                                    "sableclevistest.dynamics_editor.select_a_joint_track_or_spring")
                            : Text.get(
                                    "sableclevistest.dynamics_editor.select_winch_or_fixed_end_a"),
                    12,
                    94,
                    INK);
            return;
        }
        for (int i = 0; i < labels.length; i++)
            panel.caption(
                    g,
                    labels[i],
                    load ? 10 + 97 * i : 10 + 146 * (i % 2),
                    load ? 105 : 76 + 39 * (i / 2),
                    INK);
        if (load) {
            panel.caption(
                    g,
                    partial
                            ? Text.get("sableclevistest.dynamics_editor.partial_load")
                            : original[0] == 0
                                    ? Text.get(
                                            "sableclevistest.dynamics_editor.currently_off_using_original_stiffness_and")
                                    : Text.get(
                                                    "sableclevistest.dynamics_editor.enabled_current_strength")
                                            + DecimalField.format(original[0])
                                            + "%",
                    10,
                    62,
                    BRASS);
            panel.caption(g, preview, 10, 145, INK);
            panel.caption(
                    g,
                    Text.get(
                                    "sableclevistest.dynamics_editor.translation_uses_mass_rotation_uses_axial")
                            + (joint.b().isGround() ? "A" : "B")
                            + Text.get("sableclevistest.dynamics_editor.end_2"),
                    10,
                    160,
                    MUTED);
        } else if (mode == Mode.DISTANCE) {
            long now = Util.getMillis();
            if (now >= nextMeasurement) {
                nextMeasurement = now + 100;
                var a = ProbeClient.pose(joint.a(), 1);
                var b = ProbeClient.pose(joint.b(), 1);
                preview =
                        a == null || b == null
                                ? Text.get(
                                        "sableclevistest.dynamics_editor.waiting_for_anchors_to_load")
                                : Text.get("sableclevistest.dynamics_editor.current_distance")
                                        + DecimalField.format(a.point().distance(b.point()))
                                        + Text.get("sableclevistest.general.blocks");
            }
            panel.caption(g, preview, 10, 59, BRASS);
            panel.caption(
                    g,
                    Text.get("sableclevistest.dynamics_editor.enter_the_same_value_in_both"),
                    10,
                    117,
                    INK);
            panel.caption(
                    g,
                    Text.get("sableclevistest.dynamics_editor.set_the_minimum_to_0_to"),
                    10,
                    133,
                    INK);
            panel.caption(
                    g,
                    Text.get("sableclevistest.dynamics_editor.if_the_current_distance_is_outside"),
                    10,
                    154,
                    BRASS);
        } else if (mode == Mode.REEL) {
            var live = ProbeClient.cable == null ? null : ProbeClient.cable.frame();
            boolean ready = live != null && live.revision() == revision;
            if (ready && live.length() != lastPayout) {
                lastPayout = live.length();
                lengthLabel =
                        DecimalField.format(lastPayout)
                                + Text.get("sableclevistest.dynamics_editor.blocks")
                                + (int) Math.ceil(lastPayout)
                                + Text.get("sableclevistest.dynamics_editor.segments");
            }
            String now = ready ? lengthLabel : Text.get("sableclevistest.dynamics_editor.syncing");
            panel.caption(
                    g,
                    Text.get("sableclevistest.dynamics_editor.winch")
                            + joint.rope().winch()
                            + Text.get("sableclevistest.dynamics_editor.paid_out")
                            + now,
                    10,
                    59,
                    BRASS);
            panel.caption(
                    g,
                    Text.get(
                            "sableclevistest.dynamics_editor.switching_ends_rebuilds_the_rope_segments"),
                    10,
                    148,
                    MUTED);
        } else {
            panel.caption(
                    g,
                    Text.get("sableclevistest.dynamics_editor.radial_spring")
                            + (joint.load().enabled()
                                    ? Text.get("sableclevistest.dynamics_editor.load_adapted")
                                    : Text.get("sableclevistest.dynamics_editor.original_gains")),
                    10,
                    59,
                    BRASS);
            panel.caption(
                    g,
                    Text.get(
                            "sableclevistest.dynamics_editor.stiffness_controls_rebound_damping_controls_how"),
                    10,
                    156,
                    MUTED);
        }
    }

    String hint() {
        if (original == null)
            return mode == Mode.LOAD
                    ? Text.get(
                            "sableclevistest.dynamics_editor.the_selected_constraint_has_no_adjustable")
                    : Text.get(
                            "sableclevistest.dynamics_editor.new_constraints_can_share_bodies_with");
        return switch (mode) {
            case DISTANCE ->
                    Text.get("sableclevistest.dynamics_editor.the_two_anchors_can_rotate_freely");
            case LOAD ->
                    Text.get(
                            "sableclevistest.dynamics_editor.0_off_100_scales_proportionally_drive");
            case REEL -> Text.get("sableclevistest.dynamics_editor.minimum_1_block_max_speed_16");
            default ->
                    Text.get(
                            "sableclevistest.dynamics_editor.telescopes_along_the_line_between_two");
        };
    }
}
