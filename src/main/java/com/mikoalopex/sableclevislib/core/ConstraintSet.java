package com.mikoalopex.sableclevislib.core;

import com.mojang.logging.LogUtils;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;

import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Server-thread lifecycle for keyed resources. Subclasses supply the policy for creating and
 * updating one entry. Structural edits belong outside physics steps.
 */
public abstract class ConstraintSet<K, E extends ConstraintSet.Entry<K>> {
    public enum Phase {
        QUEUED,
        WAITING,
        ACTIVE,
        FAILED,
        REMOVED
    }

    /** A step can continue, request an update or release its entry at tick end. */
    public enum StepResult {
        CONTINUE,
        APPLY,
        RELEASE
    }

    /** Created has a null previous phase. Events are delivered after the level flush. */
    public record Change<K>(K key, UUID first, UUID second, Phase previous, Phase current) {}

    public interface Subscription extends AutoCloseable {
        @Override
        void close();
    }

    public abstract static class Entry<K> {
        protected final K key;
        final ConstraintSet<K, ?> owner;
        UUID first, second;
        Phase phase = Phase.QUEUED;
        Diagnostic diagnostic;
        RuntimeException failure;

        /** A body was unloaded, or the last step requested a tick-end update. */
        protected boolean invalidated;

        protected StepResult completion = StepResult.CONTINUE;

        protected Entry(ConstraintSet<K, ?> owner, K key) {
            this.owner = owner;
            this.key = Objects.requireNonNull(key);
        }

        public K key() {
            return key;
        }

        /** UUID of the first declared body, or null for ground. */
        public final UUID firstBody() {
            return first;
        }

        /** UUID of the second declared body, or null for ground. */
        public final UUID secondBody() {
            return second;
        }

        public final Phase phase() {
            return phase;
        }

        public final String error() {
            return diagnostic == null ? "" : diagnostic.message();
        }

        /** Most recent failure, or null if none has occurred since the last submission. */
        public final Diagnostic diagnostic() {
            return diagnostic;
        }

        /** Commit a declaration at tick end. Call activate, waitForBodies or schedule. */
        protected abstract void apply();

        protected abstract boolean valid();

        protected abstract void detach();

        /** Forget scene-owned handles without calling them after scene destruction. */
        protected abstract void discard();

        /** Structural changes are deferred until the physics loop finishes. */
        protected abstract StepResult step(double dt);

        protected void onRemoved() {}

        protected boolean retryWhenPresent() {
            return true;
        }

        void queue() {
            phase = Phase.QUEUED;
            diagnostic = null;
            failure = null;
            completion = StepResult.CONTINUE;
        }
    }

    protected final ServerLevel level;
    protected ServerSubLevelContainer observed;
    private SubLevelPhysicsSystem scene;
    private final Map<K, E> entries = new LinkedHashMap<>();
    private final Map<UUID, Set<E>> byBody = new HashMap<>();
    private final Set<E> dirty = new LinkedHashSet<>(), controlled = new LinkedHashSet<>();
    private final LinkedHashSet<E> inspection = new LinkedHashSet<>();
    private final List<Consumer<Change<K>>> listeners = new ArrayList<>();
    private final List<Change<K>> changes = new ArrayList<>();
    private boolean closed;
    private long topology;

    public final long topologyRevision() {
        check();
        return topology + membership;
    }

    private long membership, tickNanos, controllerNanos, controllerSteps;

    protected ConstraintSet(ServerLevel level) {
        this.level = Objects.requireNonNull(level);
    }

    protected static <T extends ConstraintSet<?, ?>> T service(
            ServerLevel level, Class<T> type, Function<ServerLevel, T> factory) {
        return PhysicsWorld.service(level, type, factory);
    }

    protected final void check() {
        if (closed || !level.getServer().isSameThread())
            throw Diagnostic.state("inactive_level", "Inactive level or wrong thread");
    }

    protected final void checkEdit() {
        check();
        if (PhysicsWorld.stepping())
            throw Diagnostic.state("physics_edit", "Cannot edit constraints inside a physics step");
    }

    /** Counts additions and removals only. Does not track endpoint, parameter or state changes. */
    public final long membershipRevision() {
        check();
        return membership;
    }

    public final long lastUpdateNanos() {
        return tickNanos;
    }

