package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.api.motion.AxisFrame;
import com.mikoalopex.sableclevislib.api.motion.Freedoms;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Immutable request. Linear positions use blocks, angular positions use radians. */
public record Joint(Kind kind, Anchor a, Anchor b, JointMotion motion, JointOptions options) {
    /**
     * Paths allocate the selected rotations together. Removing their group restores angular locks.
     */
    public Joint withLayers(RotationLayers next) {
        if (path() != null && (next != null || layers() != null)) {
            if (layers() == null && !locked().contains(Axis.RX))
                throw Diagnostic.invalid("tangent_rotation", "Remove path-tangent rotation first");
            var locks = EnumSet.copyOf(locked());
            for (var axis : EnumSet.of(Axis.RX, Axis.RY, Axis.RZ)) {
                if (next != null && next.uses(axis)) locks.remove(axis);
                else {
                    if (drives().containsKey(axis))
                        throw Diagnostic.invalid(
                                "disable_drive", "First disable the drive on %s", axis);
                    locks.add(axis);
                }
            }
            return withMotion(new JointMotion(locks, limits(), drives(), guide(), next));
        }
        return withMotion(new JointMotion(locked(), limits(), drives(), guide(), next));
    }

    /** Replace the original pick history without moving either solver frame. */
    public Joint mounted(Mount original) {
        return withOptions(
                options.settings(contacts(), load(), rope(), Objects.requireNonNull(original)));
    }

    public enum Kind {
        FIXED,
        ROTARY,
        FREE,
        GENERIC,
        SPRING,
        ROPE,
        DISTANCE
    }

    public enum Axis {
        TX,
        TY,
        TZ,
        RX,
        RY,
        RZ
    }

    /** Optional controller. Travel is signed TX on a slider and arc length on a path. */
    public record Guide(
            RailPath path,
            Double held,
            double rate,
            boolean autoLock,
            double releaseDistance,
            Double entry) {
        public Guide {
            if (entry != null
                    && (path == null
                            || held != null
                            || !Double.isFinite(entry)
                            || entry < 0
                            || entry > path.length()))
                throw Diagnostic.invalid(
                        "entry_path",
                        "Entry point must be on the path and cannot be combined with a position hold");
            if (!Double.isFinite(releaseDistance)
                    || releaseDistance < 0
                    || (path == null && releaseDistance != 0))
                throw Diagnostic.invalid("release_distance", "Invalid path release distance");
            if (!Double.isFinite(rate) || (held != null && !Double.isFinite(held)))
                throw Diagnostic.invalid("guide_settings", "Invalid guide settings");
        }
    }

    /** Replace the policy for all or a subset of driven axes. */
    public Joint load(LoadPolicy policy) {
        return withOptions(
                options.settings(contacts(), Objects.requireNonNull(policy), rope(), mount()));
    }

    public Joint rope(RopeSpec spec) {
        return withOptions(
                options.settings(contacts(), load(), Objects.requireNonNull(spec), mount()));
    }

    public Joint reel(double length, double speed) {
        if (rope() == null) throw Diagnostic.state("rope_required", "This constraint has no rope");
        return rope(rope().reel(length, speed));
    }

    public record Range(double min, double max) {
        public Range {
            if (!Double.isFinite(min) || !Double.isFinite(max) || min > max)
                throw Diagnostic.invalid("range", "Invalid range");
        }

        public double violation(double value) {
            return Math.max(0, Math.max(min - value, value - max));
        }
    }

    /** A zero cap means uncapped. Zero stiffness permits passive damping. */
    public record Drive(
            double target, double stiffness, double damping, double cap, double angularRate) {
        public Drive(double target, double stiffness, double damping, double cap) {
            this(target, stiffness, damping, cap, 0);
        }

        public static Drive spin(
                double radiansPerSecond, double stiffness, double damping, double cap) {
            return new Drive(0, stiffness, damping, cap, radiansPerSecond);
        }

        public Drive {
            if (!Double.isFinite(angularRate)
                    || (angularRate != 0 && stiffness <= 0)
                    || !Double.isFinite(target)
                    || !Double.isFinite(stiffness + damping + cap)
                    || stiffness < 0
                    || damping < 0
                    || cap < 0) throw Diagnostic.invalid("drive", "Invalid drive");
        }
    }

