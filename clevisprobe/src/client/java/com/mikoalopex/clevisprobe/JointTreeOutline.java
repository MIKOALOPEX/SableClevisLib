package com.mikoalopex.clevisprobe;

import static com.mikoalopex.clevisprobe.DraftMessage.Capture;
import static com.mikoalopex.clevisprobe.DraftMessage.Switch;
import static com.mikoalopex.clevisprobe.JointTree.Branch.BASIC;
import static com.mikoalopex.clevisprobe.JointTree.Branch.EXITS;
import static com.mikoalopex.clevisprobe.JointTree.Branch.FOLLOW;
import static com.mikoalopex.clevisprobe.JointTree.Branch.GEOMETRY;
import static com.mikoalopex.clevisprobe.JointTree.Branch.LOCKS;
import static com.mikoalopex.clevisprobe.JointTree.Branch.MOTION;
import static com.mikoalopex.clevisprobe.JointTree.Branch.MOVE;
import static com.mikoalopex.clevisprobe.JointTree.Branch.PHYSICS;
import static com.mikoalopex.clevisprobe.JointTree.Branch.SPANS;
import static com.mikoalopex.clevisprobe.JointTree.Branch.TRAVEL;
import static com.mikoalopex.clevisprobe.JointTree.Branch.TURN;
import static com.mikoalopex.clevisprobe.RouteEditor.AXES;
import static com.mikoalopex.clevisprobe.RouteEditor.Action;
import static com.mikoalopex.clevisprobe.RouteEditor.BRANCHES;
import static com.mikoalopex.clevisprobe.RouteEditor.LINKS;
import static com.mikoalopex.clevisprobe.RouteEditor.SEGMENTS;

import com.mikoalopex.clevisprobe.JointTree.Branch;
import com.mikoalopex.clevisprobe.JointTree.Form;
import com.mikoalopex.clevisprobe.JointTree.Leaf;
import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.Joints;

import net.minecraft.client.gui.GuiGraphics;

import java.util.ArrayList;
import java.util.EnumSet;

/** Builds the inspector tree rows and owns expansion, scrolling and guide layout. */
final class JointTreeOutline {
    private static final Axis[] TRANSLATIONS = {Axis.TX, Axis.TY, Axis.TZ};
    private static final Axis[] ROTATIONS = {Axis.RX, Axis.RY, Axis.RZ};

    private sealed interface Node permits FolderNode, ActionNode, ItemNode, RouteNode {
        int depth();
    }

    private record FolderNode(int depth, Branch branch, boolean open) implements Node {}

    private record ActionNode(int depth, String name, Runnable click) implements Node {}

    private record ItemNode(int depth, Leaf item, boolean chosen) implements Node {}

    private record RouteNode(int depth, Leaf item, int group, int index, boolean chosen)
            implements Node {}

    private final ProbePanel panel;
    private final JointTreeEditor editor;
    private final EnumSet<Branch> expanded = EnumSet.of(GEOMETRY, MOTION);
    private final ArrayList<Node> rows = new ArrayList<>();
    private int offset, visible, formY;
    private int reveal = -1;

    JointTreeOutline(ProbePanel panel, JointTreeEditor editor) {
        this.panel = panel;
        this.editor = editor;
    }

    void expand(Branch branch) {
        expanded.add(branch);
    }

    void clearExpansion() {
        expanded.clear();
    }

    void resetOffset() {
        offset = 0;
    }

    void pickedSegment(int i) {
        expanded.add(GEOMETRY);
        expanded.add(SPANS);
        editor.pickSegment(i);
    }

    boolean scroll(int step) {
        int next = Math.clamp(offset + step, 0, Math.max(0, rows.size() - visible));
        if (offset != next) {
            offset = next;
            panel.refreshEditor();
        }
        return true;
    }

    int formY() {
        return formY;
    }

