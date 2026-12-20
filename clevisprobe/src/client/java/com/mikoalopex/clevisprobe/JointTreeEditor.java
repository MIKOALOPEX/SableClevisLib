package com.mikoalopex.clevisprobe;

import static com.mikoalopex.clevisprobe.DraftMessage.Capture;
import static com.mikoalopex.clevisprobe.DraftMessage.Step;
import static com.mikoalopex.clevisprobe.DraftMessage.Switch;
import static com.mikoalopex.clevisprobe.JointTree.Branch.FOLLOW;
import static com.mikoalopex.clevisprobe.JointTree.Branch.MOTION;
import static com.mikoalopex.clevisprobe.JointTree.Branch.MOVE;
import static com.mikoalopex.clevisprobe.JointTree.Branch.PHYSICS;
import static com.mikoalopex.clevisprobe.JointTree.Branch.SPANS;
import static com.mikoalopex.clevisprobe.JointTree.Branch.TURN;
import static com.mikoalopex.clevisprobe.RouteEditor.Action;
import static com.mikoalopex.clevisprobe.RouteEditor.LINKS;
import static com.mikoalopex.clevisprobe.RouteEditor.SEGMENTS;

import com.mikoalopex.clevisprobe.JointTree.Branch;
import com.mikoalopex.clevisprobe.JointTree.Form;
import com.mikoalopex.clevisprobe.JointTree.Leaf;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.JointActions;
import com.mikoalopex.sableclevislib.api.motion.AxisFrame;

import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.neoforge.network.PacketDistributor;

/** Owns the joint draft, selection and edit operations behind the inspector tree. */
final class JointTreeEditor {
    private static final int FRAME_MOVE = 0, FRAME_TURN = 1;
    private final ProbePanel panel;
    private final ProbeEditor motor;
    private final DynamicsEditor dynamics;
    private final RouteEditor route;
    private final FrameControl frame = new FrameControl();
    private JointDraft draft;
    private Leaf selected;
    private boolean followSelection, confirmDelete;

    JointTreeEditor(ProbePanel panel) {
        this.panel = panel;
        motor = new ProbeEditor(panel);
        dynamics = new DynamicsEditor(panel);
        route = new RouteEditor(panel);
    }

    Joint joint() {
        return draft.joint();
    }

    boolean modified() {
        return draft != null && (draft.dirty() || selected != null && !collisionInfo());
    }

    void cancelDelete() {
        confirmDelete = false;
    }

    boolean confirmingDelete() {
        return confirmDelete;
    }

    boolean following() {
        return followSelection;
    }

    void stopFollowing() {
        followSelection = false;
    }

    Leaf selected() {
        return selected;
    }

    private boolean showing(Form form) {
        return selected != null && selected.form() == form;
    }

    boolean loading() {
        return showing(Form.LOAD);
    }

    boolean flexible() {
        return showing(Form.FLEX);
    }

    boolean collisionInfo() {
        return showing(Form.COLLISION);
    }

    void measured(ProbeLink.LoadView load) {
        dynamics.measure(load);
    }

    RouteEditor route() {
        return draft != null && joint().path() != null ? route : null;
    }

    RouteEditor routeEditor() {
        return route;
    }

    Capture capture() {
        return draft.packet().capture();
    }

    boolean hasRevision(long revision) {
        return draft != null && draft.revision() == revision;
    }

    void clear() {
        draft = null;
        selected = null;
    }

    void replaceDraft(long revision, Joint joint) {
        draft = new JointDraft(revision, joint);
        selected = null;
        confirmDelete = false;
        route.reset(this.joint(), draft.revision());
    }

    void flush() {
        Step edit = null;
        if (selected != null)
            switch (selected.form()) {
                case AXIS, RELEASE -> edit = motor.read();
                case LOAD, FLEX -> edit = dynamics.read();
                case FRAME -> {
                    if (frame.edited())
                        edit = new FrameChange(selected.group() == FRAME_TURN, frame.read());
                }
                default -> {}
            }
        if (edit != null) draft.stage(edit);
        if (!(edit instanceof FrameChange)) route.save(draft);
        selected = null;
        confirmDelete = false;
        route.reset(joint(), draft.revision());
    }

