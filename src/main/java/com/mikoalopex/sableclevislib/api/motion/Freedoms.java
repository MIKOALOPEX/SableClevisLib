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

/**
 * Independent coordinates of the follower. TX is reserved for path travel and cannot be listed as a
 * coordinate. Translational values use blocks and angular values use radians.
 *
 * <p>An instance is an immutable ordered list of {@link Item} entries with a movement reference
 * frame, a rotation reference frame, and a duplicate-merging policy. Enabled entries with the same
 * axis must have compatible settings. A follow link can use TX travel or another enabled axis.
 * Follow links cannot form a cycle.
 *
 * <p>Instances are immutable and safe for concurrent sharing.
 *
 * @param items ordered coordinates, copied on construction
 * @param movementFrame reference frame for transverse translation, not automatic
 * @param rotationFrame reference frame for independent rotation
 * @param mergeIdentical whether entries with equal settings are collapsed to the first entry
 */
public record Freedoms(
        List<Item> items,
        AxisFrame movementFrame,
        AxisFrame rotationFrame,
        boolean mergeIdentical) {
    /**
     * No coordinates, tangent movement frame, automatic rotation frame, and duplicate merging
     * enabled.
     */
    public static final Freedoms NONE =
            new Freedoms(List.of(), AxisFrame.TANGENT, AxisFrame.AUTO, true);

    /**
     * Returns a copy with a different duplicate-merging policy. Enabling merging discards later
     * entries with identical settings. The UUID is not part of the comparison. Disabling merging
     * keeps the current entries.
     *
     * @param merge whether entries with equal settings are collapsed to the first entry
     * @return a copy with the requested policy
     */
    public Freedoms mergeIdentical(boolean merge) {
        return new Freedoms(items, movementFrame, rotationFrame, merge);
    }

    /**
     * Returns a copy with a different movement reference frame.
     *
     * @param frame reference frame for transverse translation
     * @return a copy with the requested frame
     * @throws NullPointerException if {@code frame} is null
     * @throws IllegalArgumentException if {@code frame} uses {@link AxisFrame.Space#AUTO}
     */
    public Freedoms withMovementFrame(AxisFrame frame) {
        return new Freedoms(items, frame, rotationFrame, mergeIdentical);
    }

    /**
     * Returns a copy with a different rotation reference frame.
     *
     * @param frame reference frame for independent rotation
     * @return a copy with the requested frame
     * @throws NullPointerException if {@code frame} is null
     */
    public Freedoms withRotationFrame(AxisFrame frame) {
        return new Freedoms(items, movementFrame, frame, mergeIdentical);
    }

    /**
     * Reports whether lateral projection prefers positive Z over positive Y. This is true when at
     * least one enabled TZ entry exists and no enabled TY entry exists.
     *
     * @return {@code true} when TZ is preferred
     */
    public boolean preferZ() {
        boolean z = false;
        for (var item : items)
            if (item.enabled()) {
                if (item.axis() == Axis.TY) return false;
                if (item.axis() == Axis.TZ) z = true;
            }
        return z;
    }

    /**
     * Reports whether any enabled transverse translation exists. TX is reserved, so enabled TY and
     * TZ entries are the only translational entries.
     *
     * @return {@code true} if at least one enabled TY or TZ entry exists
     */
    public boolean lateral() {
        for (var item : items) if (item.enabled() && !item.angular()) return true;
        return false;
    }

    /** How an enabled coordinate is driven. */
    public enum Control {
        /** No motor is installed. Limits still constrain the coordinate. */
        FREE,
        /** A motor holds the coordinate at the item target. */
        POSITION,
        /**
         * A motor advances the reference at the signed target speed. Translation uses blocks per
         * second and rotation uses radians per second. Stiffness must be positive. Limits clamp the
         * moving reference.
         */
        SPEED,
        /**
         * A motor follows the measured input coordinate with target plus gain times the input.
         * Translation uses blocks and rotation uses radians. Stiffness must be positive. Limits
         * clamp the result.
         */
        FOLLOW
    }

    /**
     * One independent coordinate with its controller, limits, motor gains, and optional follow
     * link. Translation uses blocks and rotation uses radians.
     *
     * @param id item identity, never null
     * @param axis coordinate axis, never {@link Axis#TX}
     * @param control drive mode, never null
     * @param target POSITION position, SPEED signed rate, or FOLLOW offset, expressed in blocks for
     *     translation and radians for rotation, with SPEED rates per second
     * @param limits inclusive limits in matching coordinate units, or {@code null} for no limits
     * @param stiffness non-negative motor stiffness, positive for SPEED and FOLLOW
     * @param damping non-negative motor damping
     * @param cap non-negative motor effort cap, zero means uncapped
     * @param enabled whether the coordinate is active
     * @param input source axis for {@link Control#FOLLOW}, {@code null} becomes {@link Axis#TX},
     *     and TX uses path travel
     * @param gain finite multiplier for {@link Control#FOLLOW}
     */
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
        /**
         * Creates a coordinate with the default follow input {@link Axis#TX} and gain {@code 1}.
         *
         * @param id item identity
         * @param axis coordinate axis
         * @param control drive mode
         * @param target position, speed, or offset for the control
         * @param limits inclusive limits or {@code null} for no limits
         * @param stiffness non-negative motor stiffness
         * @param damping non-negative motor damping
         * @param cap non-negative motor effort cap
         * @param enabled whether the coordinate is active
         * @throws NullPointerException if {@code id}, {@code axis}, or {@code control} is null
         * @throws IllegalArgumentException if the coordinate settings are invalid
         */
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

        /**
         * Validates the coordinate and normalizes a null follow input to {@link Axis#TX}.
         *
         * @param id item identity
         * @param axis coordinate axis
         * @param control drive mode
         * @param target position, speed, or offset for the control
         * @param limits inclusive limits or {@code null} for no limits
         * @param stiffness non-negative motor stiffness
         * @param damping non-negative motor damping
         * @param cap non-negative motor effort cap
         * @param enabled whether the coordinate is active
         * @param input source axis for {@link Control#FOLLOW}, {@code null} becomes {@link
         *     Axis#TX}, and TX uses path travel
         * @param gain finite multiplier for {@link Control#FOLLOW}
         * @throws NullPointerException if {@code id}, {@code axis}, or {@code control} is null
         * @throws IllegalArgumentException if {@code axis} is TX, {@code target} or {@code gain} is
         *     not finite, stiffness, damping, or cap is negative, their sum is not finite, SPEED or
         *     FOLLOW has zero stiffness, or a POSITION target lies outside non-null limits
         */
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

        /**
         * Creates an enabled free coordinate with a random UUID. The defaults are target zero,
         * stiffness {@code 1000}, damping {@code 50}, cap zero, no limits, and follow input {@link
         * Axis#TX} with gain {@code 1}.
         *
         * @param axis coordinate axis, not TX
         * @return a new free item
         * @throws NullPointerException if {@code axis} is null
         * @throws IllegalArgumentException if {@code axis} is TX
         */
        public static Item free(Axis axis) {
            return new Item(UUID.randomUUID(), axis, Control.FREE, 0, null, 1000, 50, 0, true);
        }

        /**
         * Returns a copy with a different enabled flag. All settings and the UUID are preserved.
         *
         * @param on whether the coordinate is active
         * @return a validated copy with the requested flag
         */
        public Item enabled(boolean on) {
            return new Item(
                    id, axis, control, target, limits, stiffness, damping, cap, on, input, gain);
        }

        /**
         * Returns a copy with different coordinate limits. A null range removes limits.
         *
         * @param range inclusive limits in blocks or radians, or {@code null} for unlimited
         * @return a validated copy with the requested limits
         * @throws IllegalArgumentException if the control is POSITION and the target lies outside
         *     the new limits
         */
        public Item limits(Range range) {
            return new Item(
                    id, axis, control, target, range, stiffness, damping, cap, enabled, input,
                    gain);
        }

        /**
         * Returns a copy with a different control mode and target. Input and gain are preserved.
         *
         * @param mode drive mode
         * @param value position, speed, or offset for the mode
         * @return a validated copy with the requested drive
         * @throws NullPointerException if {@code mode} is null
         * @throws IllegalArgumentException if the settings are invalid for the mode
         */
        public Item drive(Control mode, double value) {
            return new Item(
                    id, axis, mode, value, limits, stiffness, damping, cap, enabled, input, gain);
        }

        /**
         * Follow measured coordinates in blocks and radians, using a native position motor. The
         * copy stores {@code offset} as its target, {@code source} as its input, and {@code factor}
         * as its gain. Limits, motor gains, cap, enabled state, axis, and UUID are preserved. When
         * the item is enabled, any input other than TX must also be enabled. The containing {@link
         * Freedoms} rejects cyclic dependencies.
         *
         * @param source measured coordinate axis, {@code null} becomes {@link Axis#TX}, and TX uses
         *     path travel
         * @param factor finite multiplier applied to the measured source coordinate
         * @param offset value when the measured source coordinate is zero
         * @return a validated copy configured for {@link Control#FOLLOW}
         * @throws IllegalArgumentException if {@code factor} is not finite or stiffness is zero
         */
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

        /**
         * UUID is identity, not a control parameter. The comparison covers the axis, control,
         * enabled state, target, limits, motor gains, cap, input, and gain.
         *
         * @param other item to compare
         * @return {@code true} if every setting other than the UUID is equal
         * @throws NullPointerException if {@code other} is null
         */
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

        /**
         * Reports whether the coordinate is angular.
         *
         * @return {@code true} for RX, RY, and RZ
         */
        public boolean angular() {
            return axis.ordinal() >= Axis.RX.ordinal();
        }
    }

    /**
     * Copies and validates the coordinates and frames. When merging is enabled, later entries with
     * identical settings are discarded.
     *
     * @param items coordinate entries, at most 64
     * @param movementFrame reference frame for transverse translation
     * @param rotationFrame reference frame for independent rotation
     * @param mergeIdentical whether equal entries are merged
     * @throws NullPointerException if either frame, the list, or an entry is null
     * @throws IllegalArgumentException if {@code movementFrame} is automatic, the list has more
     *     than 64 entries, a remaining entry repeats a UUID, enabled axis settings conflict, a
     *     non-TX follow input is not enabled, or follow links form a cycle
     */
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

    /**
     * Returns a validated copy with a replacement coordinate list. Frames and the merge policy are
     * preserved.
     *
     * @param replacement coordinate entries
     * @return a validated copy with the replacement entries
     * @throws NullPointerException if {@code replacement} or an entry is null
     * @throws IllegalArgumentException if the new entries violate coordinate rules
     */
    public Freedoms withItems(List<Item> replacement) {
        return new Freedoms(replacement, movementFrame, rotationFrame, mergeIdentical);
    }

    /**
     * Adds a coordinate and returns a validated copy. When merging is enabled and an entry with
     * equal settings exists, this instance is returned. When the exact entry is already present and
     * merging is disabled, a copy with a new UUID is added. Otherwise the supplied entry is added.
     *
     * @param item coordinate to add
     * @return this instance or a copy containing the entry
     * @throws NullPointerException if {@code item} is null
     * @throws IllegalArgumentException if the resulting coordinates are invalid
     */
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

    /**
     * Replaces the coordinate at an index and returns a validated copy.
     *
     * @param i zero-based index
     * @param item replacement coordinate
     * @return a validated copy with the replacement
     * @throws IndexOutOfBoundsException if {@code i} is out of range
     * @throws NullPointerException if {@code item} is null
     * @throws IllegalArgumentException if the resulting coordinates are invalid
     */
    public Freedoms replace(int i, Item item) {
        var list = new ArrayList<>(items);
        list.set(i, item);
        return withItems(list);
    }

    /**
     * Removes the coordinate at an index and returns a validated copy. Removing an enabled follow
     * input can make the remaining entries invalid.
     *
     * @param i zero-based index
     * @return a validated copy without that entry
     * @throws IndexOutOfBoundsException if {@code i} is out of range
     * @throws IllegalArgumentException if the remaining coordinates are invalid
     */
    public Freedoms remove(int i) {
        var list = new ArrayList<>(items);
        list.remove(i);
        return withItems(list);
    }

    /**
     * Moves an entry within the ordered list and returns a validated copy. The destination index is
     * interpreted after the source entry is removed.
     *
     * @param i zero-based source index
     * @param to zero-based destination index in the list after removal
     * @return a validated copy with the new order
     * @throws IndexOutOfBoundsException if either index is out of range
     */
    public Freedoms move(int i, int to) {
        var list = new ArrayList<>(items);
        list.add(to, list.remove(i));
        return withItems(list);
    }

    /**
     * One native channel per enabled axis. Join touching intervals, never span a forbidden gap.
     * Entries are sorted by lower limit, and overlapping or touching bounded ranges merge into a
     * run. When several runs exist, the run with the least limit violation for the supplied angle
     * is selected. An unbounded entry is returned without merging.
     *
     * <p>The returned items follow axis declaration order and contain at most one entry per enabled
     * axis. A merged run produces a copy with limits that cover the full run. The returned list is
     * immutable.
     *
     * @param angle supplies the current measured coordinate in blocks or radians for an axis that
     *     has several enabled entries with limits
     * @return one selected item per enabled axis in axis declaration order
     * @throws NullPointerException if {@code angle} is null and an axis requires it
     */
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

    /**
     * Reports whether any enabled coordinate is angular.
     *
     * @return {@code true} if an enabled RX, RY, or RZ entry exists
     */
    public boolean rotates() {
        return items.stream().anyMatch(i -> i.enabled && i.angular());
    }

    /**
     * Reports whether any coordinate is enabled.
     *
     * @return {@code true} if any entry is enabled
     */
    public boolean active() {
        return items.stream().anyMatch(Item::enabled);
    }
}
