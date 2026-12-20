package com.mikoalopex.clevisprobe;

import com.mikoalopex.clevisprobe.AngleDraft.Row;
import com.mikoalopex.sableclevislib.api.AngleArc;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.JointActions;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.RotationLayers;
import com.mikoalopex.sableclevislib.api.RotationLayers.Overlap;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;

import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.function.Consumer;

/** One dial, one selection. All axes and sections stay in the same editable tree. */
final class AngleEditor implements ProbePanel.Sheet {
    private int visible = 4, extension;
    private final ProbePanel panel;
    private final Consumer<AngleChange> apply;
    private final Joint live;
    private final JointActions actions;
    private final boolean existing, route;
    private AngleDraft draft;
    private String confirmation;
    private static final String[] PAIRS = {"XY", "XZ", "YX", "YZ", "ZX", "ZY"};
    private final AngleRing ring = new AngleRing();
    private final EditBox[] fields = new EditBox[2];
    private final List<Row> tree = new ArrayList<>();
    private TreeGuides[] guides;
    private List<AngleArc> ranges = List.of();
    private AnglePose pose;

    AnglePose pose() {
        return pose;
    }

    private String issue;
    private int offset;
    private double mx, my;
    private List<AngleDraft.Endpoint> dragging;
    private boolean coincident, updating, confirm;
    private double original;
    private int side;
    private String[] startValues;

    AngleEditor(
            ProbePanel panel,
            JointActions actions,
            Axis preferred,
            Joint live,
            boolean route,
            Consumer<AngleChange> apply) {
        this.panel = panel;
        this.live = live;
        this.route = route;
        this.actions = actions;
        this.apply = apply;
        this.existing = actions.layers() != null;
        draft = AngleDraft.open(actions, route ? null : live, preferred);
        refresh();
    }

    private static String axis(Axis a) {
        return a.name().substring(1);
    }

    static String label(RotationLayers l) {
        if (l == null) return Text.get("sableclevistest.angle_editor.rotation_angles_segments");
        return Text.get("sableclevistest.angle_editor.angle_group")
                + axis(l.parent())
                + (l.child() == null ? "" : " → " + axis(l.child()))
                + (l.third() == null ? "" : " → " + axis(l.third()));
    }

    @Override
    public int extraHeight() {
        return 164;
    }

    int resize(int height) {
        int rows =
                4
                        + Math.min(
                                Math.max(0, tree.size() - 4),
                                Math.max(0, height - 224 - extraHeight()) / TreeRow.PITCH);
        if (visible != rows) {
            visible = rows;
            extension = TreeRow.PITCH * (visible - 4);
            refresh();
        }
        return extension;
    }

    @Override
    public String hint() {
        if (confirmation != null) return confirmation;
        if (issue != null) return issue;
        if (confirm)
            return Text.get("sableclevistest.angle_editor.click_again_to_delete_this_segment");
        if (dragging != null)
            return Text.get("sableclevistest.angle_editor.drag_to_adjust_the_angle_release");
        return Text.get("sableclevistest.angle_editor.drag_the_dots_to_adjust_angles");
    }

    private void refresh() {
        int d = draft.root.depthBelow();
        var child = d > 0 ? draft.order[1] : null;
        var third = d == 2 ? draft.order[2] : null;
        if (pose == null
                || pose.parent != draft.order[0]
                || pose.child != child
                || pose.third != third) pose = new AnglePose(draft.order[0], child, third);
        tree.clear();
        draft.root.visible(tree);
        guides = TreeGuides.layout(tree, row -> row.depth);
        offset = Math.clamp(offset, 0, Math.max(0, tree.size() - visible));
        int index = tree.indexOf(draft.selected);
        if (index < offset) offset = index;
        if (index >= offset + visible) offset = index - visible + 1;
        validate();
    }