    public Joint {
        Diagnostic.require(kind, "joint_kind", "Missing joint kind");
        Diagnostic.require(a, "first_anchor", "Missing first anchor");
        Diagnostic.require(b, "second_anchor", "Missing second anchor");
        Objects.requireNonNull(options);
        Objects.requireNonNull(motion);
        if (options.mount() != null) options.mount().validate(a, b);
        if ((kind == Kind.ROPE) != (options.rope() != null))
            throw Diagnostic.invalid("rope_definition", "Missing or unexpected rope");
        if (kind == Kind.ROPE && (options.load().enabled() || !options.contacts()))
            throw Diagnostic.invalid(
                    "rope_motor",
                    "Native ropes do not support motor gain or turning off collisions");
        if (!a.dimension().equals(b.dimension()) || Objects.equals(a.body(), b.body()))
            throw Diagnostic.invalid("body_selection", "Select different bodies in one dimension");
        if ((options.movement() != null || options.rotation() != null)
                && (kind != Kind.GENERIC
                        || motion.guide() != null && motion.guide().path() != null))
            throw Diagnostic.invalid(
                    "frame_kind", "Only editable motion supports separate reference axes");
        motion.validate(kind, b.isGround(), options.load().enabled());
    }

    public Set<Axis> locked() {
        return motion.locked();
    }

    public Map<Axis, Range> limits() {
        return motion.limits();
    }

    public Map<Axis, Drive> drives() {
        return motion.drives();
    }

    public Guide guide() {
        return motion.guide();
    }

    public RotationLayers layers() {
        return motion.layers();
    }

    public boolean contacts() {
        return options.contacts();
    }

    public LoadPolicy load() {
        return options.load();
    }

    public RopeSpec rope() {
        return options.rope();
    }

    public Mount mount() {
        return options.mount();
    }

    private Joint withMotion(JointMotion replacement) {
        return new Joint(kind, a, b, replacement, options);
    }

    private Joint withOptions(JointOptions replacement) {
        return new Joint(kind, a, b, motion, replacement);
    }

    static boolean supportsMotor(Kind kind, Axis axis) {
        return switch (kind) {
            case FIXED, ROPE, DISTANCE -> false;
            case SPRING -> axis == Axis.TX;
            case ROTARY -> axis == Axis.RX;
            case FREE, GENERIC -> true;
        };
    }

    /** Checks this request's motor configuration, independent of other joints on either body. */
    public boolean canDrive(Axis axis) {
        return supportsMotor(kind, Objects.requireNonNull(axis)) && !locked().contains(axis);
    }

    static Joint of(Kind kind, Anchor a, Anchor b) {
        return new Joint(kind, a, b, JointMotion.FREE, JointOptions.DEFAULT);
    }

    public Joint locks(Set<Axis> axes) {
        return withMotion(new JointMotion(axes, limits(), drives(), guide(), layers()));
    }

    public Joint contacts(boolean enabled) {
        return withOptions(options.settings(enabled, load(), rope(), mount()));
    }

    /** Spring and distance both follow the line between two independent attachment points. */
    public boolean radial() {
        return kind == Kind.SPRING || kind == Kind.DISTANCE;
    }

    public Range distanceRange() {
        if (kind != Kind.DISTANCE)
            throw Diagnostic.invalid("distance_required", "Select a two-point distance constraint");
        return limits().get(Axis.TX);
    }

    public Joint withDistance(double min, double max) {
        if (kind != Kind.DISTANCE)
            throw Diagnostic.invalid("distance_required", "Select a two-point distance constraint");
        if (min > max)
            throw Diagnostic.invalid(
                    "distance_order", "Minimum distance cannot exceed maximum distance");
        return limit(Axis.TX, min, max);
    }

    public Joint limit(Axis axis, double min, double max) {
        return withMotion(
                new JointMotion(
                        locked(),
                        edit(limits(), axis, new Range(min, max)),
                        drives(),
                        guide(),
                        layers()));
    }

    public Joint unlimited(Axis axis) {
        return withMotion(
                new JointMotion(locked(), edit(limits(), axis, null), drives(), guide(), layers()));
    }

