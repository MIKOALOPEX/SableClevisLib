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

/**
 * Immutable joint request. Linear positions use blocks, angular positions use radians. Values are
 * safe to share, and edits are expressed as new requests without world access.
 *
 * @param kind joint kind, not null
 * @param a first anchor, not null
 * @param b second anchor, not null
 * @param motion degrees of freedom, limits, motors, guide and angle group, not null
 * @param options contact, load, rope, reference frame and mounting settings, not null
 */
public record Joint(Kind kind, Anchor a, Anchor b, JointMotion motion, JointOptions options) {
    /**
     * Paths allocate the selected rotations together. Removing their group restores angular locks.
     * On a path, axes used by the new group are opened and the remaining rotation axes are locked.
     * An axis with a drive cannot be locked by the change. On a path whose twist is free, the twist
     * must be removed before a group is added. Pathless requests only store the group, and the
     * constructor validates it against the open axes.
     *
     * @param next new angle group, or null to remove the group
     * @return request with the angle group replaced
     * @throws IllegalArgumentException if a free path twist must be removed first, a rotation axis
     *     that becomes locked has a drive, or the group is incompatible with this joint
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

    /**
     * Replace the original pick history without moving either solver frame.
     *
     * @param original pick history, not null and matching the anchor bodies and dimension
     * @return request with the mount replaced
     * @throws NullPointerException if original is null
     * @throws IllegalArgumentException if the mount does not match the anchor bodies
     */
    public Joint mounted(Mount original) {
        return withOptions(
                options.settings(contacts(), load(), rope(), Objects.requireNonNull(original)));
    }

    /** Constraint family. The kind selects the solver representation and the accepted settings. */
    public enum Kind {
        /** Native fixed constraint that locks relative translation and rotation. */
        FIXED,
        /** Native rotary constraint with one angular degree of freedom about the anchor X axes. */
        ROTARY,
        /** Native free constraint that imposes no relative locks. */
        FREE,
        /** Composable constraint with configurable locks, limits, drives, guide and angle group. */
        GENERIC,
        /** Radial motor along the line between the anchors. The TX target is the rest length. */
        SPRING,
        /** Native rope with configurable payout, reel speed and collision radius. */
        ROPE,
        /** Hard range along the line between the anchors, stored as the TX limit. */
        DISTANCE
    }

    /**
     * Relative coordinate axes. Linear coordinates use blocks and angular coordinates use radians.
     * Positive angles follow the right-hand rule about the rotation frame.
     */
    public enum Axis {
        /** Translation along the movement frame X axis. Path travel is also measured on TX. */
        TX,
        /** Translation along the movement frame Y axis. */
        TY,
        /** Translation along the movement frame Z axis. */
        TZ,
        /** Rotation about the rotation frame X axis. */
        RX,
        /** Rotation about the rotation frame Y axis. */
        RY,
        /** Rotation about the rotation frame Z axis. */
        RZ
    }

