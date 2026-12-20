package com.mikoalopex.clevisprobe;

import static com.mikoalopex.clevisprobe.DecimalField.format;
import static com.mikoalopex.clevisprobe.DecimalField.parse;

import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Kind;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Point;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan.Layer;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan.Operation;

/** Owns the selected field text state and applies committed values to the route draft. */
final class RouteField {
    private final RouteEditor editor;
    private final String[] values = new String[3];
    private Point initial;
    private String issue;
    private String[] captions;
    private String name;
    private String split = "50";
    private String slew, rejoin;

    RouteField(RouteEditor editor) {
        this.editor = editor;
    }

    void clearIssue() {
        issue = null;
    }

    void open() {
        split = "50";
        slew = format(Math.toDegrees(editor.draft().slewRate()));
        rejoin = format(editor.draft().rejoinRate());
        prepare();
    }

    void branch() {
        split = "50";
    }

    void ensureTransition() {
        if (slew == null) {
            slew = format(Math.toDegrees(editor.draft().slewRate()));
            rejoin = format(editor.draft().rejoinRate());
        }
    }

    void prepare() {
        editor.setIndex(Math.clamp(editor.index(), 0, editor.count() - 1));
        editor.setField(Math.clamp(editor.field(), 0, fields() - 1));
        Point p;
        captions = new String[] {"X", "Y", "Z"};
        if (dimensions()) {
            if (editor.span().kind() == Kind.LINE) {
                name = Text.get("sableclevistest.route_editor.length");
                captions =
                        new String[] {
                            Text.get("sableclevistest.route_editor.length_blocks"), "", ""
                        };
                p =
                        new Point(
                                editor.span()
                                        .end()
                                        .vector()
                                        .distance(editor.path().from(editor.index()).vector()),
                                0,
                                0);
            } else {
                name = Text.get("sableclevistest.route_editor.size");
                captions =
                        new String[] {
                            Text.get("sableclevistest.route_editor.radius_blocks"),
                            Text.get("sableclevistest.route_editor.central_angle"),
                            ""
                        };
                var arc = editor.path().arcGeometry(editor.index());
                p = new Point(arc.radial().vector().length(), Math.toDegrees(arc.sweep()), 0);
            }
        } else if (!editor.layers()) {
            name =
                    switch (editor.field()) {
                        case 0 -> Text.get("sableclevistest.route_editor.end");
                        case 1 -> Text.get("sableclevistest.route_editor.start");
                        case 2 ->
                                editor.span().kind() == Kind.ARC
                                        ? Text.get("sableclevistest.route_editor.arc_point")
                                        : Text.get("sableclevistest.route_editor.handle_1");
                        default -> Text.get("sableclevistest.route_editor.handle_2");
                    };
            p =
                    switch (editor.field()) {
                        case 0 -> editor.span().end();
                        case 1 -> editor.path().from(editor.index());
                        case 2 -> editor.span().first();
                        default -> editor.span().second();
                    };
        } else {
            name =
                    switch (editor.field()) {
                        case 0 -> Text.get("sableclevistest.route_editor.coefficient");
                        case 1 -> Text.get("sableclevistest.route_editor.direction");
                        default -> Text.get("sableclevistest.route_editor.pivot");
                    };
            var l = editor.layer();
            if (editor.field() == 0) {
                boolean turn = l.operation() == Operation.ROTATE;
                captions =
                        new String[] {
                            turn
                                    ? Text.get("sableclevistest.route_editor.initial_angle")
                                    : Text.get("sableclevistest.route_editor.initial_offset"),
                            turn
                                    ? Text.get("sableclevistest.route_editor.block")
                                    : Text.get("sableclevistest.route_editor.blocks_block"),
                            ""
                        };
                p =
                        new Point(
                                turn ? Math.toDegrees(l.offset()) : l.offset(),
                                turn ? Math.toDegrees(l.gain()) : l.gain(),
                                0);
            } else p = editor.field() == 1 ? l.axis() : l.pivot();
        }
        initial = p;
        values[0] = format(p.x());
        values[1] = format(p.y());
        values[2] = format(p.z());
        issue = null;
        try {
            if (editor.preview() == null || editor.preview().plan() != editor.draft())
                editor.setPreview(editor.draft().compile());
        } catch (IllegalArgumentException e) {
            editor.setPreview(null);
            issue = Text.error(e);
        }
    }

