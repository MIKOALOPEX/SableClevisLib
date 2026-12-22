package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.api.Clevis.Key;
import com.mikoalopex.sableclevislib.api.Clevis.Travel;
import com.mikoalopex.sableclevislib.core.ConstraintSet;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mikoalopex.sableclevislib.core.ConstraintSet.StepResult;
import com.mikoalopex.sableclevislib.core.Diagnostic;
import com.mikoalopex.sableclevislib.internal.Binding;
import com.mikoalopex.sableclevislib.internal.LiveBinding;

import net.minecraft.nbt.CompoundTag;

import org.joml.Vector3d;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/**
 * Live handle for one declaration, including its binding, travel and retry policy. A reference
 * belongs to one Clevis service and stays live until it enters {@link
 * com.mikoalopex.sableclevislib.core.ConstraintSet.Phase#REMOVED}. Declarations are applied at the
 * end of the level tick. Methods that read live state or edit the request require the owning
 * service's server thread, and edits are rejected inside physics callbacks.
 */
public final class JointRef extends ConstraintSet.Entry<Key> {
    private final Clevis service;
    private Joint request;
    private CompoundTag custom;
    private LiveBinding binding;
    private double payout = Double.NaN;

    private boolean boundBefore;
    private Set<UUID> exclusions = Set.of();
    private int retryLimit, retryDelay, attempts;
    JointGroup pending;
    Weld.Alignment alignment;
    // Keep transient motor steps out of selection snapshots and persistent declarations.
    Attraction.Run pull;

    JointRef(Clevis service, Key key, Joint request) {
        super(service, key);
        this.service = service;
        this.request = request;
    }

    void checkAccess() {
        service.checkAccess();
    }

    /**
     * Returns the current immutable request. This accessor reads the stored request without
     * consulting live bindings or the service.
     *
     * @return the current request
     */
    public Joint request() {
        return request;
    }

    /**
     * Returns a detached copy of the owner metadata, empty by default.
     *
     * @return current owner data, independent of the live reference
     * @throws IllegalStateException if accessed off the server thread or after shutdown
     */
    public CompoundTag customData() {
        service.checkAccess();
        return custom == null ? new CompoundTag() : custom.copy();
    }

    /**
     * Replaces owner metadata without changing physics. An empty compound clears it. Open stores
     * persist this data with the joint. Pending groups and welds publish it only on success.
     *
     * @param data owner-defined NBT, copied on input
     * @return this reference
     * @throws IllegalArgumentException for invalid or oversized metadata
     * @throws IllegalStateException for removed or temporary joints or invalid mutation timing
     * @throws NullPointerException for null data
     */
    public JointRef customData(CompoundTag data) {
        service.checkMutation();
        if (phase() == Phase.REMOVED || temporary())
            throw new IllegalStateException("Expected a live declaration");
        customDataSize(data);
        if (data.isEmpty() ? custom == null : data.equals(custom)) return this;
        custom = data.isEmpty() ? null : data.copy();
        var store = service.archives.get(key.owner());
        if (store != null && pending == null && alignment == null) store.custom(key.slot(), custom);
        return this;
    }

    /**
     * Checks the metadata budget before copying or exporting a tag.
     *
     * @param data owner metadata with at most 32 levels of nesting
     * @return encoded payload size in bytes, zero for absent metadata
     * @throws IllegalArgumentException for invalid NBT or more than 64 KiB per joint
     * @throws NullPointerException for null data
     */
    public static int customDataSize(CompoundTag data) {
        return JointData.customSize(data);
    }

    void restoreData(CompoundTag data) {
        custom = data;
    }

    void publish(JointData archive) {
        archive.put(key.slot(), request);
        if (custom != null) archive.custom(key.slot(), custom);
        if (!exclusions.isEmpty()) archive.sources(key.slot(), exclusions);
    }