    public Joint drive(Axis axis, Drive drive) {
        // A native free joint has no independent reference axes for a motor.
        if (kind == Kind.FREE) return JointActions.from(this).applyTo(this).drive(axis, drive);
        if (axis == Axis.TX
                && held()
                && guide().autoLock
                && guide().rate == 0
                && Objects.requireNonNull(drive).equals(drives().get(axis))) return this;
        return withMotion(
                new JointMotion(
                        locked(),
                        limits(),
                        edit(drives(), axis, Objects.requireNonNull(drive)),
                        reset(axis),
                        layers()));
    }

    public Joint release(Axis axis) {
        return withMotion(
                new JointMotion(
                        locked(), limits(), edit(drives(), axis, null), reset(axis), layers()));
    }

    public RailPath path() {
        return guide() == null ? null : guide().path;
    }

    public Freedoms freedoms() {
        return path() == null ? Freedoms.NONE : path().settings().freedoms();
    }

    /** Paths keep their reference choices alongside the editable follower coordinates. */
    public AxisFrame movementFrame() {
        return path() == null
                ? Objects.requireNonNullElse(options.movement(), AxisFrame.ANCHOR)
                : freedoms().movementFrame();
    }

    /**
     * Measure displacement in the selected axes. Path geometry always stays in host coordinates.
     */
    public Vector3d movementCoordinates(Anchor.Pose first, Anchor.Pose second) {
        var displacement =
                first.frame().transformInverse(new Vector3d(second.point()).sub(first.point()));
        if (path() != null || options.movement() == null) return displacement;
        var basis = new Quaterniond();
        var measured = new Quaterniond(first.frame()).conjugate().mul(second.frame());
        movementFrame().resolve(a, b, first.frame(), measured, null, null, basis);
        return basis.transformInverse(displacement);
    }

    public AxisFrame rotationFrame() {
        return rotationChoice().forBase(a);
    }

    public AxisFrame rotationChoice() {
        if (path() != null)
            return layers() == null && canDrive(Axis.RX)
                    ? AxisFrame.TANGENT
                    : freedoms().rotationFrame();
        if (kind == Kind.ROTARY) return AxisFrame.ANCHOR;
        return Objects.requireNonNullElse(options.rotation(), AxisFrame.AUTO);
    }

    public Joint withMovementFrame(AxisFrame frame) {
        Objects.requireNonNull(frame);
        if (path() != null) return withFreedoms(freedoms().withMovementFrame(frame));
        return withFrames(frame, rotationChoice());
    }

    public Joint withRotationFrame(AxisFrame frame) {
        Objects.requireNonNull(frame);
        if (path() != null) {
            if (layers() == null && canDrive(Axis.RX))
                throw Diagnostic.invalid("tangent_rotation", "Remove path-tangent rotation first");
            return withFreedoms(freedoms().withRotationFrame(frame));
        }
        return withFrames(movementFrame(), frame);
    }

    private Joint withFrames(AxisFrame movement, AxisFrame rotation) {
        if (radial() || rope() != null)
            throw Diagnostic.invalid(
                    "frame_kind", "Only editable motion supports separate reference axes");
        if (movement.equals(movementFrame()) && rotation.equals(rotationChoice())) return this;
        if (kind != Kind.GENERIC)
            return JointActions.from(this)
                    .withMovementFrame(movement)
                    .withRotationFrame(rotation)
                    .applyTo(this);
        return withOptions(options.withFrames(movement, rotation));
    }

    public boolean held() {
        return guide() != null && guide().held != null;
    }

    private Guide reset(Axis axis) {
        return axis != Axis.TX || guide() == null ? guide() : settings(null, 0, guide().autoLock);
    }

    private Guide settings(Double held, double rate, boolean autoLock) {
        return path() == null && held == null && rate == 0 && !autoLock
                ? null
                : new Guide(
                        path(),
                        held,
                        rate,
                        autoLock,
                        guide() == null ? 0 : guide().releaseDistance,
                        held == null && guide() != null ? guide().entry : null);
    }

    private Joint control(Guide settings) {
        return withMotion(new JointMotion(locked(), limits(), drives(), settings, layers()));
    }

    /** Capture a measured position. The prior motor and limits remain available on resume. */
    public Joint hold(double position) {
        if (!Double.isFinite(position)) throw Diagnostic.invalid("travel", "Invalid travel");
        if (path() != null) position = path().normalize(position);
        var limit = limits().get(Axis.TX);
        if (limit != null) position = Math.clamp(position, limit.min, limit.max);
        return control(
                settings(
                        position,
                        guide() == null ? 0 : guide().rate,
                        guide() != null && guide().autoLock));
    }

