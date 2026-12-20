package com.mikoalopex.clevisprobe;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.RX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RY;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RZ;

import com.mikoalopex.sableclevislib.api.AngleArc;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.JointActions;
import com.mikoalopex.sableclevislib.api.RotationLayers;
import com.mikoalopex.sableclevislib.api.RotationLayers.Band;
import com.mikoalopex.sableclevislib.api.RotationLayers.Overlap;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The tree and dial edit the same rows. Only a complete, validated draft goes over the wire. */
final class AngleDraft {
    static final class Row {
        final Row parent;
        final int depth;
        final ArrayList<Row> children = new ArrayList<>();
        final String[] values = new String[2];
        Overlap overlap = Overlap.REJECT;
        boolean expanded = true;

        Row(Row parent, AngleArc range) {
            this.parent = parent;
            depth = parent == null ? -1 : parent.depth + 1;
            if (range != null) set(range);
        }

        Row add(AngleArc range) {
            var row = new Row(this, range);
            children.add(row);
            return row;
        }

        void set(AngleArc arc) {
            values[0] = DecimalField.degrees(arc.start());
            values[1] = DecimalField.degrees(arc.end());
        }

        AngleArc arc() {
            return AngleArc.degrees(DecimalField.parse(values[0]), DecimalField.parse(values[1]));
        }

        void visible(List<Row> list) {
            if (parent != null) list.add(this);
            if (expanded) for (var child : children) child.visible(list);
        }

        int depthBelow() {
            int result = depth;
            for (var child : children) result = Math.max(result, child.depthBelow());
            return result;
        }
    }

    final Row root = new Row(null, null);
    final Axis[] order = {RX, RZ, RY};
    Row selected;

    private final Map<Axis, Joint.Range> initial;

    AngleChange change() {
        if (root.children.size() == 1) {
            var first = root.children.getFirst();
            if (first.children.isEmpty() && !first.arc().wraps())
                return new AngleChange(order[0], first.arc(), null);
        }
        return new AngleChange(null, null, compile());
    }

    static AngleDraft open(JointActions actions, Joint live, Axis preferred) {
        return new AngleDraft(actions, live, preferred);
    }

    void sequence(Axis first, Axis second) {
        if (first == second || first.ordinal() < 3 || second.ordinal() < 3)
            throw Text.invalid("sableclevistest.angle_draft.choose_a_different_rotation_axis");
        boolean single = root.depthBelow() == 0;
        var child = single ? initialArc(second, AngleArc.degrees(0, 45)) : null;
        axis(0, first);
        axis(1, second);
        if (single) {
            selected.expanded = true;
            selected = selected.add(child);
        }
    }

    AngleDraft(JointActions actions, Joint live) {
        this(actions, live, null);
    }

    private AngleDraft(JointActions actions, Joint live, Axis preferred) {
        initial = live == null ? actions.limits() : live.limits();
        var layers = actions.layers();
        if (layers != null) {
            axis(0, layers.parent());
            if (layers.child() != null) axis(1, layers.child());
            load(root, layers);
        } else {
            Axis chosen =
                    preferred != null && preferred.ordinal() >= 3
                            ? preferred
                            : List.of(RX, RY, RZ).stream()
                                    .filter(actions.axes()::contains)
                                    .findFirst()
                                    .orElse(RX);
            axis(0, chosen);
            root.add(initialArc(chosen, AngleArc.FULL));
        }
        selected = root.children.getFirst();
    }

    private AngleArc initialArc(Axis axis, AngleArc fallback) {
        var range = initial.get(axis);
        if (range == null) return fallback;
        if (range.min() < -Math.PI || range.max() > Math.PI)
            throw Text.invalid("sableclevistest.angle_draft.the_current_range_exceeds_180_adjust");
        return new AngleArc(range.min(), range.max());
    }

    private static void load(Row into, RotationLayers layers) {
        into.overlap = layers.overlap();
        for (var band : layers.bands()) {
            var row = into.add(band.when());
            if (band.nested() != null) load(row, band.nested());
            else if (band.allow() != null) row.add(band.allow());
        }
    }

    void mainAxis(Axis next) {
        if (root.depthBelow() != 0)
            throw Text.invalid("sableclevistest.angle_draft.select_a_whole_group_order");
        axis(0, next);
    }

    private void axis(int depth, Axis next) {
        for (int i = 0; i < order.length; i++)
            if (order[i] == next) {
                order[i] = order[depth];
                order[depth] = next;
                return;
            }
    }

    void addChild() {
        if (selected.depth == 2) return;
        selected.expanded = true;
        selected =
                selected.children.isEmpty()
                        ? selected.add(
                                initialArc(order[selected.depth + 1], AngleArc.degrees(0, 45)))
                        : selected.children.getFirst();
    }

    void split() {
        var rows = selected.parent.children;
        if (rows.size() >= 16)
            throw Text.invalid("sableclevistest.angle_draft.up_to_16_segments_per_group");
        var old = selected.arc();
        if (old.width() < 1e-6)
            throw Text.invalid("sableclevistest.angle_draft.first_pull_the_two_endpoints_apart");
        double middle = old.center();
        var next = new Row(selected.parent, new AngleArc(middle, old.end()));
        copyChildren(selected, next);
        selected.set(new AngleArc(old.start(), middle));
        rows.add(rows.indexOf(selected) + 1, next);
        selected = next;
    }

    private static void copyChildren(Row source, Row target) {
        target.overlap = source.overlap;
        for (var child : source.children) copyChildren(child, target.add(child.arc()));
    }

    void remove() {
        var parent = selected.parent;
        if (parent == root && parent.children.size() == 1) return;
        int i = parent.children.indexOf(selected);
        parent.children.remove(i);
        selected =
                parent.children.isEmpty()
                        ? parent
                        : parent.children.get(Math.min(i, parent.children.size() - 1));
    }

    RotationLayers compile() {
        return compile(root, 0);
    }

    private RotationLayers compile(Row group, int depth) {
        boolean nested = group.children.stream().anyMatch(row -> !row.children.isEmpty());
        var result = new ArrayList<Band>();
        for (var row : group.children) {
            var arc = row.arc();
            if (row.children.size() > 1
                    || row.children.size() == 1 && !row.children.getFirst().children.isEmpty()) {
                result.add(Band.branch(arc, compile(row, depth + 1)));
            } else {
                var limit = row.children.isEmpty() ? null : row.children.getFirst().arc();
                result.add(new Band(arc, limit));
            }
        }
        return new RotationLayers(
                order[depth], nested ? order[depth + 1] : null, result, group.overlap);
    }

    record Endpoint(Row row, int side) {}

    List<Endpoint> tied(int side, boolean separate) {
        var stops = new ArrayList<Endpoint>();
        stops.add(new Endpoint(selected, side));
        if (separate) return stops;
        double value = DecimalField.parse(selected.values[side]);
        for (var row : selected.parent.children)
            if (row != selected) {
                double other = DecimalField.parse(row.values[1 - side]);
                if (Math.abs(Math.IEEEremainder(value - other, 360)) < 1e-6)
                    stops.add(new Endpoint(row, 1 - side));
            }
        return stops;
    }
}