    boolean dimensions() {
        return !editor.layers()
                && (editor.field() == 2 && editor.span().kind() == Kind.LINE
                        || editor.field() == 3 && editor.span().kind() == Kind.ARC);
    }

    int fields() {
        if (editor.layers()) {
            var operation = editor.layer().operation();
            if (operation == Operation.ROTATE) return 3;
            return operation == Operation.TRANSLATE ? 2 : 1;
        }
        if (editor.span().kind() == Kind.ARC) {
            try {
                editor.path().arcGeometry(editor.index());
            } catch (IllegalArgumentException e) {
                return 3;
            }
        }
        return editor.span().kind() == Kind.LINE ? 3 : 4;
    }

    void writeField() {
        if (editor.layers() && editor.layer().operation() == Operation.PATH) {
            var draft = editor.draft();
            var adjusted = draft;
            if (!format(Math.toDegrees(draft.slewRate())).equals(slew))
                adjusted = adjusted.slew(Math.toRadians(parse(slew)));
            if (!format(draft.rejoinRate()).equals(rejoin))
                adjusted = adjusted.rejoin(parse(rejoin));
            editor.edit(adjusted);
            return;
        }
        set(new Point(read(0, initial.x()), read(1, initial.y()), read(2, initial.z())));
    }

    void set(Point p) {
        if (p.equals(initial)) return;
        int index = editor.index();
        int field = editor.field();
        if (dimensions()) {
            if (editor.span().kind() == Kind.ARC)
                editor.edit(
                        editor.draft()
                                .withPath(
                                        editor.path()
                                                .resizeArc(index, p.x(), Math.toRadians(p.y()))));
            else {
                var start = editor.path().from(index);
                var dir = editor.span().end().vector().sub(start.vector());
                if (p.x() <= 0 || dir.lengthSquared() < 1e-12)
                    throw Text.invalid(
                            "sableclevistest.route_editor.enter_distinct_endpoints_and_a_positive");
                editor.edit(
                        editor.draft()
                                .withPath(
                                        editor.path()
                                                .moveNode(
                                                        index + 1,
                                                        start.shift(dir.normalize(p.x())))));
            }
        } else if (editor.layers()) {
            var l = editor.layer();
            boolean turn = l.operation() == Operation.ROTATE;
            double offset = field == 0 ? turn ? Math.toRadians(p.x()) : p.x() : l.offset();
            double gain = field == 0 ? turn ? Math.toRadians(p.y()) : p.y() : l.gain();
            editor.edit(
                    editor.draft()
                            .replace(
                                    index,
                                    new Layer(
                                            l.id(),
                                            l.operation(),
                                            l.frame(),
                                            field == 1 ? p : l.axis(),
                                            field == 2 ? p : l.pivot(),
                                            offset,
                                            gain,
                                            l.enabled(),
                                            l.captured())));
        } else {
            editor.edit(
                    editor.draft()
                            .withPath(
                                    field < 2
                                            ? editor.path().moveNode(index + 1 - field, p)
                                            : editor.path()
                                                    .replace(
                                                            index,
                                                            editor.span().handle(field - 1, p))));
        }
    }

    private double read(int i, double exact) {
        return values[i].equals(format(exact)) ? exact : parse(values[i]);
    }

    String value(int i) {
        return values[i];
    }

    void value(int i, String text) {
        values[i] = text;
    }

    String caption(int i) {
        return captions[i];
    }

    String name() {
        return name;
    }

    String issue() {
        return issue;
    }

    String split() {
        return split;
    }

    void split(String text) {
        split = text;
    }

    String slew() {
        return slew;
    }

    void slew(String text) {
        slew = text;
    }

    String rejoin() {
        return rejoin;
    }

    void rejoin(String text) {
        rejoin = text;
    }
}
