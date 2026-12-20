package com.mikoalopex.clevisprobe;

import static com.mikoalopex.clevisprobe.DecimalField.format;
import static com.mikoalopex.clevisprobe.DecimalField.parse;

import com.mikoalopex.sableclevislib.api.geometry.Curves.Shape;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Kind;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan.Frame;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan.Layer;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan.Operation;

import net.minecraft.client.gui.GuiGraphics;

import java.util.Arrays;
import java.util.function.Consumer;

/** Builds and draws the route field controls and owns their click actions. */
final class RouteForm {
    private static final Runnable NO_ACTION = () -> {};
    private static final Bench.Mode[] SHAPES =
            Arrays.stream(Bench.Mode.values())
                    .filter(Bench.Mode::spatial)
                    .toArray(Bench.Mode[]::new);

    private final RouteEditor editor;
    private final RouteField input;

    RouteForm(RouteEditor editor, RouteField input) {
        this.editor = editor;
        this.input = input;
    }

    void build() {
        var panel = editor.panel();
        boolean root = editor.layers() && editor.layer().operation() == Operation.PATH;
        if (!root) {
            panel.button(140, 79, 72, input.name() + " ▼", input.fields() > 1, this::chooseField);
            if (!editor.layers())
                panel.button(
                        216,
                        79,
                        80,
                        Text.get("sableclevistest.route_editor.pick_in_world"),
                        !input.dimensions(),
                        editor::pickPoint);
            else panel.button(216, 79, 80, frameLabel(), true, this::chooseFrameMenu);
        }
        if (root) {
            input.ensureTransition();
            panel.input(
                    9,
                    114,
                    138,
                    Text.get("sableclevistest.route_editor.orientation_transition_s"),
                    input.slew(),
                    true,
                    input::slew);
            panel.input(
                    155,
                    114,
                    139,
                    Text.get("sableclevistest.route_editor.join_speed_blocks_s"),
                    input.rejoin(),
                    true,
                    input::rejoin);
        } else {
            for (int i = 0; i < 3; i++) {
                if (input.caption(i).isEmpty()) continue;
                int id = i;
                panel.input(
                        9 + i * 97,
                        114,
                        92,
                        input.caption(i),
                        input.value(i),
                        true,
                        v -> input.value(id, v));
            }
        }
        btn(244, 180, 52, Text.get("sableclevistest.route_editor.preview"), true, NO_ACTION);
        if (!editor.layers() && editor.span().kind() == Kind.BEZIER && editor.field() >= 2) {
            btn(
                    138,
                    180,
                    48,
                    Text.get("sableclevistest.route_editor.collinear"),
                    true,
                    () -> alignHandle(false));
            btn(
                    190,
                    180,
                    49,
                    Text.get("sableclevistest.route_editor.mirror"),
                    true,
                    () -> alignHandle(true));
        }
        if (!editor.layers()) segmentButtons();
    }

    private void segmentButtons() {
        var panel = editor.panel();
        var path = editor.path();
        boolean closed = path.closed();
        int index = editor.index();
        int count = editor.count();
        boolean closedEnd = closed && index + 1 == count;
        panel.button(
                8,
                136,
                142,
                Text.get("sableclevistest.route_editor.change_segment_type"),
                true,
                this::chooseReplacementType);
        if (!closedEnd)
            panel.button(
                    154,
                    136,
                    142,
                    Text.get("sableclevistest.route_editor.add_next_segment"),
                    true,
                    this::addNext);
        panel.input(
                8,
                158,
                35,
                Text.get("sableclevistest.route_editor.split_point"),
                input.split(),
                true,
                input::split);
        btn(44, 157, 34, Text.get("sableclevistest.route_editor.split"), true, this::splitSegment);
        btn(
                81,
                157,
                69,
                Text.get("sableclevistest.route_editor.create_branch"),
                !closed && index + 1 < count,
                this::forkSegment);
        btn(
                154,
                157,
                69,
                Text.get("sableclevistest.route_editor.reverse"),
                true,
                this::reversePath);
        btn(
                227,
                157,
                69,
                closed
                        ? Text.get("sableclevistest.route_editor.open_loop")
                        : Text.get("sableclevistest.route_editor.close_loop"),
                true,
                this::toggleLoop);
    }

    private void addNext() {
        try {
            input.writeField();
            input.prepare();
            chooseSpan(editor.index() + 1);
        } catch (IllegalArgumentException e) {
            editor.panel().feedback(Text.error(e));
        }
    }

    private void chooseReplacementType() {
        shapeMenu(
                Text.get("sableclevistest.route_editor.edit_this_segment_keep_endpoints_and"),
                this::replaceSegmentType);
    }

    private void replaceSegmentType(Shape shape) {
        change(
                () -> {
                    editor.editShape(SpatialPath.replace(editor.draft(), editor.index(), shape));
                    editor.setField(shape == Shape.LINE ? 0 : 2);
                });
    }

    private void shapeMenu(String title, Consumer<Shape> choose) {
        var labels = Arrays.stream(SHAPES).map(Bench.Mode::label).toArray(String[]::new);
        editor.panel().dropdown(title, labels, i -> choose.accept(SHAPES[i].shape));
    }

    private void chooseSpan(int at) {
        if (at == editor.path().segments().size() && editor.path().closed()) {
            editor.panel().refreshEditor();
            editor.panel()
                    .feedback(
                            Text.get("sableclevistest.route_editor.open_the_loop_first_or_insert"));
            return;
        }
        shapeMenu(
                Text.get("sableclevistest.route_editor.select_the_next_segment_then_right"),
                shape -> editor.beginInsert(at, shape));
    }