    private void validate() {
        issue = null;
        var siblings = draft.selected.parent.children;
        try {
            ranges = siblings.stream().map(Row::arc).toList();
            ring.update(ranges, siblings.indexOf(draft.selected));
        } catch (IllegalArgumentException e) {
            ranges = List.of();
            issue = Text.error(e);
            return;
        }
        try {
            draft.change();
        } catch (IllegalArgumentException e) {
            issue = Text.error(e);
        }
    }

    private void changed() {
        confirm = false;
        confirmation = null;
        refresh();
        panel.refreshEditor();
    }

    private void run(Runnable task) {
        try {
            task.run();
            changed();
        } catch (IllegalArgumentException e) {
            panel.feedback(Text.error(e));
        }
    }

    private void select(Row row) {
        draft.selected = row;
        row.expanded = true;
        changed();
    }

    private void save(boolean remove) {
        try {
            var next = remove ? AngleChange.CLEAR : draft.change();
            String warning = null;
            if (remove)
                warning =
                        route
                                ? Text.get(
                                        "sableclevistest.angle_editor.removing_this_will_lock_rotation_within")
                                : Text.get(
                                        "sableclevistest.angle_editor.removing_this_will_set_each_axis");
            else if (existing && next.single() != null)
                warning =
                        route
                                ? Text.get(
                                        "sableclevistest.angle_editor.this_will_switch_to_single_axis")
                                : Text.get(
                                        "sableclevistest.angle_editor.this_will_remove_the_linkage_and");
            else if (next.group() != null
                    && !existing
                    && actions.axes().stream().anyMatch(a -> a.ordinal() >= 3))
                warning =
                        route
                                ? Text.get(
                                        "sableclevistest.angle_editor.this_will_disable_independent_rotation_and")
                                : Text.get(
                                        "sableclevistest.angle_editor.this_will_replace_the_independent_rotation");
            else if (existing
                    && next.group() != null
                    && (actions.layers().parent() != next.group().parent()
                            || actions.layers().child() != next.group().child()
                            || actions.layers().third() != next.group().third()))
                warning = Text.get("sableclevistest.angle_editor.this_will_change_the_group_axis");
            if (warning != null && !warning.equals(confirmation)) {
                confirmation = warning;
                panel.refreshEditor();
                return;
            }
            apply.accept(next);
            panel.closeAngles();
        } catch (IllegalArgumentException | IllegalStateException e) {
            panel.feedback(Text.error(e));
        }
    }

    private String orderLabel() {
        int depth = draft.root.depthBelow();
        var s = new StringJoiner(" → ");
        for (int i = 0; i <= depth; i++) s.add(axis(draft.order[i]));
        return (depth == 0
                        ? Text.get("sableclevistest.angle_editor.single_axis")
                        : Text.get("sableclevistest.angle_editor.whole_group"))
                + s
                + " ▼";
    }

    private void chooseOrder() {
        int depth = draft.root.depthBelow();
        var choices = new ArrayList<String>();
        if (depth == 0)
            for (String a : List.of("X", "Y", "Z")) {
                var key = Axis.valueOf("R" + a);
                choices.add(
                        Text.get("sableclevistest.angle_editor.single_axis")
                                + a
                                + (actions.axes().contains(key)
                                        ? Text.get("sableclevistest.angle_editor.enabled")
                                        : ""));
            }
        for (var pair : PAIRS) {
            String tail =
                    depth < 2
                            ? ""
                            : " → "
                                    + "XYZ"
                                            .replace(pair.substring(0, 1), "")
                                            .replace(pair.substring(1), "");
            choices.add(pair.charAt(0) + " → " + pair.charAt(1) + tail);
        }
        boolean example = depth == 0 && !existing && draft.root.children.size() == 1;
        if (example) choices.add(Text.get("sableclevistest.angle_editor.load_x_z_example"));
        panel.dropdown(
                Text.get("sableclevistest.angle_editor.group_order_each_axis_drives_the"),
                choices.toArray(String[]::new),
                i -> run(() -> selectOrder(i, depth, example, example && i == choices.size() - 1)));
    }

