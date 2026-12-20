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
 * Manages keyed resources on the server thread for one level. A service coalesces edits at the end
 * of the level tick. During physics callbacks, update only the borrowed native state and return a
 * {@link StepResult} to request structural changes.
 *
 * @param <K> stable key type with value equality
 * @param <E> entry type owned by this service
 */
public abstract class ConstraintSet<K, E extends ConstraintSet.Entry<K>> {
    /** Current state of a declaration, independent of the lifetime of any native handle. */
    public enum Phase {
        /** Submitted for a tick-end update. */
        QUEUED,
        /** Kept for a later attempt, typically while an endpoint is unloaded. */
        WAITING,
        /** Applied successfully. The requested motion or alignment may still be in progress. */
        ACTIVE,
        /** A runtime failure interrupted application or control. Inspect the entry diagnostic. */
        FAILED,
        /** No longer registered. The same entry cannot be resubmitted. */
        REMOVED
    }

    /**
     * Action requested by a physics callback. Pending actions suspend further steps until the
     * service flushes.
     */
    public enum StepResult {
        /** Keep stepping without scheduling an update. */
        CONTINUE,
        /** Run the entry's apply hook at flush time. */
        APPLY,
        /** Unregister and detach normally at flush time, without reporting a failure. */
        RELEASE
    }

    /**
     * A recorded phase transition delivered after the batch is processed. The entry may have
     * advanced again by delivery time.
     *
     * @param <K> service key type
     * @param key identifier of the declaration
     * @param first first body UUID or null for ground
     * @param second second body UUID or null for ground
     * @param previous previous phase or null for initial registration
     * @param current phase reached by this transition
     */
    public record Change<K>(K key, UUID first, UUID second, Phase previous, Phase current) {}

    /** Server-thread registration for phase changes. The level also releases it on shutdown. */
    public interface Subscription extends AutoCloseable {
        /**
         * Unsubscribes from future batches. A batch already being delivered uses its original
         * listeners.
         *
         * @throws IllegalStateException if called off the server thread while the service is open
         */
        @Override
        void close();
    }

    /**
     * One declaration managed by its owning service. Read the entry on the server thread.
     * Implementations must distinguish releasing live handles from forgetting a destroyed scene.
     *
     * @param <K> stable key type
     */
    public abstract static class Entry<K> {
        /** Identifier used for the lifetime of this entry. */
        protected final K key;

        final ConstraintSet<K, ?> owner;
        UUID first, second;
        Phase phase = Phase.QUEUED;
        Diagnostic diagnostic;
        RuntimeException failure;

        /**
         * Set after a temporary body unload. Clear after handling stale resources during
         * application.
         */
        protected boolean invalidated;

        /**
         * Pending action returned by the last successful step. Activation resets it to continue.
         */
        protected StepResult completion = StepResult.CONTINUE;

        /**
         * Creates an unregistered entry. The owner must submit it with two distinct endpoints.
         *
         * @param owner service responsible for this entry
         * @param key stable identifier within the service
         * @throws NullPointerException if the key is null
         */
        protected Entry(ConstraintSet<K, ?> owner, K key) {
            this.owner = owner;
            this.key = Objects.requireNonNull(key);
        }

        /**
         * Identifies this declaration within its service.
         *
         * @return the key supplied at construction
         */
        public K key() {
            return key;
        }

        /**
         * Reads the first declared endpoint.
         *
         * @return the body UUID or null for ground or an unsubmitted entry
         */
        public final UUID firstBody() {
            return first;
        }

        /**
         * Reads the second declared endpoint.
         *
         * @return the body UUID or null for ground or an unsubmitted entry
         */
        public final UUID secondBody() {
            return second;
        }

        /**
         * Reads the latest state without forcing a flush.
         *
         * @return current phase
         */
        public final Phase phase() {
            return phase;
        }

        /**
         * Returns the developer-facing description. Use {@link #diagnostic()} for programmatic
         * handling.
         *
         * @return the current diagnostic message or an empty string
         */
        public final String error() {
            return diagnostic == null ? "" : diagnostic.message();
        }

        /**
         * Reads the last failure or removal reason. Queueing clears earlier diagnostics.
         *
         * @return the current diagnostic or null if none is recorded
         */
        public final Diagnostic diagnostic() {
            return diagnostic;
        }

