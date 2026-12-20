package com.mikoalopex.clevisprobe;

import net.minecraft.client.gui.GuiGraphics;

/** Placement options shared by new paths and additional followers. */
final class PlacementMenu implements ProbePanel.Sheet {
    private final ProbePanel panel;
    private final String command;
    private final String title;
    private EntryChoice.Kind entry = EntryChoice.Kind.NEAREST;
    private String value = "50", segment = "1";

    PlacementMenu(ProbePanel panel, String command, String title) {
        this.panel = panel;
        this.command = command;
        this.title = title;
    }

    public void build() {
        panel.button(
                8,
                78,
                288,
                Text.get("sableclevistest.placement_menu.attach_position") + entry.label() + "   ▼",
                true,
                () -> {
                    var kinds = EntryChoice.Kind.values();
                    String[] labels = new String[kinds.length];
                    for (int i = 0; i < kinds.length; i++) labels[i] = kinds[i].label();
                    panel.dropdown(
                            Text.get("sableclevistest.placement_menu.choose_attach_position"),
                            labels,
                            i -> {
                                var next = kinds[i];
                                if (entry != next)
                                    value = next == EntryChoice.Kind.DISTANCE ? "0" : "50";
                                entry = next;
                                panel.refreshEditor();
                            });
                });
        if (numeric())
            panel.input(
                    8,
                    115,
                    141,
                    Text.get("sableclevistest.placement_menu.travel"),
                    value,
                    true,
                    v -> value = v);
        if (entry == EntryChoice.Kind.SPAN)
            panel.input(
                    155,
                    115,
                    141,
                    Text.get("sableclevistest.placement_menu.segment"),
                    segment,
                    true,
                    v -> segment = v);
        panel.button(
                8, 180, 92, Text.get("sableclevistest.placement_menu.back"), true, panel::done);
        panel.button(
                104,
                180,
                192,
                Text.get("sableclevistest.placement_menu.start_spatial_picking"),
                true,
                () -> {
                    try {
                        var choice =
                                new EntryChoice(
                                        entry,
                                        entry == EntryChoice.Kind.SPAN
                                                ? Integer.parseInt(segment)
                                                : 1,
                                        numeric() ? DecimalField.parse(value) : 0);
                        panel.place(command + " " + choice.argument());
                    } catch (NumberFormatException e) {
                        panel.feedback(
                                Text.get(
                                        "sableclevistest.placement_menu.enter_a_valid_integer_segment_number"));
                    } catch (IllegalArgumentException e) {
                        panel.feedback(Text.error(e));
                    }
                });
    }

    private boolean numeric() {
        return entry == EntryChoice.Kind.SPAN
                || entry == EntryChoice.Kind.PERCENT
                || entry == EntryChoice.Kind.DISTANCE;
    }

    public void draw(GuiGraphics g) {
        panel.caption(g, title, 10, 61, 0xFFFFFFFF);
        if (numeric())
            panel.caption(
                    g,
                    entry == EntryChoice.Kind.DISTANCE
                            ? Text.get("sableclevistest.placement_menu.distance_along_path_blocks")
                            : Text.get("sableclevistest.placement_menu.attach_ratio"),
                    10,
                    102,
                    0xFFE0E0E0);
        if (entry == EntryChoice.Kind.SPAN)
            panel.caption(
                    g,
                    Text.get("sableclevistest.placement_menu.valid_segment_number_starts_at_1"),
                    156,
                    102,
                    0xFFE0E0E0);
        panel.caption(
                g,
                command.startsWith("share")
                        ? Text.get(
                                "sableclevistest.placement_menu.right_click_a_locator_on_another")
                        : command.equals("new loop")
                                ? Text.get(
                                        "sableclevistest.placement_menu.select_the_base_and_sliders_closed")
                                : Text.get("sableclevistest.placement_menu.select_a_and_b_on_the"),
                10,
                141,
                0xFFFFFFFF);
        String note =
                switch (command) {
                    case "new wave", "new helix" ->
                            Text.get("sableclevistest.placement_menu.a_full_loop_is_split_into");
                    case "new parabola", "new s_curve" ->
                            Text.get(
                                    "sableclevistest.placement_menu.after_creation_adjust_the_bend_in");
                    default ->
                            Text.get(
                                    "sableclevistest.placement_menu.controls_initial_attach_only_resumes_normal");
                };
        panel.caption(g, note, 10, 157, 0xFFDDDDDD);
    }
}
