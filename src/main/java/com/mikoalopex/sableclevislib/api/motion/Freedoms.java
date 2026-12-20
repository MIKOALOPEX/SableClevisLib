package com.mikoalopex.sableclevislib.api.motion;

import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.Joint.Range;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Point;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.ToDoubleFunction;

/** Independent coordinates of the follower. TX is reserved for path travel. */
public record Freedoms(
        List<Item> items,
        MotionPlan.Frame frame,
        Point x,
        Point y,
        Reference reference,
        Boolean mergeIdentical) {
    public enum Reference {
        PATH,
        BODY_A,
        BODY_B
    }

    public Freedoms(List<Item> items, MotionPlan.Frame frame, Point x, Point y) {
        this(items, frame, x, y, Reference.PATH, true);
    }

    public Freedoms mergeIdentical(boolean merge) {
        return new Freedoms(items, frame, x, y, reference, merge);
    }

    public Freedoms reference(Reference ref) {
        return new Freedoms(items, frame, x, y, ref, mergeIdentical);
    }

    public static final Freedoms NONE =
            new Freedoms(List.of(), MotionPlan.Frame.HOST, new Point(1, 0, 0), new Point(0, 1, 0));

    public enum Control {
        FREE,
        POSITION,
        SPEED,
        FOLLOW
    }

    public record Item(
            UUID id,
            Axis axis,
            Control control,
            double target,
            Range limits,
            double stiffness,
            double damping,
            double cap,
            boolean enabled,
            Axis input,
            double gain) {
        public Item(
                UUID id,
                Axis axis,
                Control control,
                double target,
                Range limits,
                double stiffness,
                double damping,
                double cap,
                boolean enabled) {
            this(id, axis, control, target, limits, stiffness, damping, cap, enabled, Axis.TX, 1);
        }

        public Item {
            if (input == null) input = Axis.TX;
            if (!Double.isFinite(gain)) throw Diagnostic.invalid("ratio", "Invalid ratio");
            Objects.requireNonNull(id);
            Objects.requireNonNull(axis);
            Objects.requireNonNull(control);
            if (axis == Axis.TX)
                throw Diagnostic.invalid(
                        "reserved_translation", "X-axis movement is reserved for path travel");
            if (!Double.isFinite(target)
                    || !Double.isFinite(stiffness + damping + cap)
                    || stiffness < 0
                    || damping < 0
                    || cap < 0
                    || ((control == Control.SPEED || control == Control.FOLLOW) && stiffness == 0))
                throw Diagnostic.invalid("drive_settings", "Invalid drive settings");
            if (limits != null
                    && control == Control.POSITION
                    && (target < limits.min() || target > limits.max()))
                throw Diagnostic.invalid("target_bounds", "Target is outside the limit");
        }

        public static Item free(Axis axis) {
            return new Item(UUID.randomUUID(), axis, Control.FREE, 0, null, 1000, 50, 0, true);
        }

        public Item enabled(boolean on) {
            return new Item(
                    id, axis, control, target, limits, stiffness, damping, cap, on, input, gain);
        }

        public Item limits(Range range) {
            return new Item(
                    id, axis, control, target, range, stiffness, damping, cap, enabled, input,
                    gain);
        }

        public Item drive(Control mode, double value) {
            return new Item(
                    id, axis, mode, value, limits, stiffness, damping, cap, enabled, input, gain);
        }

        /** Follow measured coordinates in blocks and radians, using a native position motor. */
        public Item follow(Axis source, double factor, double offset) {
            return new Item(
                    id,
                    axis,
                    Control.FOLLOW,
                    offset,
                    limits,
                    stiffness,
                    damping,
                    cap,
                    enabled,
                    source,
                    factor);
        }

        /** UUID is identity, not a control parameter. */
        public boolean sameSettings(Item other) {
            return sameDrive(other) && Objects.equals(limits, other.limits);
        }

        private boolean sameDrive(Item other) {
            return axis == other.axis
                    && control == other.control
                    && enabled == other.enabled
                    && input == other.input
                    && target == other.target
                    && stiffness == other.stiffness
                    && damping == other.damping
                    && cap == other.cap
                    && gain == other.gain;
        }

        public boolean angular() {
            return axis.ordinal() >= Axis.RX.ordinal();
        }
    }

    public Freedoms {
        if (reference == null) reference = Reference.PATH;
        if (mergeIdentical == null) mergeIdentical = true;
        items = List.copyOf(items);
        Objects.requireNonNull(frame);
        if (items.size() > 64) throw Diagnostic.invalid("layer_count", "Too many layers");
        var ids = new HashSet<UUID>();
        var axes = EnumSet.noneOf(Axis.class);
        var kept = new ArrayList<Item>();
        for (var item : items) {
            if (mergeIdentical && kept.stream().anyMatch(item::sameSettings)) continue;
            if (!ids.add(item.id))
                throw Diagnostic.invalid("duplicate_layer", "Give each layer a unique UUID");
            if (item.enabled && !axes.add(item.axis)) {
                for (var old : kept) {
                    if (!old.enabled || old.axis != item.axis || old.sameSettings(item)) continue;
                    if (!item.angular() || item.limits == null || old.limits == null)
                        throw Diagnostic.invalid(
                                "axis_conflict",
                                "Different settings on the same axis need separate rotation ranges");
                    if (!old.sameDrive(item)
                            && old.limits.min() <= item.limits.max()
                            && item.limits.min() <= old.limits.max())
                        throw Diagnostic.invalid(
                                "overlapping_drives",
                                "Drive settings conflict on overlapping ranges");
                }
            }
            kept.add(item);
        }
        items = List.copyOf(kept);
        var dependencies = new EnumMap<Axis, Axis>(Axis.class);
        for (var i : items)
            if (i.enabled && i.control == Control.FOLLOW) {
                if (i.input != Axis.TX && !axes.contains(i.input))
                    throw Diagnostic.invalid("input_axis", "Enable input axis %s first", i.input);
                dependencies.put(i.axis, i.input);
            }
        for (var key : dependencies.keySet()) {
            Axis src = key;
            for (int n = 0; src != null; n++) {
                if (n > dependencies.size())
                    throw Diagnostic.invalid("axis_cycle", "Axis links cannot form a loop");
                src = dependencies.get(src);
            }
        }
        if (x.vector().lengthSquared() < 1e-14
                || y.vector().lengthSquared() < 1e-14
                || x.vector().normalize().cross(y.vector().normalize()).lengthSquared() < 1e-12)
            throw Diagnostic.invalid(
                    "reference_axes", "Reference axes must be nonzero and not collinear");
    }

    /** Angular X is exact, Y is the in-plane reference. The resulting frame is orthonormal. */
    public Quaterniond basis() {
        var first = x.vector().normalize();
        var third = first.cross(y.vector(), new Vector3d()).normalize();
        var second = third.cross(first, new Vector3d());
        return new Quaterniond().setFromNormalized(new Matrix3d(first, second, third)).normalize();
    }

    public Freedoms orient(MotionPlan.Frame space, Point first, Point second) {
        return new Freedoms(items, space, first, second, Reference.PATH, mergeIdentical);
    }

    public Freedoms add(Item item) {
        boolean identical = items.stream().anyMatch(item::sameSettings);
        if (mergeIdentical && identical) return this;
        var list = new ArrayList<>(items);
        if (identical && items.contains(item))
            list.add(
                    new Item(
                            UUID.randomUUID(),
                            item.axis,
                            item.control,
                            item.target,
                            item.limits,
                            item.stiffness,
                            item.damping,
                            item.cap,
                            item.enabled,
                            item.input,
                            item.gain));
        else list.add(item);
        return with(list);
    }

    public Freedoms replace(int i, Item item) {
        var list = new ArrayList<>(items);
        list.set(i, item);
        return with(list);
    }

    public Freedoms remove(int i) {
        var list = new ArrayList<>(items);
        list.remove(i);
        return with(list);
    }

    public Freedoms move(int i, int to) {
        var list = new ArrayList<>(items);
        list.add(to, list.remove(i));
        return with(list);
    }

    private Freedoms with(List<Item> list) {
        return new Freedoms(list, frame, x, y, reference, mergeIdentical);
    }

    /** One native channel per enabled axis. Join touching intervals, never span a forbidden gap. */
    public List<Item> channels(ToDoubleFunction<Axis> angle) {
        var result = new ArrayList<Item>();
        for (var axis : Axis.values()) {
            var parts =
                    items.stream()
                            .filter(i -> i.enabled && i.axis == axis)
                            .sorted(
                                    Comparator.comparingDouble(
                                            i -> i.limits == null ? 0 : i.limits.min()))
                            .toList();
            if (parts.isEmpty()) continue;
            var best = parts.getFirst();
            if (parts.size() > 1 && best.limits != null) {
                double current = angle.applyAsDouble(axis);
                var run = best;
                for (int n = 1; n < parts.size(); n++) {
                    var next = parts.get(n);
                    if (next.limits.min() <= run.limits.max()) {
                        run =
                                run.limits(
                                        new Range(
                                                run.limits.min(),
                                                Math.max(run.limits.max(), next.limits.max())));
                        if (best.id.equals(run.id)) best = run;
                    } else run = next;
                    if (run.limits.violation(current) < best.limits.violation(current)) best = run;
                }
            }
            result.add(best);
        }
        return List.copyOf(result);
    }

    public boolean rotates() {
        return items.stream().anyMatch(i -> i.enabled && i.angular());
    }

    public boolean active() {
        return items.stream().anyMatch(Item::enabled);
    }
}
