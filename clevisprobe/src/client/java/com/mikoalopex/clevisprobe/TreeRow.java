package com.mikoalopex.clevisprobe;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/** Shared compact row for navigation, joint settings and angle segments. */
final class TreeRow extends Button {
    static final int PITCH = 20;
    private static final int ORIGIN = 7, INDENT = 12;
    private final TreeGuides guides;
    private final boolean open, selected;
    private final Runnable expand;
    private final String text;

    TreeRow(
            int x,
            int y,
            int width,
            TreeGuides guides,
            String title,
            boolean selected,
            boolean open,
            Runnable expand,
            Runnable click) {
        super(
                x,
                y,
                width,
                PITCH - 1,
                Component.literal(title),
                b -> click.run(),
                DEFAULT_NARRATION);
        this.guides = guides;
        this.selected = selected;
        this.open = open;
        this.expand = expand;
        var font = Minecraft.getInstance().font;
        int available = Math.max(8, width - labelX() - 3);
        boolean trim = font.width(title) > available;
        text = trim ? font.plainSubstrByWidth(title, Math.max(1, available - 8)) + "…" : title;
        if (trim) setTooltip(Tooltip.create(getMessage()));
    }

    private int labelX() {
        return ORIGIN + INDENT * guides.depth() + (expand == null ? 0 : 8);
    }

    @Override
    public void onClick(double x, double y) {
        if (expand != null && x < getX() + labelX()) expand.run();
        else super.onClick(x, y);
    }

    @Override
    protected void renderWidget(GuiGraphics g, int mx, int my, float dt) {
        int x = getX(), y = getY(), mid = y + 9;
        int background =
                selected
                        ? 0xFF646464
                        : isHoveredOrFocused()
                                ? 0xFF505050
                                : expand != null ? 0xFF393939 : 0xFF303030;
        g.fill(x, y, x + getWidth(), y + getHeight(), background);
        for (int level = 0; level < guides.depth(); level++) {
            boolean direct = level == guides.depth() - 1;
            if (!direct && !guides.continues(level)) continue;
            int line = x + ORIGIN + INDENT * level;
            g.fill(line, y, line + 1, guides.continues(level) ? y + PITCH : mid + 1, 0xFF777777);
            if (direct) g.fill(line, mid, line + 7, mid + 1, 0xFF888888);
        }
        int ink = active ? 0xFFFFFFFF : 0xFFA0A0A0;
        if (expand != null) {
            int center = x + ORIGIN + INDENT * guides.depth();
            for (int i = 0; i < 4; i++) {
                if (open) g.fill(center - 3 + i, mid - 1 + i, center + 4 - i, mid + i, ink);
                else g.fill(center - 1 + i, mid - 3 + i, center + i, mid + 4 - i, ink);
            }
        }
        g.drawString(Minecraft.getInstance().font, text, x + labelX(), y + 6, ink, false);
    }
}
