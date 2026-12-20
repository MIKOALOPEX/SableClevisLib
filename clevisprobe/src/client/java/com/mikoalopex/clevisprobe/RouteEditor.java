package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.RotationLayers;
import com.mikoalopex.sableclevislib.api.geometry.Curves.Shape;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Kind;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Point;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Segment;
import com.mikoalopex.sableclevislib.api.motion.Freedoms;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan.Frame;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan.Layer;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan.Operation;

import net.minecraft.client.gui.GuiGraphics;

import org.joml.Vector3d;

import java.util.List;

/** Local, undoable definition editor. The server receives a single complete proposal on apply. */
final class RouteEditor {
    private final ProbePanel panel;
    private final RouteField input;
    private final RouteForm form;
    static final int SEGMENTS = 0, AXES = 1, LINKS = 2, BRANCHES = 3;
    private long revision;
    private MotionPlan draft;
    private RotationLayers group;
    private Joint original;
    private RailPath preview;
    private boolean layers;
    private int index, field;
    private boolean detail;
    private MotionPlan base;
    private FreedomEditor freedom;
    private int tab;
    private Shape pending;
    private int insertion;

    RouteEditor(ProbePanel panel) {
        this.panel = panel;
        input = new RouteField(this);
        form = new RouteForm(this, input);
    }

    RotationLayers previewGroup() {
        return group;
    }

    RailPath preview() {
        return preview;
    }

    int segment() {
        return detail && !layers ? index : -1;
    }

    ProbePanel panel() {
        return panel;
    }

    MotionPlan draft() {
        return draft;
    }

    boolean layers() {
        return layers;
    }

    int index() {
        return index;
    }

    int field() {
        return field;
    }

    void setIndex(int index) {
        this.index = index;
    }

    void setField(int field) {
        this.field = field;
    }

    void setPreview(RailPath preview) {
        this.preview = preview;
    }

    PathDefinition path() {
        return draft.path();
    }

    Segment span() {
        return path().segments().get(index);
    }

    Layer layer() {
        return draft.layers().get(index);
    }

    int count() {
        return layers ? draft.layers().size() : path().segments().size();
    }

    void edit(MotionPlan next) {
        if (next.freedoms().rotates()) {
            if (group != null)
                throw Text.invalid("sableclevistest.route_editor.remove_the_angle_group_first");
            if (original.canDrive(Joint.Axis.RX))
                throw Text.invalid(
                        "sableclevistest.route_editor.remove_tangent_rotation_in_independent_rotation");
        }
        if (!next.equals(draft)) draft = next;
    }

    void picked(RouteMessage.Picked point) {
        if (revision != point.revision()) {
            panel.feedback(
                    Text.get(
                            "sableclevistest.route_editor.the_original_track_changed_select_again"));
            return;
        }
        try {
            var p = new Point(point.x(), point.y(), point.z());
            if (pending == null) input.set(p);
            else {
                var kind = pending;
                pending = null;
                editShape(draft.withPath(SpatialPath.insert(path(), insertion, kind, p)));
                open(SEGMENTS, insertion);
                panel.pickedSegment(insertion);
                if (kind != Shape.LINE) field = 2;
            }
            input.prepare();
            panel.feedback(
                    Text.get("sableclevistest.route_editor.picked_takes_effect_after_applying"));
        } catch (IllegalArgumentException e) {
            panel.feedback(Text.error(e));
        }
    }

    Freedoms previewAxes() {
        return freedom != null
                ? freedom.preview()
                : draft == null ? Freedoms.NONE : draft.freedoms();
    }

    void reset(Joint j, long version) {
        revision = version;
        var table = j.path();
        if (original == null || table != original.path()) {
            boolean baked = table != null && table.plan() == null && !table.attitudes().isEmpty();
            base = table == null || baked ? null : table.editable();
        }
        original = j;
        group = j.layers();
        draft = base;
        preview = table;
        freedom = null;
        detail = false;
        field = index = 0;
        pending = null;
        input.clearIssue();
    }

    boolean editable() {
        return draft != null;
    }

    boolean angular(int i) {
        return draft.freedoms().items().get(i).angular();
    }

    void save(JointDraft target) {
        if (draft == null) return;
        if (freedom != null) {
            var next = freedom.read();
            if (!next.equals(draft.freedoms())) edit(draft.withFreedoms(next));
        } else if (detail) input.writeField();
        if (!draft.equals(base)) target.stage(RouteMessage.encode(revision, draft, group));
    }

    void open(int section, int i) {
        tab = section;
        layers = tab == LINKS;
        if (tab == AXES) {
            freedom = new FreedomEditor(panel, draft.freedoms(), i);
            return;
        }
        index = i;
        field = 0;
        detail = true;
        input.open();
    }