    boolean replace(Joint request) {
        if (independentCollision() && !request.equals(this.request))
            throw Diagnostic.invalid(
                    "exclusion_owner",
                    "Manage independent collision exclusions by restoring collisions or removing them");
        if (temporary())
            throw Diagnostic.state(
                    "active_attraction",
                    "Cancel temporary attraction before creating a persistent constraint");
        if (alignment != null && !request.equals(this.request))
            throw Diagnostic.state(
                    "pending_weld", "Wait for the Weld to finish, or remove this constraint");
        if (request.equals(this.request) && phase() != Phase.FAILED && phase() != Phase.WAITING)
            return false;
        boolean changedBodies =
                !Objects.equals(request.a().body(), this.request.a().body())
                        || !Objects.equals(request.b().body(), this.request.b().body());
        if (request.rope() == null || changedBodies || this.request.rope() == null)
            payout = Double.NaN;
        this.request = request;
        return true;
    }

    /**
     * Returns the current motor gain multiplier for one axis, including independent axes. The
     * multiplier includes load adaptation and is 1 before a binding exists.
     *
     * @param axis axis to query
     * @return gain multiplier for the axis
     * @throws IllegalStateException if called off the server thread or after the service closes
     */
    public double gain(Joint.Axis axis) {
        service.checkAccess();
        return binding == null ? 1 : binding.gain(axis);
    }

    /**
     * Returns the current cable payout in blocks. Before the first binding update this is the
     * configured initial rope length.
     *
     * @return current payout in blocks
     * @throws IllegalStateException if this reference has no rope, or if called off the server
     *     thread or after the service closes
     */
    public double ropeLength() {
        service.checkAccess();
        if (request.rope() == null) throw Diagnostic.state("missing_rope", "No rope");
        return Double.isNaN(payout) ? request.rope().length() : payout;
    }

    /**
     * Copies a bounded world-space polyline of the rope on demand. The samples are ordered from
     * anchor A to anchor B regardless of the winch side, and at most {@code maxPoints} samples are
     * returned. The list is empty if no active rope is bound or if {@code maxPoints} is below 2.
     *
     * @param maxPoints maximum number of samples, values below 2 return an empty list
     * @return sampled world-space points in blocks, ordered from A to B
     * @throws IllegalStateException if called off the server thread or after the service closes
     */
    public List<Vector3d> ropePoints(int maxPoints) {
        service.checkAccess();
        return binding == null || request.rope() == null ? List.of() : binding.points(maxPoints);
    }

    /**
     * Stops the reel at the current payout by setting the rope target to that payout while keeping
     * the configured reel speed. The edit is applied at the end of the level tick.
     *
     * @return this reference
     * @throws IllegalStateException if this reference has no rope, is removed, is accessed off the
     *     server thread, is inside a physics step, or belongs to an inactive service
     */
    public JointRef stopReel() {
        double length = ropeLength();
        return edit(j -> j.reel(length, j.rope().speed()));
    }

    /**
     * Overrides an existing motor on the current binding without editing the declaration, save data
     * or blueprint. Position is in blocks or radians. RX also accepts {@link Joint.Drive#spin}. The
     * override lasts until cleared, a changed declaration is applied or the binding is lost.
     *
     * @param axis axis with a declared drive
     * @param drive target, stiffness, damping and force or torque cap in Sable units
     * @return this reference
     * @throws IllegalArgumentException for a missing motor, negative spring length or unsupported
     *     rate
     * @throws IllegalStateException outside an active binding, during entry or hold, or at invalid
     *     mutation time
     * @throws NullPointerException if either argument is null
     */
    public JointRef runtimeMotor(Joint.Axis axis, Joint.Drive drive) {
        if (drive.angularRate() != 0 && axis != Joint.Axis.RX)
            throw new IllegalArgumentException("Spin requires RX");
        return overrideMotor(
                axis, drive, drive.angularRate() == 0 ? Double.NaN : drive.angularRate());
    }