        /**
         * Commits the declaration at tick end. Ask the owner to activate, wait, reschedule or
         * retire the entry. A runtime failure triggers cleanup and a diagnostic.
         */
        protected abstract void apply();

        /**
         * Checks whether the live binding still belongs to a usable scene. Do not edit the service
         * here.
         *
         * @return true to keep using the current binding, false to request reapplication
         */
        protected abstract boolean valid();

        /**
         * Releases live resources at a safe boundary. Tolerate repeated calls and partial
         * initialization, including cleanup after a failed application.
         */
        protected abstract void detach();

        /**
         * Forgets all scene-owned references without invoking handles. Called on scene replacement
         * and service shutdown.
         */
        protected abstract void discard();

        /**
         * Advances an active dynamic entry during physics. Do not edit service membership. A
         * runtime failure is processed at the next flush.
         *
         * @param dt duration of this physics step in seconds
         * @return a non-null continuation, update or normal release request
         */
        protected abstract StepResult step(double dt);

        /**
         * Called after unregistering an entry, before native cleanup. Service shutdown uses
         * discarding instead.
         */
        protected void onRemoved() {}

        /**
         * Controls periodic retries for a waiting entry. Body load events can also reschedule it.
         *
         * @return true by default to retry when both endpoints are available
         */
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

    /** Server level that owns the service. */
    protected final ServerLevel level;

    /** Current Sable container, null before the first flush and after shutdown. */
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

    /**
     * Tracks membership and endpoint changes. Phase and parameter edits alone do not advance it.
     *
     * @return service-local revision for invalidating topology caches
     * @throws IllegalStateException if the level is closed or the caller is off the server thread
     */
    public final long topologyRevision() {
        check();
        return topology + membership;
    }

    private long membership, tickNanos, controllerNanos, controllerSteps;

    /**
     * Constructs a level-local service. Register through the service factory to receive tick
     * events.
     *
     * @param level owning server level
     * @throws NullPointerException if the level is null
     */
    protected ConstraintSet(ServerLevel level) {
        this.level = Objects.requireNonNull(level);
    }

    /**
     * Obtains one service per level and concrete service class on the server thread.
     *
     * @param <T> concrete service type
     * @param level target server level
     * @param type service class used as registry key
     * @param factory constructs a non-null service for the supplied level on first use
     * @return existing or newly registered service
     * @throws IllegalStateException if called off the server thread
     * @throws IllegalArgumentException if the factory returns a service for another level
     */
    protected static <T extends ConstraintSet<?, ?>> T service(
            ServerLevel level, Class<T> type, Function<ServerLevel, T> factory) {
        return PhysicsWorld.service(level, type, factory);
    }

    /**
     * Checks that server-side access is still valid.
     *
     * @throws IllegalStateException if the level is closed or the caller is off the server thread
     */
    protected final void check() {
        if (closed || !level.getServer().isSameThread())
            throw Diagnostic.state("inactive_level", "Inactive level or wrong thread");
    }

    /**
     * Checks that structural edits are safe.
     *
     * @throws IllegalStateException if closed, off the server thread or inside a physics step
     */
    protected final void checkEdit() {
        check();
        if (PhysicsWorld.stepping())
            throw Diagnostic.state("physics_edit", "Cannot edit constraints inside a physics step");
    }

    /**
     * Counts additions and removals independently of endpoint or parameter edits.
     *
     * @return service-local membership revision
     * @throws IllegalStateException if the level is closed or the caller is off the server thread
     */
    public final long membershipRevision() {
        check();
        return membership;
    }

    /**
     * Reads the duration of the most recent level flush, including notifications.
     *
     * @return elapsed nanoseconds, or zero before the first update or after an empty flush
     */
    public final long lastUpdateNanos() {
        return tickNanos;
    }

    /**
     * Reads accumulated controller work across physics steps.
     *
     * @return elapsed nanoseconds since service creation
     */
    protected final long controllerNanos() {
        return controllerNanos;
    }

    /**
     * Counts successful entry step calls across all active controllers.
     *
     * @return cumulative invocation count
     */
    protected final long controllerSteps() {
        return controllerSteps;
    }

    /**
     * Looks up an entry in any registered phase.
     *
     * @param key service-local identifier
     * @return the entry or null if absent
     * @throws IllegalStateException if the level is closed or the caller is off the server thread
     */
    protected final E lookup(K key) {
        check();
        return entries.get(key);
    }