    protected final long controllerNanos() {
        return controllerNanos;
    }

    protected final long controllerSteps() {
        return controllerSteps;
    }

    protected final E lookup(K key) {
        check();
        return entries.get(key);
    }

    protected final Collection<E> all() {
        check();
        return Collections.unmodifiableCollection(entries.values());
    }

    public final List<E> connected(UUID id) {
        check();
        return List.copyOf(byBody.getOrDefault(id, Set.of()));
    }

    /** Detached membership, live entries. Predicates must not mutate the service. */
    public final List<E> snapshot(Predicate<? super E> include) {
        check();
        return entries.values().stream().filter(include).toList();
    }

    /** Ground is available. An absent body is never silently converted to ground. */
    public final boolean loaded(E ref) {
        check();
        if (ref.owner != this || ref.phase == Phase.REMOVED) return false;
        var container = SubLevelContainer.getContainer(level);
        return container != null
                && NativePair.present(container, ref.first)
                && NativePair.present(container, ref.second);
    }

    public final Subscription listen(Consumer<Change<K>> listener) {
        check();
        listeners.add(Objects.requireNonNull(listener));
        return () -> {
            if (!closed) {
                check();
                listeners.remove(listener);
            }
        };
    }

    private void transition(E ref, Phase old) {
        if (!listeners.isEmpty() && old != ref.phase)
            changes.add(new Change<>(ref.key, ref.first, ref.second, old, ref.phase));
    }

    private void notifyChanges() {
        if (changes.isEmpty()) return;
        var events = List.copyOf(changes);
        changes.clear();
        var observers = List.copyOf(listeners);
        for (var event : events)
            for (var listener : observers) {
                try {
                    listener.accept(event);
                } catch (RuntimeException ex) {
                    LogUtils.getLogger().warn("Clevis listener failed for {}", event.key(), ex);
                }
            }
    }

    protected final void submit(E ref, UUID first, UUID second) {
        checkEdit();
        if (ref.owner != this || ref.phase == Phase.REMOVED || Objects.equals(first, second))
            throw Diagnostic.invalid("invalid_entry", "Invalid entry or endpoints");
        var existing = entries.putIfAbsent(ref.key, ref);
        if (existing == null) {
            membership++;
            inspection.addLast(ref);
        } else if (existing != ref)
            throw Diagnostic.invalid("constraint_key_taken", "Occupied constraint key");
        if (!Objects.equals(first, ref.first) || !Objects.equals(second, ref.second)) {
            if (existing != null) topology++;
            index(ref, false);
            ref.first = first;
            ref.second = second;
            index(ref, true);
        }
        if (existing == null) transition(ref, null);
        schedule(ref);
    }

    protected final void schedule(E ref) {
        checkEdit();
        enqueue(ref);
    }

    private void enqueue(E ref) {
        if (ref.phase == Phase.REMOVED) return;
        Phase old = ref.phase;
        ref.queue();
        transition(ref, old);
        dirty.add(ref);
    }

    protected final void activate(E ref, boolean dynamic) {
        checkEdit();
        ref.completion = StepResult.CONTINUE;
        Phase old = ref.phase;
        ref.phase = Phase.ACTIVE;
        transition(ref, old);
        if (dynamic) controlled.add(ref);
        else controlled.remove(ref);
    }

    protected final void waitForBodies(E ref) {
        checkEdit();
        controlled.remove(ref);
        Phase old = ref.phase;
        ref.phase = Phase.WAITING;
        transition(ref, old);
    }

    protected final void retire(E ref, Diagnostic reason) {
        checkEdit();
        unregister(ref, reason, true);
    }

    private boolean unregister(E ref, Diagnostic reason, boolean deferDetach) {
        if (!entries.remove(ref.key, ref)) return false;
        membership++;
        controlled.remove(ref);
        inspection.remove(ref);
        index(ref, false);
        Phase old = ref.phase;
        ref.phase = Phase.REMOVED;
        transition(ref, old);
        ref.diagnostic = reason;
        if (deferDetach) dirty.add(ref);
        ref.onRemoved();
        return true;
    }

    private void index(E ref, boolean add) {
        index(ref.first, ref, add);
        index(ref.second, ref, add);
    }

