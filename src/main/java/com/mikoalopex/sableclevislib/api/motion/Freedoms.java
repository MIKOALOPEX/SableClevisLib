package com.mikoalopex.sableclevislib.api.motion;

import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.Joint.Range;
import com.mikoalopex.sableclevislib.core.Diagnostic;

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
        AxisFrame movementFrame,
        AxisFrame rotationFrame,
        boolean mergeIdentical) {
    public static final Freedoms NONE =
            new Freedoms(List.of(), AxisFrame.TANGENT, AxisFrame.AUTO, true);

    public Freedoms mergeIdentical(boolean merge) {
        return new Freedoms(items, movementFrame, rotationFrame, merge);
    }

    public Freedoms withMovementFrame(AxisFrame frame) {
        return new Freedoms(items, frame, rotationFrame, mergeIdentical);
    }

    public Freedoms withRotationFrame(AxisFrame frame) {
        return new Freedoms(items, movementFrame, frame, mergeIdentical);
    }

    public boolean preferZ() {
        boolean z = false;
        for (var item : items)
            if (item.enabled()) {
                if (item.axis() == Axis.TY) return false;
                if (item.axis() == Axis.TZ) z = true;
            }
        return z;
    }

    public boolean lateral() {
        for (var item : items) if (item.enabled() && !item.angular()) return true;
        return false;
    }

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
        Objects.requireNonNull(movementFrame);
        if (movementFrame.space() == AxisFrame.Space.AUTO)
            throw Diagnostic.invalid("auto_rotation", "Automatic axes apply to rotation only");
        Objects.requireNonNull(rotationFrame);
        items = List.copyOf(items);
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
    }

    public Freedoms withItems(List<Item> replacement) {
        return new Freedoms(replacement, movementFrame, rotationFrame, mergeIdentical);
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
        return withItems(list);
    }

    public Freedoms replace(int i, Item item) {
        var list = new ArrayList<>(items);
        list.set(i, item);
        return withItems(list);
    }

    public Freedoms remove(int i) {
        var list = new ArrayList<>(items);
        list.remove(i);
        return withItems(list);
    }

    public Freedoms move(int i, int to) {
        var list = new ArrayList<>(items);
        list.add(to, list.remove(i));
        return withItems(list);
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
