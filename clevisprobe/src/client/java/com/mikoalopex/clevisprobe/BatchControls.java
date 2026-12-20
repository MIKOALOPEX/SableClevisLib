package com.mikoalopex.clevisprobe;

import com.mikoalopex.clevisprobe.AreaSession.Target;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/** Range, filter and collision actions live in one sheet as collapsible branches. */
final class BatchControls {
    private static final int LEFT = 8, RIGHT = 154, FULL = 288, HALF = 142;
    private static final int SMALL = 52, SMALL_RIGHT = 244;
    private static final int TOP = 55;
    private static final int HEADER = 22;
    private static final int ROW_STEP = 22;
    private static final int ROW0 = HEADER + 3;
    private static final int BASE_BOTTOM = 199;
    private static final int MAX_EXTRA = 90;
    private static final int FILTER_NOTE = 111, FILTER_CONFIRM = 124;
    private static final int COLLISION_INFO = 92, COLLISION_NOTE = 105, COLLISION_CONFIRM = 118;
    private static final int BUSY_LINE = TOP + 3 * HEADER + 12;
    private static final int WHITE = 0xFFFFFFFF, GRAY = 0xFFCCCCCC, GREEN = 0xFF55FF55;

    /** Only one branch is open at a time; its body is inserted below its own header. */
    private enum Section {
        RANGE(
                "sableclevistest.batch_controls.select_range",
                92), // four rows: pick, load/clear, depth, end picking
        FILTER(
                "sableclevistest.batch_controls.filter_delete",
                128), // four rows, note, preview confirmation row
        COLLISION(
                "sableclevistest.batch_controls.collisions_in_range",
                126); // three rows, description, note, preview confirmation row

        private final String title;

        String title() {
            return Text.get(title);
        }

        final int body;

        Section(String title, int body) {
            this.title = title;
            this.body = body;
        }
    }

    private final ProbePanel panel;
    private Target target = Target.JOINT;
    private Section expanded = Section.RANGE;

    BatchControls(ProbePanel panel) {
        this.panel = panel;
    }

    int extraHeight() {
        int end = TOP + Section.values().length * HEADER + (expanded == null ? 0 : expanded.body);
        return Math.min(MAX_EXTRA, Math.max(0, end - BASE_BOTTOM));
    }

    private static int row(int header, int index) {
        return header + ROW0 + ROW_STEP * index;
    }

    private static boolean isBusy(AreaSession.View a) {
        return a.token() == 0 && !a.preview().isEmpty();
    }

    private void toggle(Section section) {
        expanded = expanded == section ? null : section;
        panel.refreshEditor();
    }

    private void chooseTarget(Target next, AreaSession.View a) {
        // A preview belongs to the target it was built for. Never leave an old one armed.
        if (a.token() != 0 && a.previewTarget() != next) panel.send("area discard");
        target = next;
        panel.refreshEditor();
    }

    private void command(int x, int y, int width, String title, boolean enabled, String action) {
        panel.button(x, y, width, title, enabled, () -> panel.send("area " + action));
    }

    private void pick(int x, int y, String title, String action) {
        panel.button(
                x,
                y,
                HALF,
                title,
                true,
                () -> {
                    if (action.equals("box")) ProbeClient.startingBox();
                    panel.send("area " + action);
                    panel.onClose();
                    var mc = Minecraft.getInstance();
                    if (mc.screen == null
                            && mc.isWindowActive()
                            && !mc.mouseHandler.isMouseGrabbed()) mc.mouseHandler.grabMouse();
                });
    }

    private void confirm(AreaSession.View a, Target expected, int y, boolean admin) {
        if (a.token() == 0 || a.previewTarget() != expected) return;
        long token = a.token();
        panel.button(
                LEFT,
                y,
                138,
                Text.get("sableclevistest.batch_controls.discard_preview"),
                true,
                () -> panel.send("area discard"));
        panel.button(
                150,
                y,
                146,
                Text.get("sableclevistest.batch_controls.confirm"),
                admin,
                () -> panel.send("area confirm " + token));
    }