    private void selectOrder(int i, int depth, boolean example, boolean loadExample) {
        if (example && loadExample) {
            var sample =
                    new RotationLayers(
                            Axis.RX,
                            Axis.RZ,
                            List.of(
                                    RotationLayers.Band.degrees(-15, 15, 0, 45),
                                    RotationLayers.Band.degrees(15, -15, 0, 60)),
                            Overlap.REJECT);
            draft = new AngleDraft(JointActions.NONE.layered(sample), null);
            return;
        }
        if (depth == 0 && i < 3) {
            var a = Axis.values()[i + 3];
            if (!existing && draft.root.children.size() == 1 && a != draft.order[0])
                draft = AngleDraft.open(actions, route ? null : live, a);
            else draft.mainAxis(a);
        } else {
            var pair = PAIRS[i - (depth == 0 ? 3 : 0)];
            var first = Axis.valueOf("R" + pair.charAt(0));
            if (example && draft.order[0] != first)
                draft = AngleDraft.open(actions, route ? null : live, first);
            draft.sequence(first, Axis.valueOf("R" + pair.charAt(1)));
        }
    }

    @Override
    public void build() {
        var row = draft.selected;
        panel.button(168, 58, 128, orderLabel(), true, this::chooseOrder);
        for (int i = 0; i < 2; i++) {
            int k = i;
            fields[k] =
                    panel.input(
                            169,
                            94 + 36 * k,
                            126,
                            k == 0
                                    ? Text.get("sableclevistest.angle_editor.start_angle")
                                    : Text.get("sableclevistest.angle_editor.end_angle"),
                            row.values[k],
                            true,
                            v -> {
                                if (!updating) {
                                    row.values[k] = v;
                                    confirm = false;
                                    confirmation = null;
                                    validate();
                                }
                            });
        }
        panel.button(
                168,
                153,
                128,
                Text.get("sableclevistest.angle_editor.invert_arc"),
                true,
                () -> run(() -> row.set(row.arc().reverse())));
        var group = row.parent;
        panel.button(
                168,
                176,
                128,
                Text.get("sableclevistest.angle_editor.overlap")
                        + switch (group.overlap) {
                            case REJECT -> Text.get("sableclevistest.angle_editor.reject");
                            case FIRST -> Text.get("sableclevistest.angle_editor.first_wins");
                            case LAST -> Text.get("sableclevistest.angle_editor.last_wins");
                        }
                        + " ▼",
                group.children.size() > 1,
                () ->
                        panel.dropdown(
                                Text.get("sableclevistest.angle_editor.when_this_group_overlaps"),
                                new String[] {
                                    Text.get("sableclevistest.angle_editor.reject"),
                                    Text.get("sableclevistest.angle_editor.first_wins"),
                                    Text.get("sableclevistest.angle_editor.last_wins")
                                },
                                i -> {
                                    group.overlap = Overlap.values()[i];
                                    changed();
                                }));
        for (int n = offset; n < Math.min(tree.size(), offset + visible); n++) {
            var item = tree.get(n);
            int y = 219 + (n - offset) * TreeRow.PITCH;
            Runnable expand =
                    item.children.isEmpty()
                            ? null
                            : () -> {
                                item.expanded = !item.expanded;
                                for (var p = draft.selected.parent; p != null; p = p.parent)
                                    if (p == item) {
                                        draft.selected = item;
                                        break;
                                    }
                                changed();
                            };
            String title =
                    axis(draft.order[item.depth])
                            + "    "
                            + item.values[0]
                            + "°  →  "
                            + item.values[1]
                            + "°";
            if (item.children.isEmpty() && item.depth < draft.root.depthBelow())
                title += Text.get("sableclevistest.angle_editor.lower_level_locked");
            panel.tree(
                    8,
                    y,
                    262,
                    guides[n],
                    title,
                    item == row,
                    item.expanded,
                    expand,
                    () -> select(item));
        }
        panel.button(274, 219, 22, "▲", offset > 0, () -> scroll(-1));
        panel.button(
                274,
                219 + (visible - 1) * TreeRow.PITCH,
                22,
                "▼",
                offset + visible < tree.size(),
                () -> scroll(1));
        panel.button(
                8,
                304 + extension,
                92,
                Text.get("sableclevistest.angle_editor.split_in_two"),
                group.children.size() < 16,
                () -> run(draft::split));
        panel.button(
                103,
                304 + extension,
                96,
                !row.children.isEmpty()
                        ? Text.get("sableclevistest.angle_editor.enter_lower_level")
                        : row.depth == 2
                                ? Text.get("sableclevistest.angle_editor.max_3_axes")
                                : Text.get("sableclevistest.angle_editor.overlay")
                                        + axis(draft.order[row.depth + 1])
                                        + Text.get("sableclevistest.angle_editor.axis"),
                row.depth < 2,
                () -> run(draft::addChild));
        panel.button(
                202,
                304 + extension,
                94,
                confirm
                        ? Text.get("sableclevistest.angle_editor.confirm_delete")
                        : Text.get("sableclevistest.angle_editor.delete_segment"),
                row.depth > 0 || group.children.size() > 1,
                () -> {
                    if (!row.children.isEmpty() && !confirm) {
                        confirm = true;
                        panel.refreshEditor();
                    } else run(draft::remove);
                });
        panel.button(
                8,
                344 + extension,
                74,
                Text.get("sableclevistest.angle_editor.back"),
                true,
                panel::closeAngles);
        panel.button(
                85,
                344 + extension,
                90,
                existing
                        ? Text.get("sableclevistest.angle_editor.remove_angle_group")
                        : Text.get("sableclevistest.angle_editor.full_circle"),
                true,
                () -> {
                    if (existing) save(true);
                    else run(() -> row.set(AngleArc.FULL));
                });
        panel.button(
                178,
                344 + extension,
                118,
                live == null
                        ? Text.get("sableclevistest.angle_editor.use_this_setting")
                        : Text.get("sableclevistest.angle_editor.save_to_draft"),
                true,
                () -> save(false));
    }

