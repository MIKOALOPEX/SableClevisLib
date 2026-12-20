package com.mikoalopex.clevisprobe;

import net.minecraft.client.gui.GuiGraphics;

/** The server sends one page of summaries. A click names the exact temporary number shown. */
final class ConstraintList {
    private int page, pages;

    void scroll(ProbePanel panel, int step) {
        int next = Math.clamp(page + step, 0, pages - 1);
        if (next != page) panel.send("page " + (next + 1));
    }

    void build(ProbePanel panel, ProbeLink.View view) {
        page = view.page();
        pages = Math.max(1, (view.total() + WandDirectory.ROWS - 1) / WandDirectory.ROWS);
        int y = 55;
        for (var row : view.rows()) {
            String label =
                    (row.number() == view.slot() ? "§e◆ " : "")
                            + "#"
                            + row.number()
                            + "   "
                            + row.kind()
                            + " · "
                            + BenchReport.recordState(row.state());
            panel.button(8, y, 288, label, true, () -> panel.selectRow(row.number()));
            y += 24;
        }
        panel.button(8, 180, 24, "‹", page > 0, () -> scroll(panel, -1));
        panel.button(34, 180, 24, "›", page + 1 < pages, () -> scroll(panel, 1));
        panel.button(
                104,
                180,
                64,
                Text.get("sableclevistest.constraint_list.crosshair_body"),
                true,
                () -> panel.send("inspect"));
        panel.button(
                170,
                180,
                60,
                Text.get("sableclevistest.constraint_list.this_dimension"),
                true,
                () -> panel.send("all"));
        panel.button(
                232,
                180,
                64,
                Text.get("sableclevistest.constraint_list.deselect"),
                view.slot() != 0,
                () -> panel.send("deselect"));
    }

    void draw(ProbePanel panel, GuiGraphics g, ProbeLink.View view, String note) {
        if (view.total() == 0)
            panel.caption(
                    g,
                    Text.get("sableclevistest.constraint_list.no_public_constraints"),
                    10,
                    62,
                    0xFFDDDDDD);
        panel.caption(g, (page + 1) + "/" + pages, 62, 185, 0xFFDDDDDD);
        panel.caption(
                g,
                note.isBlank()
                        ? Text.get(
                                "sableclevistest.constraint_list.click_a_row_for_details_numbers")
                        : note,
                10,
                205,
                0xFFDDDDDD);
    }
}
