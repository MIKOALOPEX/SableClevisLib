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
 * Independent motions and their linear and angular reference frames. Adding a motion opens a
 * direction. Joints.combine instead intersects existing restrictions. No solver objects are created
 * until the resulting joint is submitted.
 */
public record JointActions(
        Set<Axis> axes,
        Map<Axis, Joint.Range> limits,
        Map<Axis, Joint.Drive> drives,
        RotationLayers layers,
        AxisFrame movementFrame,
        AxisFrame rotationFrame) {
    public JointActions(
            Set<Axis> axes,
            Map<Axis, Joint.Range> limits,
            Map<Axis, Joint.Drive> drives,
            RotationLayers layers) {
        this(axes, limits, drives, layers, AxisFrame.ANCHOR, AxisFrame.AUTO);
    }

    public JointActions withMovementFrame(AxisFrame frame) {
        return new JointActions(axes, limits, drives, layers, frame, rotationFrame);
    }

    public JointActions withRotationFrame(AxisFrame frame) {
        return new JointActions(axes, limits, drives, layers, movementFrame, frame);
    }

    public JointActions(
            Set<Axis> axes, Map<Axis, Joint.Range> limits, Map<Axis, Joint.Drive> drives) {
        this(axes, limits, drives, null);
    }

    public static final JointActions NONE = new JointActions(Set.of());

    public JointActions(Set<Axis> axes) {
        this(axes, Map.of(), Map.of());
    }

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

    /** A ball joint when used by itself. No translation is opened. */
    public static JointActions freeRotation() {
        return of(RX, RY, RZ);
    }

    /** Open a rotation, optionally with a range and/or a motor. Angles are radians. */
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

    public JointActions layered(RotationLayers settings) {
        var open = EnumSet.noneOf(Axis.class);
        open.addAll(axes);
        open.add(settings.parent());
        if (settings.child() != null) open.add(settings.child());
        if (settings.third() != null) open.add(settings.third());
        return new JointActions(open, limits, drives, settings, movementFrame, rotationFrame);
    }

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

    public static JointActions of(Axis... axes) {
        return NONE.add(axes);
    }

    private static void requireRigid(Joint joint) {
        if (joint.path() != null || joint.rope() != null || joint.radial())
            throw Diagnostic.invalid(
                    "incompatible_motion",
                    "Paths, distances, springs, and ropes have their own settings");
    }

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

    public JointActions add(Axis... more) {
        var result = EnumSet.noneOf(Axis.class);
        result.addAll(axes);
        Collections.addAll(result, more);
        return new JointActions(result, limits, drives, layers, movementFrame, rotationFrame);
    }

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

    public Joint between(Anchor a, Anchor b) {
        return new Joint(
                Joint.Kind.GENERIC,
                a,
                b,
                new JointMotion(complement(axes), limits, drives, null, layers),
                JointOptions.DEFAULT.withFrames(movementFrame, rotationFrame));
    }

    /** Apply the new motions while preserving mounting, load and contact settings. */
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
