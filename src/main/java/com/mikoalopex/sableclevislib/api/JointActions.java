package com.mikoalopex.sableclevislib.api;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.RX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RY;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RZ;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TY;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TZ;

import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.motion.AxisFrame;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable independent motions and their linear and angular reference frames. Adding a motion
 * opens a direction. Joints.combine instead intersects existing restrictions. No solver objects are
 * created until the resulting joint is submitted.
 *
 * @param axes open axes, not null
 * @param limits inclusive ranges for open axes, not null
 * @param drives motors for open axes, not null
 * @param layers optional angle group, or null
 * @param movementFrame movement reference frame, not null and never AUTO
 * @param rotationFrame rotation reference frame, not null
 */
public record JointActions(
        Set<Axis> axes,
        Map<Axis, Joint.Range> limits,
        Map<Axis, Joint.Drive> drives,
        RotationLayers layers,
        AxisFrame movementFrame,
        AxisFrame rotationFrame) {
    /**
     * Create actions with the default movement frame ANCHOR and rotation frame AUTO.
     *
     * @param axes open axes, not null
     * @param limits inclusive ranges for open axes, not null
     * @param drives motors for open axes, not null
     * @param layers optional angle group, or null
     * @throws NullPointerException if axes, limits or drives is null
     * @throws IllegalArgumentException if the axes, settings, angle group or frames are invalid
     */
    public JointActions(
            Set<Axis> axes,
            Map<Axis, Joint.Range> limits,
            Map<Axis, Joint.Drive> drives,
            RotationLayers layers) {
        this(axes, limits, drives, layers, AxisFrame.ANCHOR, AxisFrame.AUTO);
    }

    /**
     * Replace the movement reference frame.
     *
     * @param frame movement reference frame, not null and not AUTO, TANGENT or LINKED
     * @return actions with the movement frame replaced
     * @throws NullPointerException if frame is null
     * @throws IllegalArgumentException if the frame is not rigid or uses AUTO
     */
    public JointActions withMovementFrame(AxisFrame frame) {
        return new JointActions(axes, limits, drives, layers, frame, rotationFrame);
    }

    /**
     * Replace the rotation reference frame.
     *
     * @param frame rotation reference frame, not null and not TANGENT or LINKED
     * @return actions with the rotation frame replaced
     * @throws NullPointerException if frame is null
     * @throws IllegalArgumentException if the frame is not rigid
     */
    public JointActions withRotationFrame(AxisFrame frame) {
        return new JointActions(axes, limits, drives, layers, movementFrame, frame);
    }

    /**
     * Create actions without an angle group and with the default reference frames.
     *
     * @param axes open axes, not null
     * @param limits inclusive ranges for open axes, not null
     * @param drives motors for open axes, not null
     * @throws NullPointerException if axes, limits or drives is null
     * @throws IllegalArgumentException if the axes or settings are invalid
     */
    public JointActions(
            Set<Axis> axes, Map<Axis, Joint.Range> limits, Map<Axis, Joint.Drive> drives) {
        this(axes, limits, drives, null);
    }

    /** Actions that open no axes and carry no limits, drives or angle group. */
    public static final JointActions NONE = new JointActions(Set.of());

    /**
     * Create actions that open the given axes with no limits, drives or angle group.
     *
     * @param axes open axes, not null and without null elements
     * @throws NullPointerException if axes is null or contains null
     */
    public JointActions(Set<Axis> axes) {
        this(axes, Map.of(), Map.of());
    }

    /**
     * Validate and create an action set.
     *
     * @param axes open axes, not null and without null elements
     * @param limits inclusive ranges for open axes, not null and without null keys or values
     * @param drives motors for open axes, not null and without null keys or values
     * @param layers optional angle group, or null
     * @param movementFrame movement reference frame, not null and never AUTO
     * @param rotationFrame rotation reference frame, not null
     * @throws NullPointerException if a required collection or frame is null or a collection
     *     contains null
     * @throws IllegalArgumentException if a frame is not rigid or movement uses AUTO, an angle
     *     group is incompatible with the open axes or limits, a setting belongs to an axis that is
     *     not open, a speed drive is not on RX, or a position target lies outside its range
     */
    public JointActions {
        if (movementFrame.space() == AxisFrame.Space.AUTO)
            throw Diagnostic.invalid("auto_rotation", "Automatic axes apply to rotation only");
        movementFrame.requireRigid();
        rotationFrame.requireRigid();
        axes = Set.copyOf(axes);
        limits = Map.copyOf(limits);
        drives = Map.copyOf(drives);
        if (layers != null) layers.validate(axes, limits);
        if (!axes.containsAll(limits.keySet()) || !axes.containsAll(drives.keySet()))
            throw Diagnostic.invalid(
                    "locked_axis_settings", "Locked axes cannot have limits or drives");
        for (var entry : drives.entrySet()) {
            var drive = entry.getValue();
            var range = limits.get(entry.getKey());
            if (drive.angularRate() != 0 && entry.getKey() != RX)
                throw Diagnostic.invalid(
                        "speed_axis", "Speed drives only support rotation around the X axis");
            if (range != null && drive.angularRate() == 0 && range.violation(drive.target()) > 0)
                throw Diagnostic.invalid("drive_target", "Drive target is outside the limit");
        }
    }

    /**
     * A ball joint when used by itself. No translation is opened.
     *
     * @return actions with RX, RY and RZ open and no limits or drives
     */
    public static JointActions freeRotation() {
        return of(RX, RY, RZ);
    }

    /**
     * Open a rotation, optionally with a range and/or a motor. Angles are radians. An existing
     * range or motor on the axis is replaced, and a null argument clears it.
     *
     * @param axis rotation axis, one of RX, RY and RZ
     * @param range optional inclusive angle range in radians, or null
     * @param drive optional motor, or null
     * @return actions with the axis open and its settings replaced
     * @throws IllegalArgumentException if axis is not a rotation axis, the angle group does not
     *     allow the open rotation axes, or the settings are invalid
     */
    public JointActions rotation(Axis axis, Joint.Range range, Joint.Drive drive) {
        if (axis != RX && axis != RY && axis != RZ)
            throw Diagnostic.invalid("rotation_axis", "Select a rotation axis");
        var open = EnumSet.of(axis);
        open.addAll(axes);
        return new JointActions(
                open,
                with(limits, axis, range),
                with(drives, axis, drive),
                layers,
                movementFrame,
                rotationFrame);
    }

    /**
     * Replace the angle group and open the axes it uses. Existing limits and drives are kept, so
     * the group must be compatible with them.
     *
     * @param settings angle group, not null
     * @return actions with the group installed
     * @throws NullPointerException if settings is null
     * @throws IllegalArgumentException if the group conflicts with existing open rotation axes or
     *     limits, or the settings are invalid
     */
    public JointActions layered(RotationLayers settings) {
        var open = EnumSet.noneOf(Axis.class);
        open.addAll(axes);
        open.add(settings.parent());
        if (settings.child() != null) open.add(settings.child());
        if (settings.third() != null) open.add(settings.third());
        return new JointActions(open, limits, drives, settings, movementFrame, rotationFrame);
    }

    /**
     * Open a rotation with an inclusive angle range and clear any motor on the axis. Angles are
     * radians.
     *
     * @param axis rotation axis, one of RX, RY and RZ
     * @param min lower angle bound in radians
     * @param max upper angle bound in radians, not less than min
     * @return actions with the axis open and its angle range replaced
     * @throws IllegalArgumentException if axis is not a rotation axis, the range is invalid, or the
     *     resulting settings are invalid
     */
    public JointActions rotation(Axis axis, double min, double max) {
        return rotation(axis, new Joint.Range(min, max), null);
    }

    private static <T> Map<Axis, T> with(Map<Axis, T> source, Axis axis, T value) {
        var result = new EnumMap<Axis, T>(Axis.class);
        result.putAll(source);
        if (value == null) result.remove(axis);
        else result.put(axis, value);
        return result;
    }

    /**
     * Create actions that open the given axes with no limits, drives or angle group.
     *
     * @param axes axes to open, not null and without null elements
     * @return actions with the axes open
     * @throws NullPointerException if axes is null or contains null
     */
    public static JointActions of(Axis... axes) {
        return NONE.add(axes);
    }

    private static void requireRigid(Joint joint) {
        if (joint.path() != null || joint.rope() != null || joint.radial())
            throw Diagnostic.invalid(
                    "incompatible_motion",
                    "Paths, distances, springs, and ropes have their own settings");
    }

    /**
     * Read editable actions from an existing rigid joint. Paths, ropes, springs and distances have
     * their own settings and are rejected. The returned actions do not carry the joint's limits or
     * drives.
     *
     * @param joint existing joint, not null
     * @return actions for the joint. FIXED yields no open axes, ROTARY yields RX with the ANCHOR
     *     rotation frame, FREE yields all six axes, and GENERIC yields the axes not locked in the
     *     request together with its angle group and reference frames
     * @throws NullPointerException if joint is null
     * @throws IllegalArgumentException if joint has a path, rope, spring or distance motion
     */
    public static JointActions from(Joint joint) {
        requireRigid(joint);
        return switch (joint.kind()) {
            case FIXED -> NONE;
            case ROTARY -> of(RX).withRotationFrame(AxisFrame.ANCHOR);
            case FREE -> new JointActions(EnumSet.allOf(Axis.class));
            case GENERIC ->
                    new JointActions(
                            complement(joint.locked()),
                            Map.of(),
                            Map.of(),
                            joint.layers(),
                            joint.movementFrame(),
                            joint.rotationChoice());
            default ->
                    throw Diagnostic.invalid(
                            "actions_read_only", "This joint's actions cannot be edited");
        };
    }

    /**
     * Open additional axes while keeping existing limits, drives, angle group and reference frames.
     *
     * @param more axes to open, not null and without null elements
     * @return actions with the axes added
     * @throws NullPointerException if more is null or contains null
     * @throws IllegalArgumentException if the resulting open axes conflict with the angle group
     */
    public JointActions add(Axis... more) {
        var result = EnumSet.noneOf(Axis.class);
        result.addAll(axes);
        Collections.addAll(result, more);
        return new JointActions(result, limits, drives, layers, movementFrame, rotationFrame);
    }

    /**
     * Close axes and discard their limits and drives while keeping all other settings. Axes that
     * are not open are ignored.
     *
     * @param removed axes to close, not null and without null elements
     * @return actions with the axes closed and their settings removed
     * @throws NullPointerException if removed is null or contains null
     * @throws IllegalArgumentException if the remaining open axes conflict with the angle group
     */
    public JointActions remove(Axis... removed) {
        var result = EnumSet.noneOf(Axis.class);
        result.addAll(axes);
        for (Axis axis : removed) result.remove(Objects.requireNonNull(axis));
        return new JointActions(
                result,
                retained(result, limits),
                retained(result, drives),
                layers,
                movementFrame,
                rotationFrame);
    }

    private static Set<Axis> complement(Set<Axis> axes) {
        var result = EnumSet.allOf(Axis.class);
        result.removeAll(axes);
        return result;
    }

    /**
     * Build a generic joint for the given anchors that opens this action set's axes and locks all
     * others. No guide is installed, and contacts are enabled with no load compensation.
     *
     * @param a first anchor, not null
     * @param b second anchor, not null
     * @return generic joint request
     * @throws IllegalArgumentException if the anchors are invalid, the resulting motion is
     *     incompatible with the angle group, or the joint settings are invalid
     */
    public Joint between(Anchor a, Anchor b) {
        return new Joint(
                Joint.Kind.GENERIC,
                a,
                b,
                new JointMotion(complement(axes), limits, drives, null, layers),
                JointOptions.DEFAULT.withFrames(movementFrame, rotationFrame));
    }

    /**
     * Apply the new motions while preserving mounting, load and contact settings. The result is
     * generic and uses this action set's reference frames. Axes that are not in this action set
     * become locked. Limits and drives of remaining open axes are kept unless this action set
     * specifies a replacement, and the joint's guide is kept. A non-null angle group replaces the
     * joint's group, and null keeps the existing group.
     *
     * @param joint existing joint, not null
     * @return generic joint request with the combined motion
     * @throws NullPointerException if joint is null
     * @throws IllegalArgumentException if joint has a path, rope, spring or distance motion, is
     *     held, has a guide and the edit locks TX or opens TY or TZ, or the combined motion is
     *     invalid
     */
    public Joint applyTo(Joint joint) {
        requireRigid(joint);
        if (joint.held())
            throw Diagnostic.invalid("paused_motion", "Resume motion before changing actions");
        if (joint.guide() != null && (!axes.contains(TX) || axes.contains(TY) || axes.contains(TZ)))
            throw Diagnostic.invalid(
                    "arrival_lock",
                    "Turn off the arrival lock and release the movement speed first");
        return new Joint(
                Joint.Kind.GENERIC,
                joint.a(),
                joint.b(),
                new JointMotion(
                        complement(axes),
                        merged(joint.limits(), limits),
                        merged(joint.drives(), drives),
                        joint.guide(),
                        layers == null ? joint.layers() : layers),
                joint.options().withFrames(movementFrame, rotationFrame));
    }

    private <T> Map<Axis, T> merged(Map<Axis, T> source, Map<Axis, T> changes) {
        var result = new EnumMap<Axis, T>(Axis.class);
        result.putAll(retained(axes, source));
        result.putAll(changes);
        return result;
    }

    private static <T> Map<Axis, T> retained(Set<Axis> axes, Map<Axis, T> source) {
        if (axes.containsAll(source.keySet())) return source;
        var result = new EnumMap<Axis, T>(Axis.class);
        result.putAll(source);
        result.keySet().retainAll(axes);
        return result;
    }
}