    boolean leave() {
        try {
            flush();
            if (!draft.dirty()) return true;
            panel.refreshEditor();
            panel.feedback(
                    Text.get("sableclevistest.joint_tree.apply_or_discard_this_draft_before"));
        } catch (IllegalArgumentException | IllegalStateException e) {
            panel.feedback(Text.error(e));
        }
        return false;
    }

    void select(Leaf item) {
        if (item == null) return;
        if (item.form() == Form.ROUTE
                && (!route.editable() || item.index() >= route.size(item.group()))) {
            panel.refreshEditor();
            throw Text.invalid("sableclevistest.joint_tree.the_list_has_been_updated_please");
        }
        selected = item;
        followSelection = true;
        switch (item.form()) {
            case AXIS, RELEASE -> motor.begin(joint(), draft.revision(), item.axis());
            case LOAD, FLEX -> dynamics.begin(joint(), draft.revision(), item.form() == Form.LOAD);
            case ROUTE -> route.open(item.group(), item.index());
            case FRAME -> {
                boolean angular = item.group() == FRAME_TURN;
                frame.begin(
                        angular ? joint().rotationChoice() : joint().movementFrame(),
                        joint().path() != null,
                        angular,
                        value -> setFrame(angular, value));
            }
            default -> {}
        }
    }

    private void setFrame(boolean angular, AxisFrame value) {
        guarded(
                () -> {
                    draft.stage(new FrameChange(angular, value));
                    route.reset(joint(), draft.revision());
                    select(angular ? turnFrameLeaf() : moveFrameLeaf());
                    panel.refreshEditor();
                });
    }

    void pickSegment(int i) {
        selected = routeLeaf(SPANS, SEGMENTS, i);
        followSelection = true;
    }

    void activate(Leaf item) {
        guarded(
                () -> {
                    boolean closing = item.equals(selected);
                    flush();
                    if (!closing && (item.form() != Form.AXIS || joint().canDrive(item.axis())))
                        select(item);
                    panel.refreshEditor();
                });
    }

    private void update(Runnable action, boolean keep) {
        guarded(
                () -> {
                    Leaf old = selected;
                    flush();
                    try {
                        action.run();
                    } finally {
                        route.reset(joint(), draft.revision());
                        if (keep) select(old);
                        panel.refreshEditor();
                    }
                });
    }

    void change(Switch step) {
        update(() -> draft.stage(step), step == Switch.WINCH || step == Switch.CONTACTS);
    }

    void capture(Capture mode) {
        update(() -> draft.capture(mode), mode == Capture.STOP);
    }

    void apply() {
        update(
                () -> {
                    if (!draft.dirty()) throw Text.invalid("sableclevistest.joint_tree.no_changes");
                    PacketDistributor.sendToServer(draft.packet());
                },
                false);
    }

    void rollback(boolean all) {
        var before = draft.packet();
        if (all) draft.reset();
        else {
            try {
                flush();
                if (draft.packet() != before || draft.dirty()) draft.undo();
            } catch (IllegalArgumentException | IllegalStateException ignored) {
                // Cancel malformed uncommitted input without undoing an earlier valid edit.
            }
        }
        selected = null;
        confirmDelete = false;
        route.reset(joint(), draft.revision());
        panel.refreshEditor();
    }

    void addPassive(Axis axis) {
        update(
                () ->
                        draft.stage(
                                new ParameterEdit(
                                        draft.revision(),
                                        ParameterEdit.Mode.PASSIVE,
                                        axis,
                                        false,
                                        new double[6])),
                false);
    }

    void editAngles() {
        guarded(
                () -> {
                    flush();
                    if (route.editable()) route.angles(draft);
                    else panel.angles(JointActions.from(joint()), null, draft::stage);
                });
    }

    void deleteConstraint() {
        boolean confirmed = confirmDelete;
        if (!leave()) return;
        if (confirmed) panel.send("remove " + panel.slot());
        else {
            confirmDelete = true;
            panel.refreshEditor();
        }
    }

    void attachToPath() {
        if (!leave()) return;
        panel.placement(
                "share " + panel.slot(), Text.get("sableclevistest.joint_tree.attach_to_path"));
    }