    void build(AreaSession.View a, boolean admin) {
        boolean busy = isBusy(a);
        int y = TOP;
        for (var section : Section.values()) {
            int header = y;
            // While a collision batch is running only the tree headers stay available.
            panel.branch(
                    LEFT - 10,
                    header,
                    FULL + 10,
                    section.title(),
                    expanded == section,
                    () -> toggle(section));
            y += HEADER;
            if (busy || expanded != section) continue;
            switch (section) {
                case RANGE -> range(a, header);
                case FILTER -> filter(a, admin, header);
                case COLLISION -> collision(a, admin, header);
            }
            y += section.body;
        }
    }

    private void range(AreaSession.View a, int header) {
        pick(
                LEFT,
                row(header, 0),
                Text.get("sableclevistest.batch_controls.box_select_two_corners"),
                "box");
        pick(
                RIGHT,
                row(header, 0),
                Text.get("sableclevistest.batch_controls.pick_bodies_one_by_one"),
                "multi");
        command(
                LEFT,
                row(header, 1),
                HALF,
                Text.get("sableclevistest.batch_controls.loaded_in_this_dimension"),
                true,
                "loaded");
        command(
                RIGHT,
                row(header, 1),
                HALF,
                Text.get("sableclevistest.batch_controls.clear_range"),
                true,
                "clear");
        command(LEFT, row(header, 2), SMALL, "−", a.depth() > 1, "depth " + (a.depth() - 1));
        command(
                SMALL_RIGHT,
                row(header, 2),
                SMALL,
                "+",
                a.depth() < 64,
                "depth " + (a.depth() + 1));
        if (a.mode() != AreaSession.Mode.IDLE)
            panel.button(
                    LEFT,
                    row(header, 3),
                    FULL,
                    Text.get("sableclevistest.batch_controls.finish_picking"),
                    true,
                    () -> panel.send("cancel"));
    }

    private void filter(AreaSession.View a, boolean admin, int header) {
        command(LEFT, row(header, 0), FULL, a.scope() + "  ›", !a.loaded(), "scope");
        command(
                LEFT,
                row(header, 1),
                FULL,
                a.anchors()
                        ? Text.get("sableclevistest.batch_controls.switch_to_body_range")
                        : Text.get("sableclevistest.batch_controls.switch_to_anchor_range"),
                a.b() != null,
                "anchors");
        command(
                LEFT,
                row(header, 2),
                HALF,
                Text.get("sableclevistest.batch_controls.type") + a.kind() + "  ›",
                true,
                "kind");
        command(
                RIGHT,
                row(header, 2),
                HALF,
                Text.get("sableclevistest.batch_controls.state") + a.state() + "  ›",
                true,
                "state");
        panel.button(
                LEFT,
                row(header, 3),
                HALF,
                Text.get("sableclevistest.batch_controls.query_and_open_list"),
                true,
                () -> panel.results("query"));
        command(
                RIGHT,
                row(header, 3),
                HALF,
                Text.get("sableclevistest.batch_controls.delete_matching_records"),
                admin,
                "delete");
        confirm(a, Target.DELETE, header + FILTER_CONFIRM, admin);
    }