    void build(int height, ProbeLink.View view, boolean ordinary, boolean loadAvailable) {
        collect(view, ordinary, loadAvailable);
        formY = height - 49 - (editor.selected() == null ? 0 : 174);
        visible = Math.max(1, (formY - 56) / TreeRow.PITCH);
        if (reveal >= 0) offset = Math.clamp(offset, Math.max(0, reveal - visible + 1), reveal);
        reveal = -1;
        editor.stopFollowing();
        offset = Math.clamp(offset, 0, Math.max(0, rows.size() - visible));
        var guides = TreeGuides.layout(rows, Node::depth);
        int end = Math.min(rows.size(), offset + visible);
        for (int i = offset; i < end; i++)
            place(rows.get(i), i, 54 + (i - offset) * TreeRow.PITCH, guides[i]);
        if (visible < rows.size()) {
            panel.button(334, 54, 16, "▲", offset > 0, () -> scroll(-1));
            panel.button(334, formY - 22, 16, "▼", offset + visible < rows.size(), () -> scroll(1));
        }
    }

    void drawScrollbar(GuiGraphics g) {
        if (rows.size() <= visible) return;
        int track = formY - 98, thumb = Math.max(5, track * visible / rows.size());
        int y = 75 + (track - thumb) * offset / (rows.size() - visible);
        panel.fill(g, 339, 75, 345, 75 + track, 0xFF191919);
        panel.fill(g, 339, y, 345, y + thumb, 0xFFBBBBBB);
    }

    private void collect(ProbeLink.View view, boolean ordinary, boolean loadAvailable) {
        rows.clear();
        if (folder(BASIC)) {
            action(
                    BASIC,
                    Text.get("sableclevistest.joint_tree.detailed_status"),
                    () -> panel.chat("status"));
            action(BASIC, Text.get("sableclevistest.joint_tree.get_uuid"), () -> panel.chat("id"));
            if (!view.current().managed())
                action(
                        BASIC,
                        editor.confirmingDelete()
                                ? Text.get("sableclevistest.joint_tree.cclick_again_to_confirm")
                                        + panel.slot()
                                : view.current().temporary()
                                        ? Text.get("sableclevistest.joint_tree.release_early")
                                        : Text.get(
                                                "sableclevistest.joint_tree.delete_this_constraint"),
                        editor::deleteConstraint);
        }
        if (ordinary) {
            geometry();
            motion();
        }
        if (!view.current().temporary() && folder(PHYSICS)) {
            leaf(
                    editor.simple(
                            PHYSICS,
                            Text.get("sableclevistest.joint_tree.collision"),
                            Form.COLLISION));
            if (loadAvailable) leaf(editor.loadLeaf());
        }
    }

    private boolean folder(Branch branch) {
        boolean open = expanded.contains(branch);
        rows.add(new FolderNode(branch.depth(), branch, open));
        return open;
    }

    private void action(Branch parent, String name, Runnable click) {
        rows.add(new ActionNode(parent.depth() + 1, name, click));
    }

    private void leaf(Leaf item) {
        boolean chosen = item.equals(editor.selected());
        if (chosen && editor.following()) reveal = rows.size();
        rows.add(new ItemNode(item.parent().depth() + 1, item, chosen));
    }

    private void axis(Branch parent, Axis axis, String name) {
        leaf(editor.axisLeaf(parent, axis, name));
    }

    private void geometry() {
        if (Joints.editableSlider(editor.joint())) {
            if (folder(GEOMETRY))
                action(
                        GEOMETRY,
                        Text.get("sableclevistest.joint_tree.convert_finite_slide_rail_to_path"),
                        () -> editor.change(Switch.CONVERT));
            return;
        }
        if (!editor.routeEditor().editable() || !folder(GEOMETRY)) return;
        if (folder(SPANS)) {
            for (int i = 0; i < editor.routeEditor().size(SEGMENTS); i++)
                routeItem(SPANS, SEGMENTS, i);
        }
        if (editor.routeEditor().size(BRANCHES) > 0 && folder(EXITS))
            for (int i = 0; i < editor.routeEditor().size(BRANCHES); i++)
                routeItem(EXITS, BRANCHES, i);
        action(
                GEOMETRY,
                Text.get("sableclevistest.joint_tree.attach_another_body"),
                editor::attachToPath);
    }

