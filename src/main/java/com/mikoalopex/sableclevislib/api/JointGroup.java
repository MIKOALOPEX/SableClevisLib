package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mikoalopex.sableclevislib.core.Diagnostic;
import com.mojang.logging.LogUtils;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Handle for a group of declarations created atomically for one owner. Members are keyed by
 * owner-local slot. Initial creation succeeds or rolls back as a unit. After activation each member
 * has an independent lifecycle. Live operations require the owning service's server thread.
 */
public final class JointGroup {
    private final Clevis service;
    private final Map<String, JointRef> members;
    private Diagnostic failure;
    private boolean cancelled;
    private Activation activation;

    private record Activation(List<JointGroup> groups, Runnable ready, Runnable undo) {}

    JointGroup(Clevis service, Map<String, JointRef> members) {
        this.service = service;
        this.members = Collections.unmodifiableMap(members);
    }

    /**
     * Returns an unmodifiable view of the member references keyed by owner-local slot.
     *
     * @return unmodifiable slot-to-reference map
     */
    public Map<String, JointRef> members() {
        return members;
    }

    /**
     * Returns the diagnostic that caused this group to roll back, or {@code null} when no group
     * failure has occurred.
     *
     * @return rollback diagnostic, or {@code null}
     */
    public Diagnostic failure() {
        return failure;
    }

    /**
     * Removes every member reference. Members already removed are unaffected. This does not change
     * the recorded group failure.
     *
     * @throws IllegalStateException if called off the server thread, after the service closes, or
     *     inside a physics step
     */
    public void remove() {
        members.values().forEach(JointRef::remove);
    }

    /**
     * Links pending groups in one service for an atomic first activation. The ready action runs
     * once with active references. Throwing from it rolls the batch back. The undo action runs once
     * on cancellation, missing endpoints at flush, activation failure or service shutdown. At
     * shutdown the service is closed, so undo must not rely on service access. Neither action runs
     * on later removals.
     *
     * @param groups non-empty list of distinct pending groups in this level
     * @param ready server-thread action after all native bindings are installed
     * @param undo server-thread compensation for external state
     * @throws IllegalArgumentException for empty, duplicate or mixed-service groups
     * @throws IllegalStateException for invalid mutation timing or groups no longer available
     * @throws NullPointerException if any argument or element is null
     */
    public static void coordinate(List<JointGroup> groups, Runnable ready, Runnable undo) {
        var activation =
                new Activation(
                        List.copyOf(groups),
                        Objects.requireNonNull(ready),
                        Objects.requireNonNull(undo));
        groups = activation.groups;
        if (groups.isEmpty() || new HashSet<>(groups).size() != groups.size())
            throw new IllegalArgumentException("Expected distinct pending groups");
        var service = groups.getFirst().service;
        service.checkMutation();
        for (var group : groups) {
            if (group.service != service)
                throw new IllegalArgumentException("Different joint services");
            if (group.activation != null
                    || group.cancelled
                    || group.members.values().stream().anyMatch(ref -> ref.pending != group))
                throw new IllegalStateException("Group is no longer available for coordination");
        }
        for (var group : groups) group.activation = activation;
        service.coordinated.add(groups.getFirst());
    }

    private void finish(Activation batch, boolean failed) {
        service.coordinated.remove(batch.groups.getFirst());
        for (var group : batch.groups) group.activation = null;
        if (failed) {
            try {
                batch.undo.run();
            } catch (RuntimeException ex) {
                LogUtils.getLogger().warn("Joint rollback callback failed", ex);
            }
        }
    }

    void abandon() {
        if (activation != null) finish(activation, true);
    }

    void cancel() {
        if (cancelled) return;
        cancelled = true;
        if (activation != null) {
            fail(activation, Diagnostic.of("group_cancelled", "Group cancelled before activation"));
            return;
        }
        // Wake waiting peers so that cancelling one member rolls back the whole pending group.
        for (var ref : members.values()) if (ref.phase() != Phase.REMOVED) service.queue(ref);
    }

    void activate() {
        var batch = activation;
        var groups = batch == null ? List.of(this) : batch.groups;
        try {
            for (var group : groups) {
                if (group.cancelled) {
                    fail(
                            batch,
                            Diagnostic.of("group_cancelled", "Group cancelled before activation"));
                    return;
                }
                for (var ref : group.members.values()) {
                    if (!service.loaded(ref)) {
                        if (batch != null)
                            throw Diagnostic.state("group_endpoint", "Missing group endpoint");
                        for (var peer : groups)
                            for (var member : peer.members.values()) service.waiting(member);
                        return;
                    }
                }
            }
            for (var group : groups) {
                for (var ref : group.members.values()) {
                    ref.commit();
                    if (ref.phase() != Phase.ACTIVE)
                        throw Diagnostic.state("group_endpoint", "Missing group endpoint");
                }
            }
            for (var group : groups) {
                for (var ref : group.members.values()) {
                    ref.pending = null;
                    var archive = service.archives.get(ref.key().owner());
                    if (archive != null) ref.publish(archive);
                }
            }
            if (batch != null) {
                batch.ready.run();
                finish(batch, false);
            }
        } catch (RuntimeException ex) {
            fail(batch, Diagnostic.from(ex));
            LogUtils.getLogger().warn("Cannot create joint group {}", members.keySet(), ex);
        }
    }

    private void fail(Activation batch, Diagnostic reason) {
        if (batch == null) rollback(reason);
        else {
            for (var group : batch.groups) group.rollback(reason);
            finish(batch, true);
        }
    }

    void rollback(Diagnostic reason) {
        failure = reason;
        for (var ref : members.values()) {
            ref.pending = null;
            service.remove(ref, reason);
            try {
                ref.detach();
            } catch (RuntimeException ex) {
                LogUtils.getLogger().warn("Group cleanup failed {}", ref.key(), ex);
            }
        }
    }
}
