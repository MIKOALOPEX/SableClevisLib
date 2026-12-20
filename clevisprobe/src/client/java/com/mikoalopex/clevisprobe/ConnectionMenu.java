package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Attraction;

import net.minecraft.client.gui.GuiGraphics;

import java.util.List;
import java.util.Locale;

/** Configure the creation gesture before returning to world picking. */
final class ConnectionMenu implements ProbePanel.Sheet {
    private final ProbePanel panel;
    static final List<Bench.Mode> CONNECTIONS =
            List.of(Bench.Mode.CUSTOM, Bench.Mode.DISTANCE, Bench.Mode.SPRING);
    private Bench.Mode tab;
    private Bench.Mode connection = Bench.Mode.CUSTOM;
    private boolean secondWinch, keep, smooth, preserve;
    private final CreationMotion connected = new CreationMotion(), welded = new CreationMotion();
    private String pullTwist = "0";
    private boolean centerWeld = true;

    private CreationMotion motion() {
        return tab.welding() ? welded : connected;
    }

    public int extraHeight() {
        if (tab.welding() && alignmentPage) return 24;
        if (tab == Bench.Mode.ROPE || (tab == Bench.Mode.CUSTOM && connection.twoPoints()))
            return 0;
        if (tab == Bench.Mode.ATTRACT) return pullMode == Attraction.Mode.EXACT ? 33 : 0;
        return motion().extraHeight();
    }

    private boolean alignmentPage;
    private Attraction.Mode pullMode = Attraction.Mode.POINT;
    private final String[] pull = {"20", "16", "40", "1000", "60", "5000", "200", "0.0625"};
    private static final String[] LABELS = {
        "sableclevistest.connection_menu.approach_time_ticks",
        "sableclevistest.connection_menu.max_distance_blocks",
        "sableclevistest.connection_menu.hold_after_arrival_ticks",
        "sableclevistest.connection_menu.pull_factor",
        "sableclevistest.connection_menu.damping",
        "sableclevistest.connection_menu.force_limit_0_unlimited",
        "sableclevistest.connection_menu.total_timeout_ticks",
        "sableclevistest.connection_menu.arrival_tolerance_blocks"
    };
    private String twist = "0", ticks = "20", waitTicks = "0", slack = "1";

    ConnectionMenu(ProbePanel panel, Bench.Mode mode) {
        this.panel = panel;
        this.tab = mode;
    }

    private void tabButton(int x, Bench.Mode choice) {
        panel.button(
                x,
                55,
                94,
                (tab == choice ? "§a" : "") + choice.label(),
                true,
                () -> {
                    tab = choice;
                    panel.refreshEditor();
                });
    }

    private static String styleName(Bench.Mode style) {
        return style == Bench.Mode.CUSTOM
                ? Text.get("sableclevistest.connection_menu.shared_pivot")
                : style.label();
    }