    private void lockControls(Branch parent) {
        var j = editor.joint();
        if (j.held())
            action(
                    parent,
                    Text.get("sableclevistest.joint_tree.resume_motion"),
                    () -> editor.change(Switch.RESUME));
        else {
            action(
                    parent,
                    editor.capture() == Capture.HOLD
                            ? Text.get("sableclevistest.joint_tree.cancel_lock_plan")
                            : Text.get(
                                    "sableclevistest.joint_tree.lock_current_position_when_applied"),
                    () -> editor.capture(Capture.HOLD));
            action(
                    parent,
                    Text.get("sableclevistest.joint_tree.auto_lock_on_arrival")
                            + (j.guide() != null && j.guide().autoLock()
                                    ? Text.get("sableclevistest.joint_tree.on")
                                    : Text.get("sableclevistest.joint_tree.off")),
                    () -> editor.change(Switch.AUTO_LOCK));
        }
    }

    private void moves() {
        var j = editor.joint();
        if (j.path() != null && !editor.routeEditor().editable() || !folder(MOVE)) return;
        if (editor.routeEditor().editable()) {
            leaf(editor.moveFrameLeaf());
            for (int i = 0; i < editor.routeEditor().size(AXES); i++)
                if (!editor.routeEditor().angular(i)) routeItem(MOVE, AXES, i);
            action(
                    MOVE,
                    Text.get("sableclevistest.joint_tree.add_lateral_movement"),
                    () -> editor.routeAction(AXES, -1, Action.MOVE));
            return;
        }
        boolean sliding = ParameterEdit.canTravel(j);
        if (!j.held()) {
            leaf(editor.moveFrameLeaf());
            for (Axis a : TRANSLATIONS) {
                if (j.canDrive(a))
                    axis(
                            MOVE,
                            a,
                            a == Axis.TX && sliding
                                    ? Text.get("sableclevistest.joint_tree.move_and_limit_along_x")
                                    : ProbeAxes.label(a));
                else
                    action(
                            MOVE,
                            Text.get("sableclevistest.joint_tree.add") + ProbeAxes.label(a),
                            () -> editor.addPassive(a));
            }
        }
        if (sliding && folder(LOCKS)) lockControls(LOCKS);
    }

    private void motion() {
        var j = editor.joint();
        if (!folder(MOTION)) return;
        if (j.rope() != null || j.radial()) {
            leaf(editor.flexLeaf());
            return;
        }
        if (j.path() != null && folder(TRAVEL)) {
            if (!j.held())
                axis(TRAVEL, Axis.TX, Text.get("sableclevistest.joint_tree.travel_drive"));
            leaf(
                    editor.simple(
                            TRAVEL,
                            Text.get("sableclevistest.joint_tree.release_on_derail"),
                            Form.RELEASE));
            lockControls(TRAVEL);
        }
        if (j.held()) {
            if (j.path() == null) moves();
            return;
        }
        if (editor.routeEditor().editable() && folder(FOLLOW)) {
            for (int i = 0; i < editor.routeEditor().size(LINKS); i++) routeItem(FOLLOW, LINKS, i);
            action(
                    FOLLOW,
                    Text.get("sableclevistest.joint_tree.add_travel_rotation"),
                    () -> editor.routeAction(LINKS, -1, Action.SPIN));
            action(
                    FOLLOW,
                    Text.get("sableclevistest.joint_tree.add_travel_offset"),
                    () -> editor.routeAction(LINKS, -1, Action.OFFSET));
        }
        moves();
        if (j.path() != null
                && !editor.routeEditor().editable()
                && !j.canDrive(Axis.RX)
                && j.layers() == null) return;
        if (!folder(TURN)) return;
        boolean twist = j.path() != null && j.layers() == null && j.canDrive(Axis.RX);
        if (!twist && (j.path() == null || editor.routeEditor().editable())) {
            leaf(editor.turnFrameLeaf());
            action(
                    TURN,
                    Text.get("sableclevistest.joint_tree.angles_segments")
                            + (j.layers() == null
                                    ? ""
                                    : Text.get("sableclevistest.joint_tree.grouped")),
                    editor::editAngles);
        }
        if (editor.routeEditor().editable() && !twist && j.layers() == null)
            for (int i = 0; i < editor.routeEditor().size(AXES); i++)
                if (editor.routeEditor().angular(i)) routeItem(TURN, AXES, i);
        for (Axis a : ROTATIONS)
            if (j.canDrive(a) && ParameterEdit.editable(j, a))
                axis(
                        TURN,
                        a,
                        twist
                                ? Text.get("sableclevistest.joint_tree.rotate_around_tangent")
                                : ProbeAxes.label(a)
                                        + Text.get("sableclevistest.joint_tree.drive"));
    }