    private void guarded(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException | IllegalStateException ex) {
            reportFailure(ex);
        }
    }

    void reportFailure(RuntimeException ex) {
        panel.feedback(Text.get("sableclevistest.joint_tree.tip") + Text.error(ex));
    }

    void routeAction(int group, int i, Action op) {
        guarded(() -> applyRouteAction(group, i, op));
    }

    private void applyRouteAction(int group, int i, Action op) {
        boolean moving = op == Action.UP || op == Action.DOWN;
        boolean adding = op == Action.MOVE || op == Action.SPIN || op == Action.OFFSET;
        var old = selected;
        flush();
        try {
            if (i >= route.size(group))
                throw Text.invalid("sableclevistest.joint_tree.the_list_has_been_updated_please");
            int next = moving ? route.neighbor(group, i, op == Action.UP ? -1 : 1) : i;
            if (moving && next < 0)
                throw Text.invalid("sableclevistest.joint_tree.the_list_has_been_updated_please");
            route.act(group, i, op);
            route.save(draft);
            route.reset(joint(), draft.revision());
            if (moving) select(routeLeaf(old.parent(), group, next));
            if (adding)
                select(routeLeaf(group == LINKS ? FOLLOW : MOVE, group, route.size(group) - 1));
        } catch (IllegalArgumentException | IllegalStateException e) {
            route.reset(joint(), draft.revision());
            throw e;
        } finally {
            panel.refreshEditor();
        }
    }

    void buildForm(ProbeLink.View view) {
        if (selected == null) return;
        switch (selected.form()) {
            case AXIS, RELEASE -> motor.build();
            case ROUTE -> route.build();
            case FRAME -> frame.build(panel, 78);
            case FLEX, LOAD -> dynamics.build(draft.packet().capture() == Capture.STOP);
            case COLLISION -> panel.contacts(view, joint());
        }
    }

    void drawForm(GuiGraphics g, ProbeLink.View view) {
        if (selected == null) return;
        switch (selected.form()) {
            case AXIS, RELEASE -> motor.draw(g);
            case ROUTE -> route.draw(g);
            case FRAME -> frame.draw(panel, g, 78);
            case LOAD, FLEX -> dynamics.draw(g);
            case COLLISION -> panel.drawContacts(view, g);
        }
    }

    String hint() {
        if (selected == null)
            return draft.dirty()
                    ? Text.get("sableclevistest.joint_tree.draft_not_applied_you_can_keep")
                    : Text.get("sableclevistest.joint_tree.click_arrows_to_expand_groups_and");
        return switch (selected.form()) {
            case AXIS, RELEASE -> motor.hint();
            case ROUTE -> route.hint();
            case FRAME -> frame.hint();
            case LOAD, FLEX -> dynamics.hint();
            case COLLISION ->
                    Text.get("sableclevistest.joint_tree.only_collision_settings_used_by_this");
        };
    }

    Leaf axisLeaf(Branch parent, Axis axis, String name) {
        return new Leaf(parent, name, Form.AXIS, -1, -1, axis);
    }

    Leaf simple(Branch parent, String name, Form form) {
        return new Leaf(parent, name, form, -1, -1, null);
    }

    Leaf loadLeaf() {
        return simple(PHYSICS, Text.get("sableclevistest.joint_tree.load_adaptation"), Form.LOAD);
    }

    Leaf flexLeaf() {
        return simple(
                MOTION,
                joint().rope() != null
                        ? Text.get("sableclevistest.joint_tree.winch_and_rope_length")
                        : joint().kind() == Joint.Kind.SPRING
                                ? Text.get("sableclevistest.joint_tree.spring")
                                : Text.get("sableclevistest.joint_tree.distance"),
                Form.FLEX);
    }

    Leaf moveFrameLeaf() {
        return frameLeaf(MOVE, false);
    }

    Leaf turnFrameLeaf() {
        return frameLeaf(TURN, true);
    }

    private Leaf frameLeaf(Branch parent, boolean angular) {
        return new Leaf(
                parent,
                Text.get("sableclevistest.frames.reference_frame")
                        + " · "
                        + FrameControl.label(
                                angular ? joint().rotationChoice() : joint().movementFrame()),
                Form.FRAME,
                angular ? FRAME_TURN : FRAME_MOVE,
                -1,
                null);
    }

    Leaf routeLeaf(Branch parent, int group, int i) {
        return new Leaf(parent, route.row(group, i), Form.ROUTE, group, i, null);
    }
}