    private void index(UUID id, E ref, boolean add) {
        if (id == null) return;
        if (add) byBody.computeIfAbsent(id, ignored -> new HashSet<>()).add(ref);
        else {
            var refs = byBody.get(id);
            if (refs != null && refs.remove(ref) && refs.isEmpty()) byBody.remove(id);
        }
    }

    final void added(UUID id) {
        for (var ref : byBody.getOrDefault(id, Set.of())) schedule(ref);
    }

    final void removed(UUID id, boolean permanent) {
        for (var ref : connected(id)) {
            if (permanent) retire(ref, null);
            else {
                ref.invalidated = true;
                schedule(ref);
            }
        }
    }

    final void advance(double dt) {
        if (controlled.isEmpty()) return;
        long start = System.nanoTime();
        for (var ref : controlled) {
            if (ref.phase != Phase.ACTIVE
                    || ref.failure != null
                    || ref.completion != StepResult.CONTINUE) continue;
            try {
                if (!ref.valid()) {
                    enqueue(ref);
                    continue;
                }
                ref.completion = Objects.requireNonNull(ref.step(dt));
                controllerSteps++;
                if (ref.completion != StepResult.CONTINUE) dirty.add(ref);
            } catch (RuntimeException ex) {
                ref.failure = ex;
                dirty.add(ref);
            }
        }
        controllerNanos += System.nanoTime() - start;
    }

    protected void beforeFlush() {}

    protected void onClose() {}

    final void flush(ServerSubLevelContainer container, SubLevelPhysicsSystem current) {
        if (observed != container || scene != current) {
            observed = container;
            scene = current;
            controlled.clear();
            for (var ref : dirty) if (ref.phase == Phase.REMOVED) ref.discard();
            for (var ref : entries.values()) {
                ref.discard();
                schedule(ref);
            }
        }
        if (entries.isEmpty() && dirty.isEmpty()) {
            tickNanos = 0;
            return;
        }
        long start = System.nanoTime();
        beforeFlush();
        if (level.getGameTime() % 10 == 0) {
            for (int i = Math.min(32, inspection.size()); i > 0; i--) {
                E ref = inspection.removeFirst();
                inspection.addLast(ref);
                if (ref.phase == Phase.ACTIVE
                        && ref.completion == StepResult.CONTINUE
                        && ref.failure == null) {
                    try {
                        if (!ref.valid()) schedule(ref);
                    } catch (RuntimeException ex) {
                        ref.failure = ex;
                        dirty.add(ref);
                    }
                } else if (ref.phase == Phase.WAITING
                        && ref.retryWhenPresent()
                        && NativePair.present(container, ref.first)
                        && NativePair.present(container, ref.second)) schedule(ref);
            }
        }
        if (!dirty.isEmpty()) {
            var batch = List.copyOf(dirty);
            dirty.clear();
            for (var ref : batch) {
                try {
                    if (ref.phase == Phase.REMOVED) ref.detach();
                    else if (ref.completion == StepResult.RELEASE) {
                        if (unregister(ref, null, false)) ref.detach();
                    } else {
                        if (ref.failure != null) throw ref.failure;
                        ref.apply();
                    }
                } catch (RuntimeException ex) {
                    controlled.remove(ref);
                    try {
                        ref.detach();
                    } catch (RuntimeException cleanup) {
                        if (cleanup != ex) ex.addSuppressed(cleanup);
                    }
                    if (ref.phase != Phase.REMOVED) {
                        Phase old = ref.phase;
                        ref.phase = Phase.FAILED;
                        transition(ref, old);
                    }
                    ref.diagnostic = Diagnostic.from(ex);
                    ref.failure = null;
                    LogUtils.getLogger().warn("Cannot apply constraint {}", ref.key, ex);
                }
            }
        }
        notifyChanges();
        tickNanos = System.nanoTime() - start;
    }

    final void shutdown() {
        closed = true;
        changes.clear();
        listeners.clear();
        for (var ref : dirty) if (ref.phase == Phase.REMOVED) ref.discard();
        for (var ref : entries.values()) {
            ref.discard();
            ref.phase = Phase.REMOVED;
        }
        entries.clear();
        controlled.clear();
        dirty.clear();
        byBody.clear();
        inspection.clear();
        observed = null;
        scene = null;
        onClose();
    }
}
