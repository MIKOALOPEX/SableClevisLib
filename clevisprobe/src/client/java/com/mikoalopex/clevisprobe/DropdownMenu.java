package com.mikoalopex.clevisprobe;

import net.minecraft.client.gui.GuiGraphics;

import java.util.function.IntConsumer;

/** Lays out and draws the temporary choice overlay above the active page. */
final class DropdownMenu {
    private final ProbePanel panel;

    private record Drop(String title, String[] labels, IntConsumer choose) {}

    private Drop drop;

    DropdownMenu(ProbePanel panel) {
        this.panel = panel;
    }

    boolean isOpen() {
        return drop != null;
    }

    void open(String title, String[] labels, IntConsumer choose) {
        drop = new Drop(title, labels, choose);
    }

    void close() {
        drop = null;
    }

    void build() {
        var current = drop;
        for (int i = 0; i < current.labels().length; i++) {
            int item = i;
            panel.button(
                    8 + 146 * (i % 2),
                    73 + 20 * (i / 2),
                    142,
                    current.labels()[i],
                    true,
                    () -> {
                        drop = null;
                        current.choose().accept(item);
                    });
        }
        panel.button(
                8,
                180,
                96,
                Text.get("sableclevistest.probe_panel.collapse"),
                true,
                () -> {
                    drop = null;
                    panel.refreshEditor();
                });
    }

    void draw(GuiGraphics g) {
        var current = drop;
        panel.caption(g, current.title(), 10, 58, 0xFFFFE087);
        panel.line(
                g,
                Text.get("sableclevistest.probe_panel.select_an_item_esc_to_collapse"),
                205,
                0xFFDDDDDD);
    }
}