    /**
     * Advances an existing motor reference at a signed rate without saving it. Zero holds the
     * reference. Motion follows the same load policy and limits as the declared drive. Rates are
     * integrated per physics step with bounded lead, so actual speed depends on load. Guide
     * auto-lock is suspended for a runtime TX command.
     *
     * @param axis driven linear or angular axis
     * @param speed signed blocks per second or radians per second
     * @param stiffness positive proportional gain
     * @param damping non-negative derivative gain
     * @param cap non-negative force or torque limit in Sable units, zero for unlimited
     * @return this reference
     * @throws IllegalArgumentException for invalid settings, springs, unsupported axes or a missing
     *     drive
     * @throws IllegalStateException outside an active binding, during entry or hold, or at invalid
     *     mutation time
     * @throws NullPointerException if axis is null
     */
    public JointRef runtimeSpeed(
            Joint.Axis axis, double speed, double stiffness, double damping, double cap) {
        if (!Double.isFinite(speed) || stiffness <= 0)
            throw new IllegalArgumentException("Expected a finite rate and positive stiffness");
        return overrideMotor(axis, new Joint.Drive(0, stiffness, damping, cap), speed);
    }

    /**
     * Restores one motor's declared settings on the same binding.
     *
     * @param axis axis with a declared drive
     * @return this reference
     * @throws IllegalArgumentException if the axis has no declared drive
     * @throws IllegalStateException outside an active binding, during entry or hold, or at invalid
     *     mutation time
     * @throws NullPointerException if axis is null
     */
    public JointRef clearRuntimeMotor(Joint.Axis axis) {
        return overrideMotor(axis, null, Double.NaN);
    }

    private JointRef overrideMotor(Joint.Axis axis, Joint.Drive drive, double rate) {
        service.checkMutation();
        Objects.requireNonNull(axis);
        if (phase() != Phase.ACTIVE
                || pending != null
                || temporary()
                || invalidated
                || completion != StepResult.CONTINUE
                || request.entering()
                || request.held()
                || !valid()) throw new IllegalStateException("Expected an active motor binding");
        if (!request.drives().containsKey(axis))
            throw new IllegalArgumentException("Missing declared drive");
        if (request.radial() && drive != null && (drive.target() < 0 || Double.isFinite(rate)))
            throw new IllegalArgumentException("Springs require a non-negative position");
        long writes = binding.motors();
        boolean controlled = binding.controlled();
        binding.runtimeMotor(axis, drive, rate);
        boolean dynamic = binding.controlled();
        if (controlled != dynamic) service.bound(this, dynamic);
        service.counters.motorChanges += binding.motors() - writes;
        return this;
    }

    Joint snapshot() {
        if (temporary()) return pull.target;
        if (request.rope() == null || Double.isNaN(payout) || payout == request.rope().length())
            return request;
        return request.rope(request.rope().at(payout));
    }

    /**
     * Returns whether at least one independent collision batch is registered on this reference.
     * Attached contact settings are not reported by this method.
     *
     * @return {@code true} when independent batch exclusions exist
     */
    public boolean independentCollision() {
        return !exclusions.isEmpty();
    }

    Set<UUID> exclusions() {
        return exclusions;
    }

    void restoreSources(Set<UUID> sources) {
        exclusions = Set.copyOf(sources);
    }

    void exclusions(Set<UUID> sources) {
        service.checkMutation();
        if (phase() == Phase.REMOVED) throw Diagnostic.state("removed_pair", "Removed pair");
        if (!CollisionGroups.independentCarrier(request) || sources.isEmpty())
            throw Diagnostic.invalid(
                    "exclusion_required",
                    "Only independent collision exclusion records can register batches");
        exclusions = Set.copyOf(sources);
        var store = service.archives.get(key.owner());
        if (store != null && pending == null) store.sources(key.slot(), exclusions);
    }