    private void chooseField() {
        editor.panel()
                .dropdown(
                        Text.get("sableclevistest.route_editor.configuration_items"),
                        Arrays.copyOf(fieldLabels(), input.fields()),
                        this::selectField);
    }

    private void selectField(int i) {
        change(() -> editor.setField(i));
    }

    private String[] fieldLabels() {
        if (editor.layers())
            return new String[] {
                Text.get("sableclevistest.route_editor.coefficient"),
                Text.get("sableclevistest.route_editor.direction"),
                Text.get("sableclevistest.route_editor.pivot")
            };
        return switch (editor.span().kind()) {
            case LINE ->
                    new String[] {
                        Text.get("sableclevistest.route_editor.end"),
                        Text.get("sableclevistest.route_editor.start"),
                        Text.get("sableclevistest.route_editor.length")
                    };
            case ARC ->
                    new String[] {
                        Text.get("sableclevistest.route_editor.end"),
                        Text.get("sableclevistest.route_editor.start"),
                        Text.get("sableclevistest.route_editor.arc_point"),
                        Text.get("sableclevistest.route_editor.size")
                    };
            case BEZIER ->
                    new String[] {
                        Text.get("sableclevistest.route_editor.end"),
                        Text.get("sableclevistest.route_editor.start"),
                        Text.get("sableclevistest.route_editor.control_handle_1"),
                        Text.get("sableclevistest.route_editor.control_handle_2")
                    };
        };
    }

    private String frameLabel() {
        return switch (editor.layer().frame()) {
                    case PARENT -> Text.get("sableclevistest.route_editor.parent");
                    case HOST -> Text.get("sableclevistest.route_editor.host");
                    case TANGENT -> Text.get("sableclevistest.freedom_editor.along_tangent");
                }
                + " ▼";
    }

    private void chooseFrameMenu() {
        editor.panel()
                .dropdown(
                        Text.get("sableclevistest.route_editor.reference_frame"),
                        new String[] {
                            Text.get("sableclevistest.route_editor.parent"),
                            Text.get("sableclevistest.route_editor.host"),
                            Text.get("sableclevistest.freedom_editor.along_tangent")
                        },
                        this::chooseFrame);
    }

    private void chooseFrame(int i) {
        change(() -> replaceFrame(i));
    }

    private void replaceFrame(int i) {
        var l = editor.layer();
        editor.edit(
                editor.draft()
                        .replace(
                                editor.index(),
                                new Layer(
                                        l.id(),
                                        l.operation(),
                                        Frame.values()[i],
                                        l.axis(),
                                        l.pivot(),
                                        l.offset(),
                                        l.gain(),
                                        l.enabled())));
    }

    private void splitSegment() {
        editor.edit(
                editor.draft()
                        .withPath(editor.path().split(editor.index(), parse(input.split()) / 100)));
        editor.setField(0);
    }

    private void forkSegment() {
        editor.fork(editor.index());
    }

    private void reversePath() {
        editor.edit(editor.draft().withPath(editor.path().reverse()));
    }

    private void toggleLoop() {
        editor.edit(editor.draft().withPath(editor.path().closing(!editor.path().closed())));
    }

    private void alignHandle(boolean mirror) {
        editor.edit(
                editor.draft()
                        .withPath(editor.path().align(editor.index(), editor.field() - 1, mirror)));
    }

    private void change(Runnable action) {
        try {
            input.writeField();
            action.run();
            if (!editor.layers()) editor.panel().pickedSegment(editor.index());
            input.prepare();
            editor.panel().refreshEditor();
        } catch (IllegalArgumentException e) {
            editor.panel().refreshEditor();
            editor.panel().feedback(Text.get("sableclevistest.joint_tree.tip") + Text.error(e));
        }
    }

    private void btn(int x, int y, int w, String title, boolean enabled, Runnable action) {
        editor.panel().button(x, y, w, title, enabled, () -> change(action));
    }

    void draw(GuiGraphics g) {
        var panel = editor.panel();
        String kind;
        boolean root;
        if (editor.layers()) {
            var operation = editor.layer().operation();
            kind =
                    switch (operation) {
                        case PATH -> Text.get("sableclevistest.route_editor.path");
                        case ROTATE -> Text.get("sableclevistest.route_editor.rotation");
                        case TRANSLATE -> Text.get("sableclevistest.route_editor.offset");
                    };
            root = operation == Operation.PATH;
        } else {
            kind =
                    switch (editor.span().kind()) {
                        case LINE -> Text.get("sableclevistest.route_editor.straight_line");
                        case BEZIER -> Text.get("sableclevistest.route_editor.bezier");
                        case ARC -> Text.get("sableclevistest.route_editor.arc");
                    };
            root = false;
        }
        panel.caption(
                g, kind + " " + (editor.index() + 1) + "/" + editor.count(), 10, 84, 0xFFFFDF85);
        if (root) {
            panel.caption(
                    g,
                    Text.get("sableclevistest.route_editor.orientation_transition_s"),
                    10,
                    102,
                    0xFFDDDDDD);
            panel.caption(
                    g,
                    Text.get("sableclevistest.route_editor.join_speed_blocks_s"),
                    156,
                    102,
                    0xFFDDDDDD);
        } else
            for (int i = 0; i < 3; i++)
                panel.caption(g, input.caption(i), 10 + i * 97, 102, 0xFFDDDDDD);
        panel.caption(
                g,
                input.issue() == null
                        ? Text.get("sableclevistest.route_editor.draft")
                                + format(editor.preview().length())
                                + Text.get("sableclevistest.general.blocks")
                        : Text.get("sableclevistest.route_editor.adjust_the_draft_parameters"),
                10,
                185,
                0xFFDDDDDD);
    }
}