    private void motionPage() {
        tabButton(8, Bench.Mode.CUSTOM);
        tabButton(105, Bench.Mode.ASSEMBLE);
        tabButton(202, Bench.Mode.ATTRACT);
        if (tab == Bench.Mode.CUSTOM) {
            panel.button(
                    8,
                    77,
                    288,
                    Text.get("sableclevistest.connection_menu.connect_mode")
                            + styleName(connection)
                            + "  ▼",
                    true,
                    () -> {
                        var choices =
                                CONNECTIONS.stream()
                                        .map(ConnectionMenu::styleName)
                                        .toArray(String[]::new);
                        panel.dropdown(
                                Text.get("sableclevistest.connection_menu.connect_mode_2"),
                                choices,
                                index -> {
                                    connection = CONNECTIONS.get(index);
                                    panel.refreshEditor();
                                });
                    });
            if (connection.twoPoints()) return;
        }
        if (tab == Bench.Mode.ATTRACT) {
            panel.button(
                    8,
                    90,
                    94,
                    "§a" + PlacementOptions.pullLabel(pullMode) + " ▼",
                    true,
                    () ->
                            panel.dropdown(
                                    Text.get("sableclevistest.connection_menu.attract_mode"),
                                    new String[] {
                                        Text.get("sableclevistest.connection_menu.point_to_point"),
                                        Text.get("sableclevistest.connection_menu.face_to_face"),
                                        Text.get(
                                                "sableclevistest.connection_menu.face_to_face_exact_fit")
                                    },
                                    n -> {
                                        pullMode = Attraction.Mode.values()[n];
                                        panel.refreshEditor();
                                    }));
            if (pullMode == Attraction.Mode.EXACT)
                panel.input(
                        9,
                        191,
                        90,
                        Text.get("sableclevistest.connection_menu.fit_angle"),
                        pullTwist,
                        true,
                        v -> pullTwist = v);
            for (int i = 0; i < pull.length; i++) {
                int n = i;
                panel.input(
                        9 + (i + 1) % 3 * 97,
                        91 + (i + 1) / 3 * 34,
                        92,
                        Text.get(LABELS[i]),
                        pull[i],
                        true,
                        v -> pull[n] = v);
            }
            return;
        }
        if (tab.welding()) {
            panel.branch(
                    -2,
                    77,
                    298,
                    Text.get("sableclevistest.connection_menu.align")
                            + (keep
                                    ? Text.get("sableclevistest.connection_menu.keep_orientation")
                                    : centerWeld
                                            ? Text.get(
                                                    "sableclevistest.connection_menu.align_edges")
                                            : Text.get(
                                                    "sableclevistest.connection_menu.align_anchors")),
                    alignmentPage,
                    () -> {
                        alignmentPage = !alignmentPage;
                        panel.refreshEditor();
                    });
            if (alignmentPage) {
                weldPage();
                return;
            }
        }
        motion().build(panel);
    }

    private void weldPage() {
        panel.button(
                8,
                100,
                94,
                keep
                        ? Text.get("sableclevistest.connection_menu.keep_orientation")
                        : Text.get("sableclevistest.connection_menu.match_faces"),
                true,
                () -> {
                    keep = !keep;
                    panel.refreshEditor();
                });
        panel.button(
                105,
                100,
                94,
                smooth
                        ? Text.get("sableclevistest.connection_menu.smooth_align")
                        : Text.get("sableclevistest.connection_menu.instant_align"),
                true,
                () -> {
                    smooth = !smooth;
                    panel.refreshEditor();
                });
        panel.button(
                202,
                100,
                94,
                preserve
                        ? Text.get("sableclevistest.connection_menu.keep_velocity")
                        : Text.get("sableclevistest.connection_menu.clear_velocity"),
                true,
                () -> {
                    preserve = !preserve;
                    panel.refreshEditor();
                });
        if (!keep)
            panel.button(
                    8,
                    157,
                    288,
                    centerWeld
                            ? Text.get(
                                    "sableclevistest.connection_menu.align_edges_use_face_center")
                            : Text.get(
                                    "sableclevistest.connection_menu.align_anchors_use_anchor_settings"),
                    true,
                    () -> {
                        centerWeld = !centerWeld;
                        panel.refreshEditor();
                    });
        panel.input(
                8,
                135,
                94,
                Text.get("sableclevistest.connection_menu.fit_angle"),
                keep ? "0" : twist,
                !keep,
                v -> twist = v);
        panel.input(
                105,
                135,
                94,
                Text.get("sableclevistest.connection_menu.move_duration"),
                smooth ? ticks : "0",
                smooth,
                v -> ticks = v);
        panel.input(
                202,
                135,
                94,
                Text.get("sableclevistest.connection_menu.max_wait_ticks"),
                waitTicks,
                true,
                v -> waitTicks = v);
    }

