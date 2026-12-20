package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.FacePick;

import net.minecraft.client.gui.GuiGraphics;

import java.util.Locale;

/** Edits how the wand snaps a hit to a block, face or grid. */
final class PickingMenu implements ProbePanel.Sheet {
    private final ProbePanel panel;
    private FacePick.Mode mode;
    private String count;

    PickingMenu(ProbePanel panel, FacePick current) {
        this.panel = panel;
        mode = current.mode();
        count = Integer.toString(current.count());
    }

    public void build() {
        var modes = FacePick.Mode.values();
        for (int i = 0; i < modes.length; i++) {
            var choice = modes[i];
            String label =
                    choice == FacePick.Mode.GRID
                            ? Text.get("sableclevistest.picking_menu.grid_attract")
                            : PlacementOptions.label(new FacePick(choice, 3));
            panel.button(
                    8 + 73 * i,
                    75,
                    69,
                    (choice == mode ? "§a" : "") + label,
                    true,
                    () -> {
                        mode = choice;
                        panel.refreshEditor();
                    });
        }
        boolean grid = mode == FacePick.Mode.GRID;
        panel.input(
                8,
                113,
                86,
                Text.get("sableclevistest.picking_menu.points_per_side"),
                count,
                grid,
                value -> count = value);
        int i = 0;
        for (int n : new int[] {3, 5, 9, 17}) {
            panel.button(
                    98 + 50 * i++,
                    113,
                    48,
                    "1/" + (n - 1),
                    grid,
                    () -> {
                        count = Integer.toString(n);
                        panel.refreshEditor();
                    });
        }
        panel.button(
                8,
                180,
                91,
                Text.get("sableclevistest.connection_menu.collapse"),
                true,
                panel::done);
        panel.button(
                103,
                180,
                193,
                Text.get("sableclevistest.picking_menu.apply_to_future_picks"),
                true,
                () -> {
                    try {
                        String arg = mode.name().toLowerCase(Locale.ROOT);
                        if (grid) arg += " " + new FacePick(mode, Integer.parseInt(count)).count();
                        panel.send("snap " + arg);
                        panel.done();
                    } catch (IllegalArgumentException e) {
                        panel.feedback(
                                Text.get(
                                        "sableclevistest.picking_menu.points_per_side_must_be_an"));
                    }
                });
    }

    public void draw(GuiGraphics g) {
        panel.caption(
                g,
                Text.get("sableclevistest.picking_menu.spatial_picking_current_dimension_session"),
                9,
                60,
                0xFFFFDF91);
        panel.caption(
                g,
                Text.get("sableclevistest.picking_menu.points_per_side_incl_ends_quick"),
                9,
                99,
                0xFFEAEAEA);
        String hint = Text.get("sableclevistest.picking_menu.pick_at_actual_hit_position");
        if (mode == FacePick.Mode.GRID) {
            try {
                int n = new FacePick(mode, Integer.parseInt(count)).count();
                hint =
                        Text.get("sableclevistest.picking_menu.spacing_1")
                                + (n - 1)
                                + Text.get("sableclevistest.picking_menu.blocks_per_face")
                                + (long) n * n
                                + Text.get("sableclevistest.picking_menu.points");
            } catch (IllegalArgumentException invalid) {
                hint = Text.get("sableclevistest.picking_menu.enter_an_integer_of_at_least");
            }
        } else if (mode == FacePick.Mode.CENTER)
            hint = Text.get("sableclevistest.picking_menu.use_block_center_keep_the_clicked");
        else if (mode == FacePick.Mode.FACE)
            hint = Text.get("sableclevistest.picking_menu.attract_to_the_center_of_the");
        panel.caption(g, hint, 9, 140, 0xFFDDDDDD);
        panel.caption(
                g,
                Text.get("sableclevistest.picking_menu.white_dots_stay_on_the_face"),
                9,
                157,
                0xFFDDDDDD);
    }
}