    void angles(JointDraft target) {
        var snapshot = new RouteAngles(draft, group);
        panel.angles(
                snapshot.actions(),
                null,
                change -> {
                    var next = snapshot.change(change);
                    target.stage(RouteMessage.encode(revision, next.plan(), next.group()));
                    reset(target.joint(), revision);
                });
    }

    enum Action {
        TOGGLE,
        UP,
        DOWN,
        DELETE,
        SWITCH,
        MOVE,
        SPIN,
        OFFSET
    }

    void act(int section, int i, Action op) {
        tab = section;
        layers = tab == LINKS;
        switch (op) {
            case TOGGLE -> toggle(i);
            case UP -> move(i, neighbor(section, i, -1));
            case DOWN -> move(i, neighbor(section, i, 1));
            case DELETE -> remove(i);
            case SWITCH -> edit(draft.selectExit(i));
            case MOVE -> addTranslation();
            case SPIN, OFFSET -> addLayer(op == Action.SPIN);
        }
    }

    int node(int i) {
        var id = draft.routes().exits().get(i).at();
        for (int k = 0; k < path().segments().size(); k++)
            if (path().segments().get(k).id().equals(id)) return k;
        return -1;
    }

    boolean isEnabled(int group, int i) {
        return switch (group) {
            case SEGMENTS -> !draft.routes().skipped().contains(path().segments().get(i).id());
            case AXES -> draft.freedoms().items().get(i).enabled();
            case LINKS -> draft.layers().get(i).enabled();
            default -> true;
        };
    }

    private boolean on(int i) {
        return isEnabled(tab, i);
    }

    boolean rootLayer(int i) {
        return draft.layers().get(i).operation() == Operation.PATH;
    }

    String row(int group, int i) {
        String title =
                switch (group) {
                    case SEGMENTS -> segmentName(path().segments().get(i).kind());
                    case LINKS ->
                            switch (draft.layers().get(i).operation()) {
                                case ROTATE ->
                                        Text.get("sableclevistest.route_editor.rotation_by_travel");
                                case TRANSLATE ->
                                        Text.get("sableclevistest.route_editor.offset_by_travel");
                                case PATH ->
                                        Text.get(
                                                "sableclevistest.route_editor.path_orientation_transition");
                            };
                    case AXES -> {
                        var item = draft.freedoms().items().get(i);
                        yield ProbeAxes.label(item.axis())
                                + " "
                                + switch (item.control()) {
                                    case FREE -> Text.get("sableclevistest.creation_motion.free");
                                    case POSITION ->
                                            Text.get("sableclevistest.freedom_editor.position");
                                    case SPEED -> Text.get("sableclevistest.freedom_editor.speed");
                                    case FOLLOW ->
                                            Text.get("sableclevistest.route_editor.follow")
                                                    + ProbeAxes.pathLabel(item.input());
                                }
                                + (item.limits() != null
                                        ? Text.get("sableclevistest.route_editor.limit")
                                        : "");
                    }
                    default -> {
                        int node = node(i);
                        yield (node < 0
                                        ? Text.get("sableclevistest.route_editor.not_attached")
                                        : Text.get("sableclevistest.route_editor.node")
                                                + (node + 1))
                                + " · "
                                + draft.routes().exits().get(i).tail().size()
                                + Text.get("sableclevistest.dynamics_editor.segments");
                    }
                };
        return (isEnabled(group, i) ? "" : "§7") + (group == AXES ? "" : (i + 1) + "  ") + title;
    }

    private static String segmentName(Kind k) {
        return switch (k) {
            case LINE -> Text.get("sableclevistest.route_editor.straight_line");
            case ARC -> Text.get("sableclevistest.route_editor.arc");
            case BEZIER -> Text.get("sableclevistest.route_editor.bezier");
        };
    }

    private void toggle(int i) {
        switch (tab) {
            case AXES -> {
                var axes = draft.freedoms();
                var toggled = axes.items().get(i).enabled(!on(i));
                edit(draft.withFreedoms(axes.replace(i, toggled)));
            }
            case LINKS -> edit(draft.replace(i, draft.layers().get(i).enabled(!on(i))));
            case SEGMENTS ->
                    edit(
                            draft.withRoutes(
                                    draft.routes().skip(path().segments().get(i).id(), on(i))));
        }
    }

    int neighbor(int section, int i, int direction) {
        int n = size(section);
        for (int k = i + direction; k >= 0 && k < n; k += direction)
            if (section != AXES || angular(i) == angular(k)) return k;
        return -1;
    }

    private void move(int from, int to) {
        edit(
                switch (tab) {
                    case AXES -> draft.withFreedoms(draft.freedoms().move(from, to));
                    case LINKS -> draft.move(from, to);
                    default -> draft.moveSegment(from, to);
                });
    }