    /**
     * Returns the settings of the temporary attraction represented by this reference.
     *
     * @return the attraction settings, or an empty optional for a persistent declaration
     */
    public Optional<Attraction> attraction() {
        return temporary() ? Optional.of(pull.settings) : Optional.empty();
    }

    /**
     * Returns whether this reference represents a temporary attraction created by {@link
     * Clevis#attract}.
     *
     * @return {@code true} for a temporary attraction
     */
    public boolean temporary() {
        return pull != null;
    }

    /**
     * Measures the current travel in blocks. For a path declaration the position is the arc length
     * and the deviation is the distance from the path. For a rope, spring, or distance declaration
     * the position is the anchor separation and the deviation is the excess beyond payout, the
     * spring distance error, or the range violation. Other declarations report the signed
     * movement-axis coordinate and the transverse error.
     *
     * @return measured travel in blocks
     * @throws IllegalStateException if called off the server thread, after the service closes, or
     *     while either endpoint body is not loaded
     */
    public Travel travel() {
        service.checkAccess();
        var a =
                request.a()
                        .world(service.world())
                        .orElseThrow(() -> Diagnostic.state("a_unloaded", "A unloaded"));
        var b =
                request.b()
                        .world(service.world())
                        .orElseThrow(() -> Diagnostic.state("b_unloaded", "B unloaded"));
        Vector3d v = request.movementCoordinates(a, b);
        if (request.rope() != null || request.radial()) {
            double distance = v.length();
            if (request.kind() == Joint.Kind.DISTANCE)
                return new Travel(distance, request.distanceRange().violation(distance));
            double rest =
                    request.rope() != null
                            ? ropeLength()
                            : request.drives().get(Joint.Axis.TX).target();
            return new Travel(
                    distance,
                    request.rope() != null
                            ? Math.max(0, distance - rest)
                            : Math.abs(distance - rest));
        }
        if (request.path() == null) return new Travel(v.x, Math.hypot(v.y, v.z));
        double hint =
                request.held()
                        ? request.guide().held()
                        : binding == null ? Double.NaN : binding.position();
        // Use the solver's branch for status, sampling and hold. A second
        // nearest-point search can disagree on the inside of a bend.
        if (Double.isFinite(hint) && phase() == Phase.ACTIVE) {
            var at = request.path().at(hint);
            double s = hint;
            if (request.held())
                s =
                        request.path()
                                .normalize(
                                        hint + v.sub(at.point(), new Vector3d()).dot(at.tangent()));
            return new Travel(s, at.point().distance(v));
        }
        var sample = request.path().project(v, hint);
        return new Travel(sample.distance(), sample.error());
    }

    /**
     * Captures the current travel coordinate and submits a holding request at that pose. The edit
     * takes effect at the end of the level tick. The declaration must currently be active and must
     * accept a guide.
     *
     * @return this reference
     * @throws IllegalStateException if the declaration is not active, is removed, is temporary, is
     *     accessed off the server thread or inside a physics step, the service is inactive, or an
     *     endpoint is not loaded
     * @throws IllegalArgumentException if the declaration cannot hold a guide at the current pose
     */
    public JointRef hold() {
        if (phase() != Phase.ACTIVE) throw Diagnostic.state("inactive_joint", "Wait for ACTIVE");
        return edit(j -> j.hold(travel().position()));
    }

    /**
     * Submits a replacement request produced by a pure edit function. The existing reference and
     * key are retained. The edit is applied at the end of the level tick. The function must return
     * a non-null request and must not mutate the service.
     *
     * @param change pure function from the current request to a replacement request
     * @return this reference
     * @throws NullPointerException if change is {@code null} or returns {@code null}
     * @throws IllegalArgumentException if the replacement request is invalid, belongs to another
     *     dimension, or changes an independent collision record
     * @throws IllegalStateException if this reference is removed, is a temporary attraction, has a
     *     pending weld alignment that rejects a changed request, or is accessed off the server
     *     thread, inside a physics step, or after the service closes
     */
    public JointRef edit(UnaryOperator<Joint> change) {
        service.checkMutation();
        if (phase() == Phase.REMOVED) throw Diagnostic.state("removed_joint", "Removed joint");
        return service.declare(key, change.apply(request));
    }

