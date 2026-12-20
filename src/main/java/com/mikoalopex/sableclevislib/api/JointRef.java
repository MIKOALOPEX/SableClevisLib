package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.api.Clevis.Key;
import com.mikoalopex.sableclevislib.api.Clevis.Travel;
import com.mikoalopex.sableclevislib.core.ConstraintSet;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mikoalopex.sableclevislib.core.ConstraintSet.StepResult;
import com.mikoalopex.sableclevislib.core.Diagnostic;
import com.mikoalopex.sableclevislib.internal.Binding;
import com.mikoalopex.sableclevislib.internal.LiveBinding;

import org.joml.Vector3d;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Live handle for one declaration, including its binding, travel and retry policy. */
public final class JointRef extends ConstraintSet.Entry<Key> {
    private final Clevis service;
    private Joint request;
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

    public Joint request() {
        return request;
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

    /** Current motor gain multiplier, including independent axes. */
    public double gain(Joint.Axis axis) {
        service.checkAccess();
        return binding == null ? 1 : binding.gain(axis);
    }

    public double ropeLength() {
        service.checkAccess();
        if (request.rope() == null) throw Diagnostic.state("missing_rope", "No rope");
        return Double.isNaN(payout) ? request.rope().length() : payout;
    }

    /** Copy a bounded world-space polyline on demand. */
    public List<Vector3d> ropePoints(int maxPoints) {
        service.checkAccess();
        return binding == null || request.rope() == null ? List.of() : binding.points(maxPoints);
    }

    public JointRef stopReel() {
        double length = ropeLength();
        return edit(j -> j.reel(length, j.rope().speed()));
    }

    Joint snapshot() {
        if (temporary()) return pull.target;
        if (request.rope() == null || Double.isNaN(payout) || payout == request.rope().length())
            return request;
        return request.rope(request.rope().at(payout));
    }

    /** True for independent collision exclusions managed through CollisionGroups. */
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
        if (store != null) store.sources(key.slot(), exclusions);
    }

    public Optional<Attraction> attraction() {
        return temporary() ? Optional.of(pull.settings) : Optional.empty();
    }

    public boolean temporary() {
        return pull != null;
    }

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
        Vector3d v = a.frame().transformInverse(b.point().sub(a.point()));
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

    public JointRef hold() {
        if (phase() != Phase.ACTIVE) throw Diagnostic.state("inactive_joint", "Wait for ACTIVE");
        return edit(j -> j.hold(travel().position()));
    }

    public JointRef edit(UnaryOperator<Joint> change) {
        service.checkMutation();
        if (phase() == Phase.REMOVED) throw Diagnostic.state("removed_joint", "Removed joint");
        return service.declare(key, change.apply(request));
    }

    public void remove() {
        service.remove(this, diagnostic());
    }

    /**
     * Opt in per live reference. Zero attempts disables automatic retries. Success resets the
     * budget.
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

    /** Retry the same declaration and key, including its original weld target. */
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

    @Override
    protected void onRemoved() {
        if (retryLimit > 0) service.scheduler.watchRetries(this, false);
        service.scheduler.cancelRetry(this);
        service.archives.forget(this);
        if (pending != null) pending.cancel();
    }

    @Override
    protected boolean retryWhenPresent() {
        return pending == null;
    }

    @Override
    protected boolean valid() {
        return binding != null && binding.valid();
    }

    @Override
    protected void discard() {
        binding = null;
        if (alignment != null) alignment.discard();
    }

    @Override
    protected void detach() {
        if (alignment != null) alignment.release();
        if (binding == null) return;
        var previous = binding;
        binding = null;
        previous.remove();
        service.counters.released++;
    }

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
                if (archive != null) archive.put(key.slot(), request);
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