    boolean scroll(int step) {
        offset = Math.clamp(offset + step, 0, Math.max(0, tree.size() - visible));
        panel.refreshEditor();
        return true;
    }

    void hover(double x, double y) {
        mx = x;
        my = y;
    }

    boolean click(double x, double y) {
        if (ranges.isEmpty()) return false;
        int hit = ring.handle(x, y);
        var siblings = draft.selected.parent.children;
        if (hit < 0) {
            int selected = ring.segment(x, y);
            if (selected < 0) return false;
            select(siblings.get(selected));
            return true;
        }
        var row = siblings.get(hit / 2);
        if (draft.selected != row) select(row);
        side = hit % 2;
        original = DecimalField.parse(row.values[side]);
        coincident =
                Math.abs(
                                Math.IEEEremainder(
                                        DecimalField.parse(row.values[0])
                                                - DecimalField.parse(row.values[1]),
                                        360))
                        < 1e-6;
        dragging = draft.tied(side, Screen.hasShiftDown());
        startValues = dragging.stream().map(s -> s.row().values[s.side()]).toArray(String[]::new);
        return true;
    }

    boolean drag(double x, double y) {
        if (dragging == null) return false;
        if (Math.hypot(x - AngleRing.X, y - AngleRing.Y) < 12) return true;
        double degrees = Math.toDegrees(AngleRing.radians(x, y));
        if (coincident) {
            double delta = Math.IEEEremainder(degrees - original, 360);
            if (Math.abs(delta) < 0.2) return true;
            boolean full = draft.selected.arc().width() > Math.PI;
            side = (delta > 0) == full ? 0 : 1;
            dragging = draft.tied(side, Screen.hasShiftDown());
            startValues =
                    dragging.stream().map(s -> s.row().values[s.side()]).toArray(String[]::new);
            coincident = false;
        }
        String value =
                DecimalField.format(
                        Screen.hasControlDown()
                                ? Math.rint(degrees * 10) / 10
                                : Math.rint(degrees));
        for (var stop : dragging) stop.row().values[stop.side()] = value;
        updating = true;
        try {
            fields[side].setValue(value);
        } finally {
            updating = false;
        }
        validate();
        return true;
    }