    /**
     * Removes this declaration from its service. The reference enters the removed phase
     * immediately, while the native binding is released at the next level-tick flush. Scheduled
     * retries are cancelled and any pending group creation is cancelled. Repeated calls on a
     * removed reference have no effect.
     *
     * @throws IllegalStateException if called off the server thread, after the service closes, or
     *     inside a physics step
     */
    public void remove() {
        service.remove(this, diagnostic());
    }

    /**
     * Sets the automatic retry policy for this live reference. Zero retries disables automatic
     * retries. Otherwise each failure is retried after the supplied number of game ticks, up to the
     * retry limit, and a success resets the attempt count. The policy is runtime-only and is not
     * saved with the declaration.
     *
     * @param maxRetries maximum automatic retries after a failure, zero disables retries
     * @param delayTicks delay in game ticks before each retry, required to be at least 1 when
     *     retries are enabled
     * @return this reference
     * @throws IllegalArgumentException if maxRetries or delayTicks is negative, or if retries are
     *     enabled with a zero delay
     * @throws IllegalStateException if this reference is removed, is temporary, belongs to a
     *     pending group, or is accessed off the server thread, inside a physics step, or after the
     *     service closes
     */
    public JointRef retryOnFailure(int maxRetries, int delayTicks) {
        service.checkMutation();
        if (phase() == Phase.REMOVED || temporary() || pending != null)
            throw Diagnostic.state(
                    "retry_scope",
                    "Retries can only be set on independent, non-temporary constraints");
        if (maxRetries < 0 || delayTicks < 0 || maxRetries > 0 && delayTicks == 0)
            throw Diagnostic.invalid(
                    "retry_count",
                    "Retry count cannot be negative. Enabled retries must wait at least 1 tick");
        if ((maxRetries > 0) != (retryLimit > 0))
            service.scheduler.watchRetries(this, maxRetries > 0);
        retryLimit = maxRetries;
        retryDelay = delayTicks;
        attempts = 0;
        service.scheduler.cancelRetry(this);
        if (phase() == Phase.FAILED) planRetry();
        return this;
    }

    void retryTransition() {
        if (retryLimit == 0) return;
        if (phase() == Phase.ACTIVE) attempts = 0;
        else if (phase() == Phase.FAILED) planRetry();
    }

    void retryDue() {
        attempts++;
        service.queue(this);
    }

    private void planRetry() {
        if (attempts < retryLimit) service.scheduler.retryAfter(this, retryDelay);
    }