    private void collision(AreaSession.View a, boolean admin, int header) {
        panel.button(
                LEFT,
                row(header, 0),
                HALF,
                targetTitle(Target.JOINT),
                true,
                () -> chooseTarget(Target.JOINT, a));
        panel.button(
                RIGHT,
                row(header, 0),
                HALF,
                targetTitle(Target.INDEPENDENT),
                true,
                () -> chooseTarget(Target.INDEPENDENT, a));
        boolean independent = target == Target.INDEPENDENT;
        String source = independent ? "independent" : "joint";
        command(
                LEFT,
                row(header, 1),
                HALF,
                Text.get("sableclevistest.batch_controls.set_no_collision"),
                admin,
                "disable " + source);
        command(
                RIGHT,
                row(header, 1),
                HALF,
                Text.get("sableclevistest.batch_controls.remove_no_collision"),
                admin,
                "restore " + source);
        panel.button(
                LEFT,
                row(header, 2),
                independent ? HALF : FULL,
                Text.get("sableclevistest.batch_controls.list_no_collision_sources"),
                true,
                () -> panel.results("relations"));
        if (independent)
            command(
                    RIGHT,
                    row(header, 2),
                    HALF,
                    Text.get("sableclevistest.batch_controls.undo_last_no_collision"),
                    admin && a.undo(),
                    "undo");
        confirm(a, target, header + COLLISION_CONFIRM, admin);
    }

    private String targetTitle(Target value) {
        String label =
                value == Target.JOINT
                        ? Text.get("sableclevistest.batch_controls.with_constraint")
                        : Text.get("sableclevistest.batch_controls.independent");
        return target == value ? "§a● " + label : label;
    }

    void draw(GuiGraphics g, AreaSession.View a, boolean admin) {
        if (isBusy(a)) {
            panel.caption(g, a.preview(), 12, BUSY_LINE, GREEN);
            return;
        }
        if (expanded == null) return;
        // The open branch's header is not shifted: only its own body follows it.
        int header = TOP + expanded.ordinal() * HEADER;
        switch (expanded) {
            case RANGE -> {
                panel.caption(
                        g,
                        Text.get("sableclevistest.batch_controls.crosshair")
                                + a.depth()
                                + Text.get("sableclevistest.batch_controls.blocks_ahead"),
                        117,
                        row(header, 2) + 4,
                        WHITE);
                if (a.mode() == AreaSession.Mode.IDLE)
                    panel.caption(
                            g,
                            Text.get(
                                    "sableclevistest.batch_controls.hold_wand_ctrl_scroll_distance_ctrl"),
                            10,
                            row(header, 3) + 4,
                            GRAY);
            }
            case FILTER -> {
                if (a.token() != 0 && a.previewTarget() == Target.DELETE)
                    panel.caption(
                            g,
                            a.preview()
                                    + Text.get(
                                            "sableclevistest.batch_controls.confirm_within_30_seconds"),
                            10,
                            header + FILTER_NOTE,
                            GREEN);
                else if (!admin)
                    panel.caption(
                            g,
                            Text.get(
                                    "sableclevistest.batch_controls.deleting_matching_records_requires_permission_level"),
                            10,
                            header + FILTER_NOTE,
                            GRAY);
                else
                    panel.caption(
                            g,
                            Text.get(
                                    "sableclevistest.batch_controls.deletion_covers_regular_constraints_and_independent"),
                            10,
                            header + FILTER_NOTE,
                            GRAY);
            }
            case COLLISION -> {
                panel.caption(
                        g,
                        target == Target.JOINT
                                ? Text.get(
                                        "sableclevistest.batch_controls.only_affects_existing_constraints_in_range")
                                : Text.get(
                                        "sableclevistest.batch_controls.creates_no_collision_for_every_pair"),
                        10,
                        header + COLLISION_INFO,
                        WHITE);
                if (a.token() != 0 && a.previewTarget() == target)
                    panel.caption(
                            g,
                            a.preview()
                                    + Text.get(
                                            "sableclevistest.batch_controls.confirm_within_30_seconds"),
                            10,
                            header + COLLISION_NOTE,
                            GREEN);
                else if (!admin)
                    panel.caption(
                            g,
                            Text.get(
                                    "sableclevistest.batch_controls.batch_changes_require_permission_level_2"),
                            10,
                            header + COLLISION_NOTE,
                            GRAY);
                else
                    panel.caption(
                            g,
                            Text.get(
                                    "sableclevistest.batch_controls.only_removes_no_collision_for_the"),
                            10,
                            header + COLLISION_NOTE,
                            GRAY);
            }
        }
    }
}