    public void build() {
        if (tab != Bench.Mode.ROPE) motionPage();
        else if (tab == Bench.Mode.ROPE) {
            panel.button(
                    8,
                    118,
                    288,
                    Text.get("sableclevistest.connection_menu.winch_side")
                            + (secondWinch
                                    ? Text.get("sableclevistest.connection_menu.second_point_b")
                                    : Text.get("sableclevistest.connection_menu.first_point_a")),
                    true,
                    () -> {
                        secondWinch = !secondWinch;
                        panel.refreshEditor();
                    });
            panel.input(
                    8,
                    95,
                    110,
                    Text.get("sableclevistest.connection_menu.initial_slack"),
                    slack,
                    true,
                    v -> slack = v);
            panel.button(
                    122,
                    95,
                    83,
                    Text.get("sableclevistest.connection_menu.taut"),
                    true,
                    () -> {
                        slack = "0";
                        panel.refreshEditor();
                    });
            panel.button(
                    209,
                    95,
                    87,
                    Text.get("sableclevistest.connection_menu.2_blocks_slack"),
                    true,
                    () -> {
                        slack = "2";
                        panel.refreshEditor();
                    });
        }
        panel.button(
                8,
                180 + extraHeight(),
                92,
                Text.get("sableclevistest.connection_menu.collapse"),
                true,
                panel::done);
        panel.button(
                104,
                180 + extraHeight(),
                192,
                Text.get("sableclevistest.connection_menu.start_picking"),
                true,
                this::start);
    }

    String command() {
        if (tab == Bench.Mode.ATTRACT) {
            String style = pullMode.name().toLowerCase(Locale.ROOT);
            if (pullMode == Attraction.Mode.EXACT) style += " " + pullTwist;
            String request = "new attract " + style + " " + String.join(" ", pull);
            if (request.length() > 240)
                throw Text.invalid("sableclevistest.connection_menu.please_enter_a_shorter_number");
            PlacementRequest.parse(request.split(" ", -1));
            return request;
        }
        var selected = tab == Bench.Mode.CUSTOM ? connection : tab;
        String command = "new " + selected.name().toLowerCase(Locale.ROOT);
        if (selected.custom()) command += " " + motion().command();
        if (tab.welding()) {
            int duration = smooth ? Integer.parseInt(ticks) : 0;
            if (smooth && duration <= 0)
                throw Text.invalid(
                        "sableclevistest.connection_menu.move_duration_must_be_an_integer");
            int timeout = waitTicks.isBlank() ? 0 : Integer.parseInt(waitTicks);
            command +=
                    (keep
                                    ? " keep 0"
                                    : (centerWeld ? " square " : " face ")
                                            + DecimalField.parse(twist))
                            + " "
                            + duration
                            + (preserve ? " preserve" : " reset")
                            + " "
                            + timeout;
        } else if (tab == Bench.Mode.ROPE)
            command += " " + DecimalField.parse(slack) + (secondWinch ? " b" : " a");

        if (command.length() > (FrameChange.usesTextPacket(command) ? LayerMessage.LIMIT : 240))
            throw Text.invalid("sableclevistest.connection_menu.please_enter_a_shorter_number");
        PlacementRequest.parse(command.split(" "));
        return command;
    }

    private void start() {
        try {
            panel.place(command());
        } catch (NumberFormatException e) {
            panel.feedback(
                    Text.get("sableclevistest.connection_menu.time_must_be_an_integer_other"));
        } catch (IllegalArgumentException e) {
            panel.feedback(Text.error(e));
        }
    }

    private String steps() {
        if (tab.welding())
            return Text.get("sableclevistest.connection_menu.click_the_target_position_first_then");
        return Text.get("sableclevistest.connection_menu.click_the_point_to_connect_first");
    }

    public String hint() {
        if (tab == Bench.Mode.CUSTOM && connection.twoPoints())
            return Text.get("sableclevistest.connection_menu.right_click_two_anchors_in_order");
        if (tab.custom()) return steps();
        if (tab != Bench.Mode.ATTRACT) return ProbePanel.Sheet.super.hint();
        if (pullMode == Attraction.Mode.EXACT)
            return Text.get("sableclevistest.connection_menu.auto_selects_the_face_center_the");
        return pullMode == Attraction.Mode.FACE
                ? Text.get("sableclevistest.connection_menu.the_two_points_pull_together_and")
                : Text.get("sableclevistest.connection_menu.only_pulls_the_two_points_together");
    }