    private void routeItem(Branch parent, int group, int i) {
        var item = editor.routeLeaf(parent, group, i);
        Leaf current = editor.selected();
        boolean chosen = current != null && current.group() == group && current.index() == i;
        if (chosen && editor.following()) reveal = rows.size();
        rows.add(new RouteNode(parent.depth() + 1, item, group, i, chosen));
    }

    private void place(Node node, int row, int y, TreeGuides guides) {
        switch (node) {
            case FolderNode folder -> {
                Branch branch = folder.branch();
                Runnable toggle = () -> toggle(branch, row);
                panel.tree(8, y, 324, guides, branch.title(), false, folder.open(), toggle, toggle);
            }
            case ActionNode action ->
                    panel.tree(
                            8, y, 324, guides, action.name(), false, false, null, action.click());
            case ItemNode item ->
                    panel.tree(
                            8,
                            y,
                            324,
                            guides,
                            item.item().name(),
                            item.chosen(),
                            false,
                            null,
                            () -> editor.activate(item.item()));
            case RouteNode route -> routeRow(route, y, guides);
        }
    }

    private void routeRow(RouteNode row, int y, TreeGuides guides) {
        int group = row.group(), i = row.index();
        Leaf item = row.item();
        boolean chosen = row.chosen();
        if (group == BRANCHES) {
            boolean active = editor.routeEditor().node(i) >= 0;
            panel.tree(
                    8,
                    y,
                    277,
                    guides,
                    item.name() + (active ? Text.get("sableclevistest.joint_tree.switch") : ""),
                    false,
                    false,
                    null,
                    () -> switchBranch(group, i, active));
        } else {
            boolean toggle = group != LINKS || !editor.routeEditor().rootLayer(i);
            panel.tree(
                    8,
                    y,
                    chosen ? 194 : toggle ? 288 : 324,
                    guides,
                    item.name(),
                    chosen,
                    false,
                    null,
                    () -> editor.activate(item));
            if (toggle)
                panel.button(
                        chosen ? 204 : 300,
                        y,
                        32,
                        editor.routeEditor().isEnabled(group, i)
                                ? Text.get("sableclevistest.joint_tree.on")
                                : Text.get("sableclevistest.joint_tree.off"),
                        true,
                        () -> editor.routeAction(group, i, Action.TOGGLE));
            if (!chosen) return;
            panel.button(
                    238,
                    y,
                    22,
                    "↑",
                    editor.routeEditor().neighbor(group, i, -1) >= 0,
                    () -> editor.routeAction(group, i, Action.UP));
            panel.button(
                    262,
                    y,
                    23,
                    "↓",
                    editor.routeEditor().neighbor(group, i, 1) >= 0,
                    () -> editor.routeAction(group, i, Action.DOWN));
            if (!toggle) return;
        }
        panel.button(
                287,
                y,
                45,
                Text.get("sableclevistest.joint_tree.delete"),
                group != SEGMENTS || editor.routeEditor().size(SEGMENTS) > 1,
                () -> editor.routeAction(group, i, Action.DELETE));
    }

    private void switchBranch(int group, int i, boolean active) {
        if (active) editor.routeAction(group, i, Action.SWITCH);
        else panel.feedback(Text.get("sableclevistest.joint_tree.this_branch_is_not_attached_to"));
    }

    private void toggle(Branch branch, int row) {
        try {
            if (expanded.contains(branch)) {
                if (editor.selected() != null && editor.selected().parent().under(branch))
                    editor.flush();
                expanded.remove(branch);
            } else {
                expanded.add(branch);
                reveal = row + 1;
            }
            editor.cancelDelete();
            panel.refreshEditor();
        } catch (IllegalArgumentException | IllegalStateException ex) {
            editor.reportFailure(ex);
        }
    }
}