    /**
     * Queues this declaration for an immediate retry with the same key, request and any original
     * weld alignment target. Pending automatic retries are cancelled and the attempt count is
     * reset. Only failed or waiting persistent declarations can be retried.
     *
     * @return this reference
     * @throws IllegalStateException if this reference is temporary, belongs to a pending group, is
     *     in any phase other than failed or waiting, or is accessed off the server thread, inside a
     *     physics step, or after the service closes
     */
    public JointRef retry() {
        service.checkMutation();
        if (temporary() || pending != null || phase() != Phase.FAILED && phase() != Phase.WAITING)
            throw Diagnostic.state(
                    "retry_phase", "Select a failed or waiting non-temporary constraint");
        service.scheduler.cancelRetry(this);
        attempts = 0;
        service.queue(this);
        return this;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Cancels retry tracking, pending retries and pending group creation, removes the saved
     * declaration and clears this entry from the owner archive.
     */
    @Override
    protected void onRemoved() {
        if (retryLimit > 0) service.scheduler.watchRetries(this, false);
        service.scheduler.cancelRetry(this);
        service.archives.forget(this);
        if (pending != null) pending.cancel();
    }

    /**
     * {@inheritDoc}
     *
     * <p>Returns {@code false} while this reference belongs to a pending group so that group
     * activation controls endpoint recovery.
     *
     * @return {@code true} when the reference is not waiting for a pending group
     */
    @Override
    protected boolean retryWhenPresent() {
        return pending == null;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Returns {@code true} only while a live binding exists and reports itself valid.
     *
     * @return {@code true} when the native binding is present and valid
     */
    @Override
    protected boolean valid() {
        return binding != null && binding.valid();
    }

    /**
     * {@inheritDoc}
     *
     * <p>Drops the live binding reference and discards any weld alignment without releasing
     * scene-owned handles.
     */
    @Override
    protected void discard() {
        binding = null;
        if (alignment != null) alignment.discard();
    }

    /**
     * {@inheritDoc}
     *
     * <p>Releases any weld guard and the live binding, clears the binding reference, and increments
     * the released counter.
     */
    @Override
    protected void detach() {
        if (alignment != null) alignment.release();
        if (binding == null) return;
        var previous = binding;
        binding = null;
        previous.remove();
        service.counters.released++;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Advances the live binding by {@code dt} seconds, records the current rope payout and adds
     * the frame, motor and transition changes to the service counters.
     *
     * @param dt physics step duration in seconds
     * @return the binding step result
     * @throws RuntimeException if the native binding fails during the step
     */
    @Override
    protected StepResult step(double dt) {
        long frames = binding.frames(),
                motors = binding.motors(),
                transitions = binding.transitions();
        StepResult complete = binding.step(service.scene(), dt);
        if (request.rope() != null) {
            payout = binding.position();
            service.archives.recordPayout(this);
        }
        service.counters.frameChanges += binding.frames() - frames;
        service.counters.motorChanges += binding.motors() - motors;
        service.counters.transitionSteps += binding.transitions() - transitions;
        return complete;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Runs deferred activation at the level-tick flush. Advances any weld alignment, waits when
     * an endpoint is missing, creates or updates the native binding and activates the declaration.
     * A pending group is activated through the group instead of this reference alone.
     */
    @Override
    protected void apply() {
        if (temporary() && binding == null) service.scheduler.trackPull(this);
        if (pending != null) pending.activate();
        else commit();
    }

    void commit() {
        if (completion == StepResult.APPLY) {
            completion = StepResult.CONTINUE;
            if (phase() != Phase.ACTIVE) return;
            request =
                    request.entering()
                            ? request.nearestEntry()
                            : request.rope() == null
                                    ? request.hold(travel().position())
                                    : snapshot();
            var archive = service.archives.get(key.owner());
            if (archive != null) archive.put(key.slot(), request);
        } else if (phase() == Phase.ACTIVE) return;
        double initialTravel = Double.NaN;
        var effective = temporary() ? pull.target : request;
        if (binding != null && (invalidated || !binding.reusable(effective))) {
            if (!invalidated && binding.valid()) initialTravel = binding.continuation(effective);
            detach();
        }
        boolean reset = invalidated;
        invalidated = false;
        if (alignment != null) {
            boolean ready = service.loaded(this);
            if (reset || !ready) alignment.release();
            if (!ready) {
                service.waiting(this);
                return;
            }
            if (!alignment.advance(service.scene(), request)) {
                service.queue(this);
                return;
            }
        }
        if (binding == null) {
            binding =
                    Binding.connect(
                            service.scene(),
                            snapshot(),
                            initialTravel,
                            temporary() ? pull.settings : null);
            if (binding == null) {
                service.waiting(this);
                return;
            }
            if (alignment != null) {
                alignment.release();
                alignment = null;
                var archive = service.archives.get(key.owner());
                if (archive != null) publish(archive);
            }
            if (boundBefore) service.counters.rebuilt++;
            boundBefore = true;
            service.counters.created++;
        } else {
            binding.update(service.scene(), effective);
            service.counters.updates++;
        }
        service.bound(this, binding.controlled());
    }
}
