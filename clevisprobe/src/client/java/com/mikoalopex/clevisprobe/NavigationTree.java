package com.mikoalopex.clevisprobe;

import java.util.Arrays;

/** Builds the sidebar tree that switches tool groups and pages. */
final class NavigationTree {
    private static final int WIDTH = 136;
    private final ProbePanel panel;
    private int height;

    NavigationTree(ProbePanel panel) {
        this.panel = panel;
    }

    int height() {
        return height;
    }

    void build(int left, int top, ToolPage page, ToolPage.Group expanded) {
        panel.button(
                6 - left,
                5 - top,
                144,
                Text.get("sableclevistest.probe_panel.back_to_game_tab"),
                true,
                panel::onClose);
        int y = 32;
        for (var group : ToolPage.Group.values()) {
            boolean open = expanded == group;
            panel.branch(
                    10 - left, y - top, WIDTH, group.label(), open, () -> panel.toggleGroup(group));
            y += TreeRow.PITCH;
            if (!open || group == ToolPage.Group.BATCH) continue;
            var children =
                    Arrays.stream(ToolPage.values())
                            .filter(target -> target.group == group && panel.pageAvailable(target))
                            .toList();
            var guides = TreeGuides.layout(children, child -> 1);
            for (int i = 0; i < children.size(); i++) {
                var target = children.get(i);
                panel.tree(
                        10 - left,
                        y - top,
                        WIDTH,
                        guides[i],
                        target.title(),
                        target == page,
                        false,
                        null,
                        () -> panel.openPage(target));
                y += TreeRow.PITCH;
            }
        }
        height = y - 24;
    }
}