    private void remove(int i) {
        switch (tab) {
            case BRANCHES -> edit(draft.withRoutes(draft.routes().remove(i)));
            case LINKS -> edit(draft.remove(i));
            case AXES -> edit(draft.withFreedoms(draft.freedoms().remove(i)));
            case SEGMENTS -> {
                var id = path().segments().get(i).id();
                edit(draft.withRoutes(draft.routes().skip(id, false)).withPath(path().remove(i)));
            }
        }
    }

    private void addTranslation() {
        for (var axis : List.of(Joint.Axis.TY, Joint.Axis.TZ)) {
            if (draft.freedoms().items().stream().anyMatch(a -> a.enabled() && a.axis() == axis))
                continue;
            edit(draft.withFreedoms(draft.freedoms().add(Freedoms.Item.free(axis))));
            return;
        }
        throw Text.invalid("sableclevistest.route_editor.all_independent_axes_of_this_type");
    }

    void fork(int incoming) {
        var a = path().segments().get(incoming).end().vector();
        var dir = path().segments().get(incoming + 1).end().vector().sub(a);
        if (dir.lengthSquared() < 1e-10) dir.set(1, 0, 0);
        var side = new Vector3d(dir).cross(0, 1, 0);
        if (side.lengthSquared() < 1e-10) side.set(1, 0, 0);
        var end = new Point(a.add(dir.normalize(2)).add(side.normalize(2)));
        edit(
                draft.fork(incoming, List.of(Segment.line(end)))
                        .selectExit(draft.routes().exits().size()));
        index = incoming + 1;
        field = 0;
        detail = true;
        tab = SEGMENTS;
        layers = false;
        input.branch();
    }

    int size(int group) {
        return switch (group) {
            case SEGMENTS -> path().segments().size();
            case AXES -> draft.freedoms().items().size();
            case LINKS -> draft.layers().size();
            default -> draft.routes().exits().size();
        };
    }

    void cancelPick() {
        pending = null;
    }

    void beginInsert(int at, Shape shape) {
        insertion = at;
        pending = shape;
        ProbeClient.pick(panel, revision);
    }

    void pickPoint() {
        pending = null;
        ProbeClient.pick(panel, revision);
    }

    void editShape(MotionPlan next) {
        if (next.equals(draft)) return;
        RouteMessage.encode(revision, next, group);
        var checked = next.compile();
        edit(next);
        preview = checked;
    }

    Vector3d pickStart() {
        if (draft == null) return null;
        if (pending != null) return path().from(insertion).vector();
        if (detail && !layers)
            return (field == 1 || field == 3 ? span().end() : path().from(index)).vector();
        return null;
    }

    void build() {
        if (freedom != null) {
            freedom.build(this::addRange);
            return;
        }
        if (!detail) return;
        form.build();
    }

    private void addRange(Freedoms.Item seed) {
        try {
            var axes = freedom.read();
            freedom = new FreedomEditor(panel, axes, axes.items().size(), seed);
            panel.refreshEditor();
        } catch (IllegalArgumentException e) {
            panel.feedback(Text.error(e));
        }
    }

    Layer inFrame(Layer layer, Frame frame) {
        if (!frame.capturesDirection()) return layer.inFrame(frame);
        var a = ProbeClient.pose(original.a(), 1);
        var b = ProbeClient.pose(original.b(), 1);
        if (a == null || b == null)
            throw Text.invalid("sableclevistest.angle_editor.waiting_for_load");
        return layer.inFrame(frame, original.a(), original.b(), a.frame(), b.frame());
    }

    private void addLayer(boolean spin) {
        var axis = new Point(0, 1, 0);
        Layer layer;
        if (spin) {
            double rate =
                    path().closed() && preview != null
                            ? 2 * Math.PI / new MotionPlan(path()).compile().length()
                            : Math.PI / 4;
            layer =
                    inFrame(
                            Layer.rotate(axis, Point.ZERO, rate),
                            original.a().isGround() ? Frame.BODY_B : Frame.BODY_A);
        } else layer = Layer.translate(axis, .1);
        edit(draft.add(layer));
        index = count() - 1;
        field = 0;
    }

    void draw(GuiGraphics g) {
        if (draft == null) return;
        if (freedom != null) {
            freedom.draw(g);
            return;
        }
        if (!detail) return;
        form.draw(g);
    }

    String hint() {
        if (draft == null)
            return Text.get("sableclevistest.route_editor.tab_to_open_panel_right_click");
        if (freedom != null) return freedom.hint();
        if (input.issue() != null) return input.issue();
        if (layers && layer().operation() == Operation.PATH)
            return Text.get("sableclevistest.route_editor.set_transition_and_join_speed_to");
        if (input.dimensions() && span().kind() == Kind.ARC)
            return Text.get(
                    "sableclevistest.route_editor.negative_angles_reverse_direction_360_in");
        return layers
                ? Text.get("sableclevistest.route_editor.order_is_top_to_bottom_coefficients")
                : Text.get("sableclevistest.route_editor.click_the_end_point_to_toggle");
    }
}