    public void draw(GuiGraphics g) {
        if (tab != Bench.Mode.ROPE && !(tab.welding() && alignmentPage)) {
            if (tab == Bench.Mode.ATTRACT) {
                if (pullMode == Attraction.Mode.EXACT) {
                    panel.caption(
                            g,
                            Text.get("sableclevistest.connection_menu.fit_angle_degrees"),
                            9,
                            179,
                            0xFFFFFFFF);
                    panel.caption(
                            g,
                            Text.get(
                                    "sableclevistest.connection_menu.align_the_edges_first_then_rotate"),
                            106,
                            194,
                            0xFFDDDDDD);
                }
                panel.caption(
                        g,
                        Text.get("sableclevistest.connection_menu.attract_mode_toggle"),
                        9,
                        79,
                        0xFFFFDF91);
                for (int i = 0; i < LABELS.length; i++)
                    panel.caption(
                            g,
                            Text.get(LABELS[i]),
                            9 + (i + 1) % 3 * 97,
                            79 + (i + 1) / 3 * 34,
                            0xFFDDDDDD);
                return;
            }
            if (tab == Bench.Mode.CUSTOM && connection.twoPoints()) {
                boolean distance = connection == Bench.Mode.DISTANCE;
                panel.caption(
                        g,
                        distance
                                ? Text.get(
                                        "sableclevistest.connection_menu.keeps_the_distance_between_the_two")
                                : Text.get(
                                        "sableclevistest.connection_menu.the_anchors_can_stretch_compress_and"),
                        9,
                        107,
                        0xFFFFFFFF);
                panel.caption(
                        g,
                        distance
                                ? Text.get(
                                        "sableclevistest.connection_menu.keeps_the_distance_at_selection_by")
                                : Text.get(
                                        "sableclevistest.connection_menu.the_distance_at_selection_is_the"),
                        9,
                        126,
                        0xFFDDDDDD);
                panel.caption(
                        g,
                        distance
                                ? Text.get(
                                        "sableclevistest.connection_menu.adjust_in_manage_single_distance_range")
                                : Text.get(
                                        "sableclevistest.connection_menu.adjust_in_manage_single_spring_parameters"),
                        9,
                        149,
                        0xFFDDDDDD);
                return;
            }
            motion().draw(panel, g);
            return;
        }
        if (tab.welding()) {
            panel.caption(
                    g,
                    Text.get("sableclevistest.connection_menu.fit_angle_degrees"),
                    9,
                    123,
                    0xFFEAEAEA);
            panel.caption(
                    g,
                    Text.get("sableclevistest.connection_menu.move_duration_ticks"),
                    106,
                    123,
                    0xFFEAEAEA);
            panel.caption(
                    g,
                    Text.get("sableclevistest.connection_menu.max_wait_ticks"),
                    203,
                    123,
                    0xFFEAEAEA);
            panel.caption(
                    g,
                    keep
                            ? Text.get(
                                    "sableclevistest.connection_menu.keeps_the_original_orientation_and_only")
                            : Text.get(
                                    "sableclevistest.connection_menu.keeps_the_four_edges_aligned_when"),
                    9,
                    179,
                    0xFFDDDDDD);
            panel.caption(
                    g,
                    Text.get("sableclevistest.connection_menu.20_ticks_1_second_a_wait"),
                    9,
                    191,
                    0xFFDDDDDD);
        } else if (tab == Bench.Mode.ROPE) {
            panel.caption(g, Text.get("sableclevistest.connection_menu.rope"), 9, 60, 0xFFFFDF91);
            panel.caption(
                    g,
                    Text.get("sableclevistest.connection_menu.extra_rope_length_blocks"),
                    9,
                    78,
                    0xFFEAEAEA);
            panel.caption(
                    g,
                    Text.get("sableclevistest.connection_menu.select_a_and_b_in_order"),
                    9,
                    140,
                    0xFFFFFFFF);
            panel.caption(
                    g,
                    Text.get("sableclevistest.connection_menu.select_reel_rope_in_manage_single"),
                    9,
                    157,
                    0xFFDDDDDD);
        }
    }
}
