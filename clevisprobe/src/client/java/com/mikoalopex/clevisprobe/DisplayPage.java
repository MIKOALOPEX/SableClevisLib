package com.mikoalopex.clevisprobe;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Builds the display and sampling page and remembers its open section. */
final class DisplayPage {
    private final ProbePanel panel;
    private int group;

    DisplayPage(ProbePanel panel) {
        this.panel = panel;
    }

    boolean sampling() {
        return group == 3;
    }

    void build() {
        int y = 55;
        String[] titles = {
            Text.get("sableclevistest.probe_panel.common_display"),
            Text.get("sableclevistest.probe_panel.point_picking_and_constraints"),
            Text.get("sableclevistest.probe_panel.path_and_motion"),
            Text.get("sableclevistest.probe_panel.performance_sampling")
        };
        for (int i = 0; i < titles.length; i++) {
            int id = i;
            panel.branch(
                    8,
                    y,
                    288,
                    titles[i],
                    group == i,
                    () -> {
                        group = group == id ? -1 : id;
                        panel.refreshEditor();
                    });
            y += 22;
            if (group != i) continue;
            switch (i) {
                case 0 -> common(y);
                case 1 -> picking(y);
                case 2 -> motion(y);
                case 3 -> sampling(y);
            }
            y += 45;
        }
    }

    private void common(int y) {
        option(
                18,
                y,
                Text.get("sableclevistest.probe_panel.master_line_switch"),
                DisplayOptions.ENABLED);
        option(158, y, Text.get("sableclevistest.probe_panel.handheld_tips"), DisplayOptions.HUD);
        option(
                18,
                y + 22,
                Text.get("sableclevistest.probe_panel.other_constraints"),
                DisplayOptions.OTHERS);
        option(
                158,
                y + 22,
                Text.get("sableclevistest.probe_panel.occlusion_fade"),
                DisplayOptions.HIDDEN);
    }

    private void picking(int y) {
        option(18, y, Text.get("sableclevistest.probe_panel.pick_preview"), DisplayOptions.PICK);
        option(
                158,
                y,
                Text.get("sableclevistest.probe_panel.control_points"),
                DisplayOptions.POINTS);
        option(
                18,
                y + 22,
                Text.get("sableclevistest.probe_panel.connection_lines"),
                DisplayOptions.LINKS);
        option(
                158,
                y + 22,
                Text.get("sableclevistest.probe_panel.axis_limit"),
                DisplayOptions.AXIS);
    }

    private void motion(int y) {
        option(
                18,
                y,
                Text.get("sableclevistest.probe_panel.planned_trajectory"),
                DisplayOptions.TRACK);
        option(158, y, Text.get("sableclevistest.probe_panel.actual_trail"), DisplayOptions.TRAIL);
        option(
                18,
                y + 22,
                Text.get("sableclevistest.probe_panel.drive_lock_points"),
                DisplayOptions.TARGET);
    }

    private void sampling(int y) {
        panel.button(
                18,
                y,
                136,
                Text.get("sableclevistest.probe_panel.start_sampling"),
                true,
                () -> panel.send("sample"));
        panel.button(
                158,
                y,
                136,
                Text.get("sableclevistest.probe_panel.stop_sampling"),
                true,
                () -> panel.send("stopsample"));
        panel.button(
                18,
                y + 22,
                276,
                Text.get("sableclevistest.probe_panel.view_stats"),
                true,
                () -> panel.chat("stats"));
    }

    private void option(int x, int y, String text, ModConfigSpec.BooleanValue value) {
        panel.button(
                x,
                y,
                136,
                text
                        + (value.get()
                                ? Text.get("sableclevistest.probe_panel.on")
                                : Text.get("sableclevistest.probe_panel.off")),
                true,
                () -> {
                    DisplayOptions.toggle(value);
                    panel.rebuild();
                });
    }
}
