package com.mikoalopex.clevisprobe;

import net.minecraft.client.gui.GuiGraphics;

/** Starts two-point spring picking. The inspector owns all edits to the resulting spring. */
record SpringMenu(ProbePanel panel) implements ProbePanel.Sheet {
    @Override
    public void build() {
        panel.pickingButtons(180, () -> panel.place("new spring"));
    }

    @Override
    public String hint() {
        return Text.get("sableclevistest.connection_menu.right_click_two_anchors_in_order");
    }

    @Override
    public void draw(GuiGraphics g) {
        panel.caption(g, Text.get("sableclevistest.spring_menu.behavior"), 9, 68, 0xFFFFFFFF);
        panel.caption(g, Text.get("sableclevistest.spring_menu.rest_length"), 9, 87, 0xFFDDDDDD);
        panel.caption(
                g, Text.get("sableclevistest.spring_menu.edit_after_creation"), 9, 118, 0xFFFFFFFF);
        panel.caption(
                g,
                Text.get("sableclevistest.tool_page.single_management")
                        + " → "
                        + Text.get("sableclevistest.tool_page.constraint_settings"),
                9,
                136,
                0xFFDDDDDD);
        panel.caption(
                g,
                Text.get("sableclevistest.joint_tree.motion_settings")
                        + " → "
                        + Text.get("sableclevistest.joint_tree.spring"),
                21,
                151,
                0xFFDDDDDD);
    }
}