    /**
     * Exposes a live, read-only collection. Avoid membership edits during iteration.
     *
     * @return registered entries in insertion order
     * @throws IllegalStateException if the level is closed or the caller is off the server thread
     */
    protected final Collection<E> all() {
        check();
        return Collections.unmodifiableCollection(entries.values());
    }

    /**
     * Queries the index of both declared endpoints, including waiting and failed entries.
     *
     * @param id body UUID, ground is not indexed
     * @return immutable list of matching live entries, empty for null
     * @throws IllegalStateException if the level is closed or the caller is off the server thread
     */
    public final List<E> connected(UUID id) {
        check();
        return List.copyOf(byBody.getOrDefault(id, Set.of()));
    }

    /**
     * Captures membership while retaining references to live entries.
     *
     * @param include non-mutating selection predicate
     * @return immutable list of matches in registration order
     * @throws NullPointerException if the predicate is null
     * @throws IllegalStateException if the level is closed or the caller is off the server thread
     */
    public final List<E> snapshot(Predicate<? super E> include) {
        check();
        return entries.values().stream().filter(include).toList();
    }

    /**
     * Checks availability, independently of activation. Ground needs no body. Missing UUIDs are
     * never interpreted as ground.
     *
     * @param ref entry to inspect
     * @return true for an owned, non-removed entry whose container and endpoints are present
     * @throws NullPointerException if the entry is null
     * @throws IllegalStateException if the level is closed or the caller is off the server thread
     */
    public final boolean loaded(E ref) {
        check();
        if (ref.owner != this || ref.phase == Phase.REMOVED) return false;
        var container = SubLevelContainer.getContainer(level);
        return container != null
                && NativePair.present(container, ref.first)
                && NativePair.present(container, ref.second);
    }

    /**
     * Registers a server-thread listener for phase transitions delivered after updates. Runtime
     * exceptions from one listener do not prevent delivery to others.
     *
     * @param listener consumer of phase changes
     * @return registration to close when no longer needed
     * @throws NullPointerException if the listener is null
     * @throws IllegalStateException if the level is closed or the caller is off the server thread
     */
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

    /**
     * Registers or rebinds an entry and queues it for application. Reuse the same entry when
     * updating an existing key.
     *
     * @param ref entry owned by this service
     * @param first first UUID or null for ground
     * @param second distinct second UUID or null for ground
     * @throws IllegalArgumentException for foreign or removed entries, occupied keys or equal
     *     endpoints
     * @throws IllegalStateException if closed, off the server thread or inside a physics step
     */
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

    /**
     * Requeues an owned, registered entry and clears its previous diagnostic. Repeated requests
     * coalesce until the next batch. Removed entries are ignored.
     *
     * @param ref entry to update
     * @throws IllegalStateException if closed, off the server thread or inside a physics step
     */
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

    /**
     * Marks an applied entry active and resets its pending step action.
     *
     * @param ref registered entry with a live binding
     * @param dynamic true to invoke the entry on physics steps
     * @throws IllegalStateException if closed, off the server thread or inside a physics step
     */
    protected final void activate(E ref, boolean dynamic) {
        checkEdit();
        ref.completion = StepResult.CONTINUE;
        Phase old = ref.phase;
        ref.phase = Phase.ACTIVE;
        transition(ref, old);
        if (dynamic) controlled.add(ref);
        else controlled.remove(ref);
    }

    /**
     * Suspends stepping while retaining the declaration and its endpoint index. The entry must
     * first handle any obsolete resources.
     *
     * @param ref registered entry awaiting endpoints
     * @throws IllegalStateException if closed, off the server thread or inside a physics step
     */
    protected final void waitForBodies(E ref) {
        checkEdit();
        controlled.remove(ref);
        Phase old = ref.phase;
        ref.phase = Phase.WAITING;
        transition(ref, old);
    }

    /**
     * Unregisters the entry immediately and defers resource cleanup to a flush. Already
     * unregistered entries are ignored.
     *
     * @param ref entry to unregister
     * @param reason diagnostic to retain or null for normal removal
     * @throws IllegalStateException if closed, off the server thread or inside a physics step
     */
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

    /**
     * Runs before inspection and batch collection on non-empty flushes. Keep this hook short and
     * handle failures locally.
     */
    protected void beforeFlush() {}

    /**
     * Releases service-level bookkeeping after entries are discarded. The service is already
     * closed.
     */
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
