package com.mikoalopex.clevisprobe;

import static com.mikoalopex.clevisprobe.DraftMessage.Capture;
import static com.mikoalopex.clevisprobe.DraftMessage.Switch;
import static com.mikoalopex.clevisprobe.JointTree.Branch.BASIC;
import static com.mikoalopex.clevisprobe.JointTree.Branch.GEOMETRY;
import static com.mikoalopex.clevisprobe.JointTree.Branch.MOTION;
import static com.mikoalopex.clevisprobe.JointTree.Branch.PHYSICS;
import static com.mikoalopex.clevisprobe.JointTree.Branch.SPANS;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joint.Axis;

import net.minecraft.client.gui.GuiGraphics;

/** Persistent outliner above a single property area. All rows refer to the same local request. */
final class JointTree {
    enum Branch {
        BASIC(null, "sableclevistest.joint_tree.basic_info"),
        GEOMETRY(null, "sableclevistest.joint_tree.path_geometry"),
        SPANS(GEOMETRY, "sableclevistest.joint_tree.path_segments"),
        EXITS(GEOMETRY, "sableclevistest.joint_tree.branches"),
        MOTION(null, "sableclevistest.joint_tree.motion_settings"),
        TRAVEL(MOTION, "sableclevistest.joint_tree.move_along_path"),
        FOLLOW(MOTION, "sableclevistest.joint_tree.varies_with_travel"),
        MOVE(MOTION, "sableclevistest.joint_tree.independent_movement"),
        LOCKS(MOVE, "sableclevistest.joint_tree.lock_settings"),
        TURN(MOTION, "sableclevistest.joint_tree.independent_rotation"),
        PHYSICS(null, "sableclevistest.joint_tree.physics_settings");
        final Branch parent;
        private final String title;

        String title() {
            return Text.get(title);
        }

        Branch(Branch parent, String title) {
            this.parent = parent;
            this.title = title;
        }

        int depth() {
            return parent == null ? 0 : parent.depth() + 1;
        }

        boolean under(Branch b) {
            return this == b || parent != null && parent.under(b);
        }

        String path() {
            return parent == null ? title() : parent.path() + " / " + title();
        }
    }

    enum Form {
        AXIS,
        RELEASE,
        ROUTE,
        FRAME,
        LOAD,
        FLEX,
        COLLISION
    }

    record Leaf(Branch parent, String name, Form form, int group, int index, Axis axis) {}

    private final ProbePanel panel;
    private final JointTreeEditor editor;
    private final JointTreeOutline outline;
    private ProbeLink.View view;

    JointTree(ProbePanel panel) {
        this.panel = panel;
        editor = new JointTreeEditor(panel);
        outline = new JointTreeOutline(panel, editor);
    }

    Joint joint() {
        return editor.joint();
    }

    boolean modified() {
        return editor.modified();
    }

    void cancelDelete() {
        editor.cancelDelete();
    }

    boolean loading() {
        return editor.loading();
    }

    boolean flexible() {
        return editor.flexible();
    }

    boolean collisionInfo() {
        return editor.collisionInfo();
    }

    void measured(ProbeLink.LoadView load) {
        editor.measured(load);
    }

    RouteEditor route() {
        return editor.route();
    }

    private boolean ordinary() {
        return !view.current().managed() && !view.current().temporary();
    }

    private boolean loadAvailable() {
        return ordinary()
                && joint().rope() == null
                && joint().kind() != Joint.Kind.DISTANCE
                && joint().kind() != Joint.Kind.FIXED;
    }

    void bind(ProbeLink.View current, int request) {
        boolean same =
                view != null
                        && view.slot() == current.slot()
                        && view.dimension().equals(current.dimension())
                        && view.current() != null
                        && current.current() != null
                        && view.current().managed() == current.current().managed()
                        && view.current().temporary() == current.current().temporary();
        view = current;
        if (view.current() == null) {
            editor.clear();
            return;
        }
        if (editor.hasRevision(current.revision())) {
            if (request == 4 || request == 5 || request == 7 || request == 8) refreshFocus(request);
            return;
        }
        editor.replaceDraft(current.revision(), current.current().joint());
        if (same) {
            focus(request);
            return;
        }
        outline.resetOffset();
        outline.clearExpansion();
        if (!ordinary()) outline.expand(view.current().managed() ? PHYSICS : BASIC);
        else {
            outline.expand(MOTION);
            if (editor.routeEditor().editable()) outline.expand(GEOMETRY);
            focus(request);
        }
    }

    private void refreshFocus(int request) {
        try {
            editor.flush();
            focus(request);
        } catch (IllegalArgumentException | IllegalStateException ex) {
            editor.reportFailure(ex);
        }
    }

    private void focus(int request) {
        if (!ordinary()) return;
        if (request == 4 || request == 8) outline.expand(MOTION);
        if (request == 5 && editor.routeEditor().editable()) {
            outline.expand(GEOMETRY);
            outline.expand(SPANS);
        }
        if (request == 7 && loadAvailable()) {
            outline.expand(PHYSICS);
            editor.select(editor.loadLeaf());
        }
        if (request == 8 && (joint().rope() != null || joint().radial()))
            editor.select(editor.flexLeaf());
    }

    boolean leave() {
        return editor.leave();
    }

    void pickedSegment(int i) {
        outline.pickedSegment(i);
    }

    void change(Switch step) {
        editor.change(step);
    }

    void capture(Capture mode) {
        editor.capture(mode);
    }

    boolean scroll(int step) {
        return outline.scroll(step);
    }

    void build(int height) {
        outline.build(height, view, ordinary(), loadAvailable());
        if (editor.selected() != null) {
            panel.form(outline.formY() + 21);
            editor.buildForm(view);
            panel.form(0);
        }
        if (ordinary()) {
            boolean can = modified();
            panel.button(
                    8,
                    height - 45,
                    85,
                    Text.get("sableclevistest.joint_tree.undo"),
                    can,
                    () -> editor.rollback(false));
            panel.button(
                    96,
                    height - 45,
                    105,
                    Text.get("sableclevistest.joint_tree.discard_draft"),
                    can,
                    () -> editor.rollback(true));
            panel.button(
                    204,
                    height - 45,
                    144,
                    Text.get("sableclevistest.joint_tree.apply_all"),
                    can,
                    editor::apply);
        }
    }

    void draw(GuiGraphics g) {
        outline.drawScrollbar(g);
        Leaf selected = editor.selected();
        if (selected == null) return;
        int formY = outline.formY();
        panel.fill(g, 7, formY, 349, formY + 171, 0xFF424242);
        panel.fill(g, 7, formY, 349, formY + 19, 0xFF252525);
        panel.label(
                g,
                selected.parent().path() + " / " + selected.name(),
                12,
                formY + 6,
                330,
                0xFFFFFFFF);
        panel.form(formY + 21);
        editor.drawForm(g, view);
        panel.form(0);
    }

    String hint() {
        return editor.hint();
    }
}