    /**
     * Optional travel controller. Travel is signed TX on a slider and arc length in blocks on a
     * path.
     *
     * @param path path geometry in A's frame, or null for a straight TX slider
     * @param held frozen travel coordinate in blocks, or null when travel is not held
     * @param rate travel servo rate in blocks per second, zero for a position target
     * @param autoLock whether settling at a travel stop should hold travel
     * @param releaseDistance path release distance in blocks, zero disables release
     * @param entry one-shot path capture coordinate in blocks, or null
     */
    public record Guide(
            RailPath path,
            Double held,
            double rate,
            boolean autoLock,
            double releaseDistance,
            Double entry) {
        /**
         * Validate and create travel controller settings.
         *
         * @param path path geometry in A's frame, or null for a straight TX slider
         * @param held frozen travel coordinate in blocks, or null
         * @param rate travel servo rate in blocks per second
         * @param autoLock whether settling at a travel stop should hold travel
         * @param releaseDistance path release distance in blocks, zero disables release
         * @param entry one-shot path capture coordinate in blocks, or null
         * @throws IllegalArgumentException if entry is present without a path or with a held
         *     position, lies outside the path, or is non-finite, if releaseDistance is non-finite,
         *     negative, or nonzero without a path, or if rate or held is non-finite
         */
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

    /**
     * Replace the policy for all or a subset of driven axes.
     *
     * @param policy new load policy, not null
     * @return request with the load policy replaced
     * @throws NullPointerException if policy is null
     * @throws IllegalArgumentException if the policy is invalid for this joint, such as an enabled
     *     policy on a rope
     */
    public Joint load(LoadPolicy policy) {
        return withOptions(
                options.settings(contacts(), Objects.requireNonNull(policy), rope(), mount()));
    }

    /**
     * Replace the rope settings. The request kind must already be rope.
     *
     * @param spec rope settings, not null
     * @return request with the rope settings replaced
     * @throws NullPointerException if spec is null
     * @throws IllegalArgumentException if this is not a rope joint
     */
    public Joint rope(RopeSpec spec) {
        return withOptions(
                options.settings(contacts(), load(), Objects.requireNonNull(spec), mount()));
    }

    /**
     * Set the commanded payout and reel speed on a rope joint.
     *
     * @param length commanded rope length in blocks, from one to 4096
     * @param speed reel speed in blocks per second, positive and finite
     * @return request with the rope target and rate replaced
     * @throws IllegalStateException if this is not a rope joint
     * @throws IllegalArgumentException if length or speed is invalid
     */
    public Joint reel(double length, double speed) {
        if (rope() == null) throw Diagnostic.state("rope_required", "This constraint has no rope");
        return rope(rope().reel(length, speed));
    }

    /**
     * Inclusive coordinate range. Bounds use blocks on linear axes and radians on rotation axes.
     *
     * @param min lower bound
     * @param max upper bound
     */
    public record Range(double min, double max) {
        /**
         * Validate and create a range.
         *
         * @param min lower bound, finite
         * @param max upper bound, finite and not less than min
         * @throws IllegalArgumentException if a bound is non-finite or min is greater than max
         */
        public Range {
            if (!Double.isFinite(min) || !Double.isFinite(max) || min > max)
                throw Diagnostic.invalid("range", "Invalid range");
        }

        /**
         * Measure how far a coordinate lies outside this range.
         *
         * @param value coordinate in the range units
         * @return non-negative distance outside the range, zero when value is inside
         */
        public double violation(double value) {
            return Math.max(0, Math.max(min - value, value - max));
        }
    }

    /**
     * Motor settings for one axis. A zero cap means uncapped and zero stiffness permits passive
     * damping. Stiffness, damping and cap are native Sable motor parameters.
     *
     * @param target position target in blocks or radians, ignored when angularRate is nonzero
     * @param stiffness proportional motor gain, non-negative
     * @param damping derivative motor gain, non-negative
     * @param cap force or torque cap in Sable units, zero for uncapped
     * @param angularRate constant spin rate in radians per second, zero for a position motor
     */
    public record Drive(
            double target, double stiffness, double damping, double cap, double angularRate) {
        /**
         * Create a position motor with a zero spin rate.
         *
         * @param target position target in blocks or radians
         * @param stiffness proportional motor gain
         * @param damping derivative motor gain
         * @param cap force or torque cap in Sable units, zero for uncapped
         * @throws IllegalArgumentException if a value is invalid
         */
        public Drive(double target, double stiffness, double damping, double cap) {
            this(target, stiffness, damping, cap, 0);
        }

        /**
         * Create a motor with a spin rate. A nonzero rate is valid only on RX.
         *
         * @param radiansPerSecond spin rate in radians per second
         * @param stiffness proportional motor gain, positive for a nonzero rate
         * @param damping derivative motor gain
         * @param cap force or torque cap in Sable units, zero for uncapped
         * @return drive with a zero position target and the requested spin rate
         * @throws IllegalArgumentException if a value is invalid or a nonzero rate has no positive
         *     stiffness
         */
        public static Drive spin(
                double radiansPerSecond, double stiffness, double damping, double cap) {
            return new Drive(0, stiffness, damping, cap, radiansPerSecond);
        }

        /**
         * Validate and create motor settings.
         *
         * @param target position target in blocks or radians
         * @param stiffness proportional motor gain
         * @param damping derivative motor gain
         * @param cap force or torque cap in Sable units, zero for uncapped
         * @param angularRate spin rate in radians per second, zero for a position motor
         * @throws IllegalArgumentException if a value is non-finite, a gain or cap is negative, or
         *     a nonzero spin rate lacks positive stiffness
         */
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

    /**
     * Validate and create a joint request.
     *
     * @param kind joint kind
     * @param a first anchor
     * @param b second anchor
     * @param motion degrees of freedom, limits, motors, guide and angle group
     * @param options contact, load, rope, reference frame and mounting settings
     * @throws NullPointerException if motion or options is null
     * @throws IllegalArgumentException if a required anchor or kind is missing, the anchors do not
     *     select different ends in one dimension, the mount does not match the anchors, rope data
     *     conflicts with the kind, contacts or load, or the motion is incompatible with the kind
     *     and options
     */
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

    /**
     * Return the explicitly locked axes. Only generic joints carry locks, so other kinds return an
     * empty set. The returned set is unmodifiable.
     *
     * @return unmodifiable set of locked axes
     */
    public Set<Axis> locked() {
        return motion.locked();
    }

    /**
     * Return the coordinate ranges keyed by axis. Only generic and distance joints carry limits.
     * The returned map is unmodifiable.
     *
     * @return unmodifiable map from axis to range
     */
    public Map<Axis, Range> limits() {
        return motion.limits();
    }

    /**
     * Return the motors keyed by axis. The returned map is unmodifiable and never null.
     *
     * @return unmodifiable map from axis to drive
     */
    public Map<Axis, Drive> drives() {
        return motion.drives();
    }

    /**
     * Return the travel controller. Only generic joints can carry a guide.
     *
     * @return guide settings, or null when the joint has no controller
     */
    public Guide guide() {
        return motion.guide();
    }

    /**
     * Return the angle group. Only generic joints can carry a group.
     *
     * @return angle group, or null when rotations are controlled per axis
     */
    public RotationLayers layers() {
        return motion.layers();
    }

    /**
     * Reads the contact setting requested by this joint. Other exclusions can still prevent contact
     * between these bodies. Native ropes require contacts to stay enabled.
     *
     * @return true when this request permits contacts
     */
    public boolean contacts() {
        return options.contacts();
    }

    /**
     * Return the load policy. The value is never null and has adaptation disabled when it is OFF.
     *
     * @return active load policy
     */
    public LoadPolicy load() {
        return options.load();
    }

    /**
     * Return the rope settings. The value is non-null exactly when the kind is ROPE.
     *
     * @return rope settings, or null for a non-rope joint
     */
    public RopeSpec rope() {
        return options.rope();
    }

    /**
     * Return the original pick history. Solver frames are stored separately in the anchors.
     *
     * @return mount settings, or null when no pick history was recorded
     */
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

    /**
     * Check whether the request's kind and locks permit a motor on an axis, independent of other
     * joints on either body. FIXED, ROPE and DISTANCE permit no motors, SPRING permits TX, ROTARY
     * permits RX, and FREE and GENERIC permit any unlocked axis.
     *
     * @param axis axis to test, not null
     * @return true when the axis can receive a motor
     * @throws NullPointerException if axis is null
     */
    public boolean canDrive(Axis axis) {
        return supportsMotor(kind, Objects.requireNonNull(axis)) && !locked().contains(axis);
    }

    static Joint of(Kind kind, Anchor a, Anchor b) {
        return new Joint(kind, a, b, JointMotion.FREE, JointOptions.DEFAULT);
    }

    /**
     * Replace the locked axes. Limits, drives, the guide and the angle group are preserved.
     *
     * @param axes new locked axes, not null and without null elements
     * @return request with the locked set replaced
     * @throws NullPointerException if axes is null or contains null
     * @throws IllegalArgumentException if a locked axis has a limit or drive, or the lock set is
     *     incompatible with the joint kind, guide or angle group
     */
    public Joint locks(Set<Axis> axes) {
        return withMotion(new JointMotion(axes, limits(), drives(), guide(), layers()));
    }

    /**
     * Replace the contact setting. Contacts between the two bodies remain enabled for rope joints.
     *
     * @param enabled whether contacts should be enabled
     * @return request with the contact setting replaced
     * @throws IllegalArgumentException if contacts are disabled for a rope joint
     */
    public Joint contacts(boolean enabled) {
        return withOptions(options.settings(enabled, load(), rope(), mount()));
    }

    /**
     * Spring and distance both follow the line between two independent attachment points.
     *
     * @return true for spring and distance joints
     */
    public boolean radial() {
        return kind == Kind.SPRING || kind == Kind.DISTANCE;
    }

    /**
     * Return the separation range of a distance joint.
     *
     * @return TX range in blocks
     * @throws IllegalArgumentException if this is not a distance joint
     */
    public Range distanceRange() {
        if (kind != Kind.DISTANCE)
            throw Diagnostic.invalid("distance_required", "Select a two-point distance constraint");
        return limits().get(Axis.TX);
    }

    /**
     * Replace the separation range of a distance joint.
     *
     * @param min minimum separation in blocks, non-negative and finite
     * @param max maximum separation in blocks, positive and finite
     * @return request with the TX distance range replaced
     * @throws IllegalArgumentException if this is not a distance joint, min exceeds max, or the
     *     range is outside the values accepted by a distance joint
     */
    public Joint withDistance(double min, double max) {
        if (kind != Kind.DISTANCE)
            throw Diagnostic.invalid("distance_required", "Select a two-point distance constraint");
        if (min > max)
            throw Diagnostic.invalid(
                    "distance_order", "Minimum distance cannot exceed maximum distance");
        return limit(Axis.TX, min, max);
    }

    /**
     * Set an inclusive coordinate range on one axis. Other limits, drives, the guide and the angle
     * group are preserved.
     *
     * @param axis axis to limit, not null
     * @param min lower bound in blocks or radians
     * @param max upper bound in blocks or radians, not less than min
     * @return request with the axis range replaced
     * @throws NullPointerException if axis is null
     * @throws IllegalArgumentException if the bounds are non-finite, min exceeds max, or the axis
     *     cannot carry a regular limit in this request
     */
    public Joint limit(Axis axis, double min, double max) {
        return withMotion(
                new JointMotion(
                        locked(),
                        edit(limits(), axis, new Range(min, max)),
                        drives(),
                        guide(),
                        layers()));
    }

    /**
     * Remove the limit from one axis. Other settings are preserved, and an axis without a limit
     * leaves the request unchanged.
     *
     * @param axis axis whose limit is removed, or null to leave the request unchanged
     * @return request without a regular limit on the axis
     * @throws IllegalArgumentException if the resulting motion is invalid, such as a distance joint
     *     without its TX range
     */
    public Joint unlimited(Axis axis) {
        return withMotion(
                new JointMotion(locked(), edit(limits(), axis, null), drives(), guide(), layers()));
    }

    /**
     * Replace the motor on one axis. A free joint is first converted to a generic joint with all
     * axes open. Setting a TX motor clears a held position and travel rate from the guide while
     * preserving its path, release distance, automatic lock and entry point.
     *
     * @param axis axis to drive, not null
     * @param drive motor settings, not null
     * @return request with the motor replaced
     * @throws NullPointerException if axis or drive is null
     * @throws IllegalArgumentException if the axis cannot carry a motor in this request, the axis
     *     is locked, the drive settings are invalid, or the resulting motion is invalid
     */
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

    /**
     * Remove the motor from one axis. Releasing TX also clears a held position and travel rate from
     * the guide while preserving its other settings.
     *
     * @param axis axis whose motor is removed, or null to leave the motors and guide unchanged
     * @return request without a motor on the axis
     * @throws IllegalArgumentException if the resulting motion is invalid, such as a spring without
     *     its TX motor
     */
    public Joint release(Axis axis) {
        return withMotion(
                new JointMotion(
                        locked(), limits(), edit(drives(), axis, null), reset(axis), layers()));
    }

    /**
     * Return the guide's path geometry. The path is attached to A and measured in A's frame.
     *
     * @return path geometry, or null when the request has no path
     */
    public RailPath path() {
        return guide() == null ? null : guide().path;
    }

    /**
     * Return the independent follower coordinates. Path requests use the path's Freedoms, while
     * pathless requests return Freedoms.NONE.
     *
     * @return path freedoms or Freedoms.NONE, never null
     */
    public Freedoms freedoms() {
        return path() == null ? Freedoms.NONE : path().settings().freedoms();
    }

    /**
     * Return the effective movement reference frame. Paths keep their reference choices alongside
     * the editable follower coordinates. A pathless request defaults to ANCHOR when no explicit
     * frame is stored.
     *
     * @return movement reference frame, never null
     */
    public AxisFrame movementFrame() {
        return path() == null
                ? Objects.requireNonNullElse(options.movement(), AxisFrame.ANCHOR)
                : freedoms().movementFrame();
    }

    /**
     * Measure displacement in the selected axes. Path geometry always stays in host coordinates.
     * Path requests measure in A's anchor frame. Pathless requests with an explicit movement frame
     * return the displacement in that frame.
     *
     * @param first pose of anchor A
     * @param second pose of anchor B in the same coordinate space
     * @return displacement from first to second in blocks, expressed in the movement frame
     * @throws NullPointerException if a required pose, point or frame is null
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

    /**
     * Return the resolved rotation reference frame for anchor A. AUTO is resolved to the first
     * body's frame, or to the second body's frame when A is on the ground.
     *
     * @return resolved rotation reference frame, never AUTO
     */
    public AxisFrame rotationFrame() {
        return rotationChoice().forBase(a);
    }

    /**
     * Return the stored rotation reference choice before AUTO resolution. A path with free RX twist
     * and no angle group reports TANGENT. A pathless rotary joint reports ANCHOR. Other requests
     * report their stored rotation frame or AUTO.
     *
     * @return stored rotation reference choice
     */
    public AxisFrame rotationChoice() {
        if (path() != null)
            return layers() == null && canDrive(Axis.RX)
                    ? AxisFrame.TANGENT
                    : freedoms().rotationFrame();
        if (kind == Kind.ROTARY) return AxisFrame.ANCHOR;
        return Objects.requireNonNullElse(options.rotation(), AxisFrame.AUTO);
    }

    /**
     * Set the movement reference frame while keeping the rotation reference choice. A path request
     * updates the path's Freedoms. A pathless request stores the frame, and a changed frame
     * converts native fixed, rotary and free requests into an equivalent generic request. Radial
     * and rope joints cannot carry separate reference frames.
     *
     * @param frame movement reference frame, not null
     * @return request with the movement frame replaced
     * @throws NullPointerException if frame is null
     * @throws IllegalArgumentException if the frame is not valid for this request or the joint kind
     *     does not support separate reference frames
     */
    public Joint withMovementFrame(AxisFrame frame) {
        Objects.requireNonNull(frame);
        if (path() != null) return withFreedoms(freedoms().withMovementFrame(frame));
        return withFrames(frame, rotationChoice());
    }

    /**
     * Set the rotation reference frame while keeping the movement frame. On a path, a free tangent
     * twist must be removed first. A pathless request stores the frame, and a changed frame
     * converts native fixed, rotary and free requests into an equivalent generic request. Radial
     * and rope joints cannot carry separate reference frames.
     *
     * @param frame rotation reference frame, not null
     * @return request with the rotation frame replaced
     * @throws NullPointerException if frame is null
     * @throws IllegalArgumentException if the twist is still free, the frame is not valid for this
     *     request, or the joint kind does not support separate reference frames
     */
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

    /**
     * Report whether travel is frozen by a held position in the guide.
     *
     * @return true when the guide carries a held travel coordinate
     */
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

    /**
     * Capture a measured position and hold travel there. The position is normalized to the path
     * length on a path and clamped to an existing TX range on a slider. The prior motor and limits
     * remain available on resume.
     *
     * @param position travel position in blocks, finite
     * @return request with travel held at the stored position
     * @throws IllegalArgumentException if position is non-finite, the request cannot carry a guide,
     *     or the resulting guide is invalid
     */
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

    /**
     * Keep the identities, motor settings and contacts while changing the geometric definition. The
     * held position, travel rate, automatic lock, release distance and entry point are kept.
     *
     * @param replacement new path geometry, not null
     * @return request with the path replaced
     * @throws NullPointerException if replacement is null and the request has a path
     * @throws IllegalArgumentException if the request has no path, the entry point exceeds the new
     *     path, the held position or a position motor target lies beyond an open replacement, or
     *     the replacement violates guide constraints
     */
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

    /**
     * Set the distance beyond which the follower is released from the path. Exceeding this distance
     * in blocks removes the joint without retry, and zero disables release. The check also applies
     * while travel is held.
     *
     * @param blocks release distance in blocks, non-negative and finite
     * @return request with the release distance replaced
     * @throws IllegalArgumentException if the request has no path or the distance is invalid
     */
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

    /**
     * Request a one-shot capture in blocks along the compiled route. The service consumes the entry
     * after the follower reaches the route. Any held position is cleared and the existing travel
     * rate, automatic lock and release distance are kept.
     *
     * @param distance arc length in blocks, from zero to the path length
     * @return request with a pending entry at the given distance
     * @throws IllegalArgumentException if the request has no path or distance is outside the path
     */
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

    /**
     * Request a one-shot capture at a fraction of the path length. See enterAt for capture
     * behavior.
     *
     * @param fraction fraction of the path length from zero to one
     * @return request with a pending entry at the scaled distance
     * @throws IllegalArgumentException if the request has no path or fraction is outside zero to
     *     one
     */
    public Joint enterAtFraction(double fraction) {
        if (path() == null || !(fraction >= 0 && fraction <= 1))
            throw Diagnostic.invalid("path_fraction", "Invalid path fraction");
        return enterAt(path().length() * fraction);
    }

    /**
     * Request a one-shot capture within an active segment of a segmented path.
     *
     * @param index zero-based index of an active segment
     * @param fraction fraction of the segment length from zero to one
     * @return request with a pending entry at the segment position
     * @throws IllegalArgumentException if the request has no segmented path, or the segment index
     *     or fraction is out of range
     */
    public Joint enterAtSegment(int index, double fraction) {
        if (path() == null || path().plan() == null)
            throw Diagnostic.invalid("segmented_path_required", "A segmented path is required");
        return enterAt(path().plan().distanceAt(index, fraction));
    }

    /**
     * Clear a pending one-shot entry capture.
     *
     * @return this request when no entry is pending, otherwise a request without the entry
     */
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

    /**
     * Report whether a one-shot path entry is pending.
     *
     * @return true when the guide carries an entry point
     */
    public boolean entering() {
        return guide() != null && guide().entry != null;
    }

    /**
     * Replace the independent follower coordinates of a path. The centerline and travel geometry
     * are kept.
     *
     * @param axes path freedoms, not null
     * @return request with the path freedoms replaced
     * @throws NullPointerException if axes is null and the request has a path
     * @throws IllegalArgumentException if the request has no path or the new freedoms are
     *     incompatible with the guide or angle group
     */
    public Joint withFreedoms(Freedoms axes) {
        if (path() == null) throw Diagnostic.invalid("missing_path", "No path");
        return reshape(path().withFreedoms(axes));
    }

    /**
     * Control free twist around the instantaneous tangent, independent of travel. Enabling twist
     * unlocks RX and requires that the path opens no independent rotation and that no angle group
     * exists. Disabling twist removes the RX drive and limit and locks RX.
     *
     * @param enabled true to allow free twist, false to lock RX
     * @return request with twist enabled or disabled
     * @throws IllegalArgumentException if the request has no path, an angle group is present, or
     *     enabling would conflict with path rotation controls
     */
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

    /**
     * Clear a held position and disable automatic arrival lock while keeping the travel rate, path,
     * release distance and pending entry. A pathless guide with no remaining function is removed.
     *
     * @return request with travel resumed, or this request when no guide is present
     */
    public Joint resume() {
        return guide() == null ? this : control(settings(null, guide().rate, false));
    }

    /**
     * Set automatic arrival locking while keeping any held position, travel rate, path, release
     * distance and entry. Automatic lock holds travel after a TX motor settles at an open path end
     * or at a TX limit.
     *
     * @param enabled whether arrival should lock travel
     * @return request with the automatic lock flag set
     * @throws IllegalArgumentException if the request cannot carry the resulting guide
     */
    public Joint autoLock(boolean enabled) {
        return control(
                settings(
                        guide() == null ? null : guide().held,
                        guide() == null ? 0 : guide().rate,
                        enabled));
    }

    /**
     * Rate-limited position servo in blocks per second. Zero releases the TX drive. A nonzero rate
     * requires positive stiffness, clears a held position and keeps the automatic lock, release
     * distance and entry.
     *
     * @param rate travel rate in blocks per second, finite, zero releases the TX drive and ignores
     *     the other arguments
     * @param stiffness proportional motor gain, positive when rate is nonzero
     * @param damping derivative motor gain, non-negative
     * @param cap force or torque cap in Sable units, zero for uncapped
     * @return request with speed tracking set or the TX drive released
     * @throws IllegalArgumentException if a setting is invalid or the resulting request is invalid
     */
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