    /** Keep the identities, motor settings and contacts while changing the geometric definition. */
    public Joint reshape(RailPath replacement) {
        if (path() == null) throw Diagnostic.invalid("missing_path", "No path");
        Objects.requireNonNull(replacement);
        if (held() && !replacement.closed() && guide().held > replacement.length())
            throw Diagnostic.invalid("held_point", "Held point outside new path");
        Drive motor = drives().get(Axis.TX);
        if (motor != null
                && guide().rate == 0
                && !replacement.closed()
                && (motor.target < 0 || motor.target > replacement.length()))
            throw Diagnostic.invalid(
                    "original_target",
                    "The original target is outside the new path. Adjust the target first");
        return control(
                new Guide(
                        replacement,
                        guide().held,
                        guide().rate,
                        guide().autoLock,
                        guide().releaseDistance,
                        guide().entry));
    }

    /** Exceeding this distance in blocks removes the joint without retry. Zero disables release. */
    public Joint releaseDistance(double blocks) {
        if (path() == null)
            throw Diagnostic.invalid("release_path", "Release distance requires a path");
        return control(
                new Guide(
                        path(),
                        guide().held,
                        guide().rate,
                        guide().autoLock,
                        blocks,
                        guide().entry));
    }

    /** One-shot capture in blocks along the compiled route. Clevis consumes it after arrival. */
    public Joint enterAt(double distance) {
        if (path() == null) throw Diagnostic.invalid("path_required", "A path is required");
        return control(
                new Guide(
                        path(),
                        null,
                        guide().rate,
                        guide().autoLock,
                        guide().releaseDistance,
                        distance));
    }

    public Joint enterAtFraction(double fraction) {
        if (path() == null || !(fraction >= 0 && fraction <= 1))
            throw Diagnostic.invalid("path_fraction", "Invalid path fraction");
        return enterAt(path().length() * fraction);
    }

    public Joint enterAtSegment(int index, double fraction) {
        if (path() == null || path().plan() == null)
            throw Diagnostic.invalid("segmented_path_required", "A segmented path is required");
        return enterAt(path().plan().distanceAt(index, fraction));
    }

    public Joint nearestEntry() {
        return guide() == null || guide().entry == null
                ? this
                : control(
                        new Guide(
                                path(),
                                null,
                                guide().rate,
                                guide().autoLock,
                                guide().releaseDistance,
                                null));
    }

    public boolean entering() {
        return guide() != null && guide().entry != null;
    }

    public Joint withFreedoms(Freedoms axes) {
        if (path() == null) throw Diagnostic.invalid("missing_path", "No path");
        return reshape(path().withFreedoms(axes));
    }

    /** Free twist around the instantaneous tangent, independent of travel. */
    public Joint twist(boolean enabled) {
        if (path() == null) throw Diagnostic.invalid("missing_path", "No path");
        if (layers() != null)
            throw Diagnostic.invalid("rotation_editor", "Adjust rotation axes in the angle group");
        var axes = EnumSet.copyOf(locked());
        if (enabled) {
            axes.remove(Axis.RX);
            return locks(axes);
        }
        axes.add(Axis.RX);
        return release(Axis.RX).unlimited(Axis.RX).locks(axes);
    }

    public Joint resume() {
        return guide() == null ? this : control(settings(null, guide().rate, false));
    }

    public Joint autoLock(boolean enabled) {
        return control(
                settings(
                        guide() == null ? null : guide().held,
                        guide() == null ? 0 : guide().rate,
                        enabled));
    }

    /** Rate-limited position servo in blocks/second. Zero releases the TX drive. */
    public Joint speed(double rate, double stiffness, double damping, double cap) {
        if (rate == 0) return release(Axis.TX);
        if (held()
                && guide().autoLock
                && guide().rate == rate
                && new Drive(0, stiffness, damping, cap).equals(drives().get(Axis.TX))) return this;
        return drive(Axis.TX, new Drive(0, stiffness, damping, cap))
                .control(settings(null, rate, guide() != null && guide().autoLock));
    }

    private static <T> Map<Axis, T> edit(Map<Axis, T> original, Axis axis, T value) {
        var copy = new EnumMap<Axis, T>(Axis.class);
        copy.putAll(original);
        if (value == null) copy.remove(axis);
        else copy.put(axis, value);
        return copy;
    }
}