    boolean release(boolean cancel) {
        if (dragging == null) return false;
        if (cancel
                || ranges.isEmpty()
                || dragging.stream().anyMatch(e -> e.row().arc().width() == 0)) {
            for (int i = 0; i < dragging.size(); i++) {
                var stop = dragging.get(i);
                stop.row().values[stop.side()] = startValues[i];
            }
        }
        dragging = null;
        changed();
        return true;
    }

    private Axis currentAxis() {
        return draft.order[draft.selected.depth];
    }

    AngleArc selectedArc(Axis axis) {
        if (live == null || currentAxis() != axis || ranges.isEmpty()) return null;
        return ranges.get(draft.selected.parent.children.indexOf(draft.selected));
    }

    private String liveLabel() {
        if (live == null) return "";
        var a = ProbeClient.pose(live.a(), 1);
        var b = ProbeClient.pose(live.b(), 1);
        if (a == null || b == null)
            return Text.get("sableclevistest.angle_editor.waiting_for_load");
        var path = route ? panel.route().preview() : live.path();
        RailPath.Sample sample = null;
        if (path != null) {
            var relative = a.frame().transformInverse(new Vector3d(b.point()).sub(a.point()));
            sample = ProbeLines.locate(live, path, relative, a, b);
        }
        pose.read(live, a.frame(), b.frame(), path, sample);
        double angle = pose.angle(currentAxis());
        return Text.get("sableclevistest.angle_editor.current")
                + DecimalField.format(Math.rint(Math.toDegrees(angle) * 10) / 10)
                + "°";
    }

    @Override
    public void draw(GuiGraphics g) {
        panel.caption(g, Text.get("sableclevistest.angle_editor.start_angle"), 169, 82, 0xFFFFFFFF);
        panel.caption(g, Text.get("sableclevistest.angle_editor.end_angle"), 169, 118, 0xFFFFFFFF);
        if (!ranges.isEmpty()) {
            ring.draw(panel, g, mx, my, currentAxis());
            var group = draft.selected.parent.children;
            int i = group.indexOf(draft.selected);
            var arc = ranges.get(i);
            String info =
                    Text.get("sableclevistest.angle_editor.arc_length")
                            + DecimalField.degrees(arc.width())
                            + "°";
            if (arc.wraps()) info += Text.get("sableclevistest.angle_editor.crosses_180");
            for (int j = 0; j < ranges.size(); j++)
                if (j != i) {
                    var relation = arc.relation(ranges.get(j));
                    if (relation == AngleArc.Relation.DISJOINT) continue;
                    info +=
                            relation == AngleArc.Relation.TOUCHING
                                    ? Text.get("sableclevistest.angle_editor.touching")
                                    : Text.get("sableclevistest.angle_editor.overlapping");
                    break;
                }
            panel.caption(g, info, 12, 207, 0xFFFFFFFF);
            panel.caption(g, liveLabel(), 170, 201, 0xFFFFFFFF);
        }
        String info =
                draft.root.children.size() == 1
                                && draft.root.depthBelow() == 0
                                && !ranges.isEmpty()
                                && !ranges.getFirst().wraps()
                        ? Text.get(
                                "sableclevistest.angle_editor.independent_limit_current_axis_only")
                        : Text.get("sableclevistest.angle_editor.segmented_linking")
                                + (tree.indexOf(draft.selected) + 1)
                                + " / "
                                + tree.size()
                                + Text.get("sableclevistest.angle_editor.total");
        panel.caption(
                g,
                info
                        + Text.get("sableclevistest.angle_editor.editing")
                        + axis(currentAxis())
                        + Text.get("sableclevistest.angle_editor.axis"),
                10,
                329 + extension,
                0xFFDDDDDD);
    }
}
