package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.ConstraintSet;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * Convenience API for composed joints, assembly and owner-specific storage. One service per server
 * level. Declare on the server thread, outside physics callbacks. Changes coalesce until the end of
 * the level tick. Persistence is opt-in per owner.
 *
 * <p>Linear distances use blocks and angles use radians. The service is closed when the level
 * unloads or the server stops.
 */
public final class Clevis extends ConstraintSet<Clevis.Key, JointRef> {

    /**
     * Identity of one declaration within an owner. The owner groups declarations and storage, and
     * the slot is an owner-local string that cannot be blank.
     *
     * @param owner owner namespace, never {@code null}
     * @param slot non-blank owner-local slot name
     */
    public record Key(ResourceLocation owner, String slot) {
        /**
         * Creates a key whose slot is the canonical string form of the supplied UUID.
         *
         * @param owner owner namespace, never {@code null}
         * @param id declaration identifier, never {@code null}
         * @return a key for the UUID slot
         * @throws NullPointerException if owner or id is {@code null}
         */
        public static Key of(ResourceLocation owner, UUID id) {
            return new Key(owner, id.toString());
        }

        /**
         * Creates a key with a random UUID slot.
         *
         * @param owner owner namespace, never {@code null}
         * @return a key with a fresh random UUID slot
         * @throws NullPointerException if owner is {@code null}
         */
        public static Key fresh(ResourceLocation owner) {
            return of(owner, UUID.randomUUID());
        }

        /**
         * Parses the slot as a UUID. Returns a UUID only when the slot is in the canonical string
         * form produced by {@link UUID#toString()}.
         *
         * @return the parsed UUID, or an empty optional when the slot is not a canonical UUID
         *     string
         */
        public Optional<UUID> uuid() {
            try {
                var id = UUID.fromString(slot);
                return id.toString().equals(slot) ? Optional.of(id) : Optional.empty();
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }

        /**
         * Creates a key and validates its components.
         *
         * @param owner owner namespace, never {@code null}
         * @param slot non-blank owner-local slot name
         * @throws NullPointerException if owner is {@code null}
         * @throws IllegalArgumentException if slot is {@code null} or blank
         */
        public Key {
            Objects.requireNonNull(owner);
            if (slot == null || slot.isBlank())
                throw Diagnostic.invalid("empty_slot", "Empty slot");
        }
    }

    /**
     * Current phase counts, cumulative binding counters and the duration of the last flush.
     *
     * @param declared number of live declarations, excluding removed entries
     * @param active number of declarations in the active phase
     * @param waiting number of declarations waiting for their endpoints
     * @param failed number of declarations in the failed phase
     * @param created cumulative number of native bindings created
     * @param released cumulative number of native bindings released, including invalidated bindings
     * @param rebuilt cumulative number of bindings recreated after an earlier binding existed
     * @param updates cumulative number of in-place binding updates
     * @param tickNanos duration of the most recent level-tick flush in nanoseconds, or zero when
     *     that flush had no entries or pending changes
     */
    public record Stats(
            int declared,
            int active,
            int waiting,
            int failed,
            long created,
            long released,
            long rebuilt,
            long updates,
            long tickNanos) {}

    final Set<JointGroup> coordinated = new HashSet<>();
    final JointArchives archives = new JointArchives();
    final JointScheduler scheduler;
    final Counters counters = new Counters();

    static final class Counters {
        long frameChanges, motorChanges, transitionSteps;
        long created, released, rebuilt, updates;
    }

    // Keep lifecycle mutations on the owning service and out of the public handle API.
    void checkAccess() {
        check();
    }

    void checkMutation() {
        checkEdit();
    }

    ServerLevel world() {
        return level;
    }

    ServerSubLevelContainer scene() {
        return observed;
    }

    void queue(JointRef ref) {
        schedule(ref);
    }

    void waiting(JointRef ref) {
        waitForBodies(ref);
    }

    void bound(JointRef ref, boolean controlled) {
        activate(ref, controlled);
    }

    void remove(JointRef ref, Diagnostic reason) {
        retire(ref, reason);
    }

    private Clevis(ServerLevel level) {
        super(level);
        scheduler = new JointScheduler(this);
    }

    /**
     * Returns the service for the supplied server level. The same instance is returned for repeated
     * calls while the level is loaded.
     *
     * @param level server level served by this instance
     * @return the level service
     * @throws IllegalStateException if called off the server thread
     * @throws NullPointerException if level is {@code null}
     */
    public static Clevis in(ServerLevel level) {
        return service(level, Clevis.class, Clevis::new);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Clears scheduled retries, tracked temporary pulls and open owner archives.
     */
    @Override
    protected void onClose() {
        for (var group : List.copyOf(coordinated)) group.abandon();
        coordinated.clear();
        scheduler.clear();
        archives.clear();
    }

    /**
     * Creates a temporary attraction. The temporary request participates in ordinary queries and
     * removal but is never archived. A stored record that could not be read still reserves its key.
     * Both anchors must be in this level and currently present. The attraction ends by expiry,
     * distance exit, endpoint loss or removal.
     *
     * @param key non-null declaration key that must not be occupied in this level
     * @param a first anchor, never {@code null}
     * @param b second anchor, never {@code null}
     * @param settings attraction settings, never {@code null}
     * @return a live temporary reference
     * @throws IllegalArgumentException if the key is already live, an anchor is outside this
     *     dimension, the anchors do not form a valid pair, the gap is not finite or exceeds {@code
     *     settings.maxDistance()}
     * @throws IllegalStateException if called off the server thread, inside a physics step, on an
     *     inactive service, for a slot reserved by an unread stored record, or when an anchor is
     *     not loaded
     * @throws NullPointerException if key, a, b or settings is {@code null}
     */
    public JointRef attract(Key key, Anchor a, Anchor b, Attraction settings) {
        checkEdit();
        if (lookup(key) != null)
            throw Diagnostic.invalid("attraction_id", "Attraction requires a new ID");
        var archive = archives.get(key.owner());
        if (archive != null) archive.checkSlot(key.slot());
        a.checkLevel(level);
        b.checkLevel(level);
        double gap =
                a.world(level)
                        .orElseThrow(() -> Diagnostic.state("a_missing", "A is not loaded"))
                        .point()
                        .distance(
                                b.world(level)
                                        .orElseThrow(
                                                () ->
                                                        Diagnostic.state(
                                                                "b_missing", "B is not loaded"))
                                        .point());
        if (!Double.isFinite(gap) || gap > settings.maxDistance())
            throw Diagnostic.invalid("attraction_range", "Out of attraction range");
        var ref = new JointRef(this, key, settings.joint(a, b, gap));
        ref.pull = new Attraction.Run(settings, gap, level.getGameTime(), ref.request());
        submit(ref, a.body(), b.body());
        scheduler.trackPull(ref);
        return ref;
    }

    /**
     * {@inheritDoc}
     *
     * <p>Flushes tracked pulls, pending automatic retries and rope payout records before deferred
     * declarations are applied.
     */
    @Override
    protected void beforeFlush() {
        scheduler.flush();
        archives.flush();
    }

    /**
     * Work counters accumulated by the service. All counters cover controller steps since this
     * service was created.
     *
     * @param nanos time spent in controller steps in nanoseconds
     * @param steps number of completed controller steps
     * @param frames native frame changes made during controller steps
     * @param motors motor writes made during controller steps
     * @param transitions path transition steps made during controller steps
     */
    public record Work(long nanos, long steps, long frames, long motors, long transitions) {}

    /**
     * Returns cumulative work counters for controller steps. The returned record is a snapshot.
     *
     * @return controller work counters
     * @throws IllegalStateException if called off the server thread or after the service closes
     */
    public Work work() {
        check();
        return new Work(
                controllerNanos(),
                controllerSteps(),
                counters.frameChanges,
                counters.motorChanges,
                counters.transitionSteps);
    }

    /**
     * Measured travel and deviation in blocks. Depending on the declaration, the position is the
     * signed linear coordinate, the path arc length, or the anchor separation. The deviation is
     * non-negative and is the transverse error, path error, range violation, rope overextension, or
     * spring distance error.
     *
     * @param position travel coordinate in blocks
     * @param deviation non-negative travel error in blocks
     */
    public record Travel(double position, double deviation) {}

    /**
     * Creates a group of declarations for one owner. Slots are owner-local and must not be occupied
     * by a live declaration or reserved by an unread stored record. Initial creation is atomic, so
     * all members roll back when any declaration or activation fails. Members stay pending until
     * the group activates together. After activation each member has an independent lifecycle.
     *
     * @param owner owner namespace, never {@code null}
     * @param requests non-empty map from owner-local slot names to valid requests
     * @return the group handle
     * @throws IllegalArgumentException if requests is empty, a slot is blank or occupied, or a
     *     request is not valid for this dimension
     * @throws IllegalStateException if called off the server thread, inside a physics step, on an
     *     inactive service, or when a slot is reserved by an unread stored record
     * @throws NullPointerException if owner, requests or a request is {@code null}
     */
    public JointGroup createGroup(ResourceLocation owner, Map<String, Joint> requests) {
        checkEdit();
        if (requests.isEmpty()) throw Diagnostic.invalid("empty_group", "Empty group");
        var archive = archives.get(owner);
        for (var entry : requests.entrySet()) {
            var key = new Key(owner, entry.getKey());
            entry.getValue().a().checkLevel(level);
            if (lookup(key) != null)
                throw Diagnostic.invalid("occupied_slot", "Occupied slot %s", key.slot());
            if (archive != null) archive.checkSlot(key.slot());
        }
        var members = new LinkedHashMap<String, JointRef>();
        var group = new JointGroup(this, members);
        try {
            requests.forEach(
                    (slot, joint) ->
                            members.put(slot, declare(new Key(owner, slot), joint, group)));
        } catch (RuntimeException ex) {
            group.rollback(Diagnostic.from(ex));
            throw ex;
        }
        return group;
    }

    /**
     * Opens persistence for one owner before any of the owner's declarations are made. The name
     * must be stable and match {@code [a-z0-9_]+}. Calling this again with the same name has no
     * effect, while a different name is rejected. Stored declarations are restored and wait for
     * missing bodies. Once open, ordinary declarations and rope payouts for the owner are saved.
     * Temporary attractions are never saved, and pending group members or weld alignments are saved
     * only after completion.
     *
     * @param owner owner namespace, never {@code null}
     * @param name stable store name matching {@code [a-z0-9_]+}
     * @throws IllegalArgumentException if name does not match the allowed pattern
     * @throws IllegalStateException if called off the server thread, inside a physics step, on an
     *     inactive service, after declarations exist for the owner, with a different store name, or
     *     when the stored file is incompatible
     * @throws NullPointerException if owner or name is {@code null}
     */
    public void persist(ResourceLocation owner, String name) {
        checkEdit();
        archives.open(this, owner, name);
    }

    /**
     * Returns live declarations owned by the supplied owner in the service's declaration order. The
     * list is an immutable snapshot and includes temporary attractions and declarations in any
     * non-removed phase. A {@code null} owner matches nothing.
     *
     * @param owner owner namespace, or {@code null} to receive an empty list
     * @return immutable list of live references for the owner
     * @throws IllegalStateException if called off the server thread or after the service closes
     */
    public List<JointRef> owned(ResourceLocation owner) {
        check();
        return all().stream().filter(ref -> ref.key().owner().equals(owner)).toList();
    }

    /**
     * Captures a connection graph of the owner's live declarations. The graph is a snapshot and
     * includes temporary attractions and unfinished records. Capture again after edits or state
     * changes.
     *
     * @param owner owner namespace, never {@code null}
     * @return immutable connection graph for the owner
     * @throws NullPointerException if owner is {@code null}
     * @throws IllegalStateException if called off the server thread or after the service closes
     */
    public ConnectionGraph graph(ResourceLocation owner) {
        return ConnectionGraph.capture(owned(Objects.requireNonNull(owner)));
    }

    /**
     * Connects two anchors in place so that their solver frames coincide at the first anchor's
     * world pose. The first anchor supplies the common pivot and zero pose. Contacts between the
     * two bodies are disabled. The first anchor still supplies the pivot when either endpoint is
     * ground.
     *
     * @param key non-null declaration key that must not be occupied in this level
     * @param first anchor supplying the common pivot and zero pose, never {@code null}
     * @param second anchor aligned to the first anchor, never {@code null}
     * @param motion motions to open from the resulting zero pose, never {@code null}
     * @return the live declaration
     * @throws IllegalArgumentException if the key is occupied, an anchor is outside this dimension,
     *     both anchors use the same body, or the motion is rejected
     * @throws IllegalStateException if called off the server thread, inside a physics step, on an
     *     inactive service, when an anchor body is not loaded, or when a slot is reserved by an
     *     unread stored record
     * @throws NullPointerException if key, first, second or motion is {@code null}
     */
    public JointRef connect(Key key, Anchor first, Anchor second, JointActions motion) {
        checkEdit();
        return create(
                key, Mount.shared(first, second).bind(level, motion::between).contacts(false));
    }

    /**
     * Starts a weld that aligns the moving side to the base and then installs the requested motion.
     * When either anchor is ground, the ground anchor is the base and the other anchor is moving.
     * Otherwise the first anchor is the base and the second is moving. Contacts between the two
     * bodies are disabled. The returned handle stays pending until alignment is verified and
     * becomes active only after the final joint is installed.
     *
     * <p>A moving body can have only one pending or failed weld alignment at a time.
     *
     * @param key non-null declaration key that must not be occupied in this level
     * @param first first picked anchor, never {@code null}
     * @param second second picked anchor, never {@code null}
     * @param settings weld motion and verification settings, never {@code null}
     * @param motion motions to install after alignment, never {@code null}
     * @return the live declaration
     * @throws IllegalArgumentException if the key is occupied, both anchors are ground, an anchor
     *     is outside this dimension, both anchors use the same body, the settings or motion are
     *     rejected, or the final joint does not use the aligned frames
     * @throws IllegalStateException if called off the server thread, inside a physics step, on an
     *     inactive service, when an anchor body is not loaded, when the moving body has a pending
     *     or failed weld alignment, or when a slot is reserved by an unread stored record
     * @throws NullPointerException if key, first, second, settings or motion is {@code null}
     */
    public JointRef weld(Key key, Anchor first, Anchor second, Weld settings, JointActions motion) {
        return assemble(
                key, first, second, settings, (a, b) -> motion.between(a, b).contacts(false));
    }

    /**
     * Starts a fixed weld that aligns the moving side to the base and keeps contacts disabled. When
     * either anchor is ground, the ground anchor is the base and the other anchor is moving.
     * Otherwise the first anchor is the base and the second is moving. The returned handle stays
     * pending until alignment is verified and becomes active only after the fixed joint is
     * installed.
     *
     * <p>A moving body can have only one pending or failed weld alignment at a time.
     *
     * @param key non-null declaration key that must not be occupied in this level
     * @param first first picked anchor, never {@code null}
     * @param second second picked anchor, never {@code null}
     * @param settings weld motion and verification settings, never {@code null}
     * @return the live declaration
     * @throws IllegalArgumentException if the key is occupied, both anchors are ground, an anchor
     *     is outside this dimension, both anchors use the same body, or a weld setting is invalid
     * @throws IllegalStateException if called off the server thread, inside a physics step, on an
     *     inactive service, when an anchor body is not loaded, when the moving body has a pending
     *     or failed weld alignment, or when a slot is reserved by an unread stored record
     * @throws NullPointerException if key, first, second or settings is {@code null}
     */
    public JointRef weld(Key key, Anchor first, Anchor second, Weld settings) {
        return assemble(key, first, second, settings, (a, b) -> Joints.fixed(a, b).contacts(false));
    }

    /**
     * Aligns two picks and installs the joint returned by the factory. When either anchor is
     * ground, the ground anchor is the base and the other anchor is moving. Otherwise the first
     * anchor is the base and the second is moving. The factory receives the final solver frames in
     * base then moving order, must be pure, and must return a fixed, rotary, or generic joint
     * without a guide that keeps both frames. Motion axes are selected independently of the
     * installation pose. Only the finished joint survives a reload. Contacts are whatever the
     * factory returns.
     *
     * <p>A moving body can have only one pending or failed weld alignment at a time.
     *
     * @param key non-null declaration key that must not be occupied in this level
     * @param first first picked anchor, never {@code null}
     * @param second second picked anchor, never {@code null}
     * @param settings weld motion and verification settings, never {@code null}
     * @param factory function from the aligned base and moving anchors to the final request, never
     *     {@code null}
     * @return the live declaration
     * @throws IllegalArgumentException if the key is occupied, both anchors are ground, an anchor
     *     is outside this dimension, both anchors use the same body, the factory result is
     *     rejected, or a weld setting is invalid
     * @throws IllegalStateException if called off the server thread, inside a physics step, on an
     *     inactive service, when an anchor body is not loaded, when the moving body has a pending
     *     or failed weld alignment, or when a slot is reserved by an unread stored record
     * @throws NullPointerException if key, first, second, settings or factory is {@code null}
     */
    public JointRef assemble(
            Key key,
            Anchor first,
            Anchor second,
            Weld settings,
            BiFunction<Anchor, Anchor, Joint> factory) {
        checkEdit();
        if (lookup(key) != null) throw Diagnostic.invalid("weld_slot", "Weld needs an empty slot");
        var base = second.isGround() ? second : first;
        var moving = second.isGround() ? first : second;
        var joint = settings.plan(level, base, moving, factory);
        for (var ref : connected(moving.body()))
            if (ref.alignment != null)
                throw ref.phase() == Phase.FAILED
                        ? Diagnostic.state(
                                "weld_retry", "Retry or remove the previous failed Weld first")
                        : Diagnostic.state(
                                "weld_in_progress", "A Weld is already in progress on this body");
        return declare(key, joint, null, new Weld.Alignment(settings));
    }

    /**
     * Inserts a new declaration. An occupied key is rejected without replacing the existing
     * declaration. Use {@code declare} for explicit replacement.
     *
     * @param key non-null declaration key that must not be occupied in this level
     * @param request valid request for this level, never {@code null}
     * @return the live declaration
     * @throws IllegalArgumentException if the key is occupied or the request belongs to another
     *     dimension
     * @throws IllegalStateException if called off the server thread, inside a physics step, on an
     *     inactive service, or when a slot is reserved by an unread stored record
     * @throws NullPointerException if key or request is {@code null}
     */
    public JointRef create(Key key, Joint request) {
        checkEdit();
        if (lookup(key) != null) throw Diagnostic.invalid("occupied_key", "Occupied key %s", key);
        return declare(key, request);
    }

    /**
     * Returns the collision request manager for one owner in this service. No records are changed
     * until a manager method is called.
     *
     * @param owner owner namespace, never {@code null}
     * @return collision manager scoped to the owner
     * @throws NullPointerException if owner is {@code null}
     * @throws IllegalStateException if called off the server thread or after the service closes
     */
    public CollisionGroups collisions(ResourceLocation owner) {
        check();
        return new CollisionGroups(this, level, Objects.requireNonNull(owner));
    }

    /**
     * Captures a selection preview of the owner's live declarations. The preview fixes membership
     * at capture and does not include later additions.
     *
     * @param owner owner namespace, never {@code null}
     * @return a new selection preview
     * @throws NullPointerException if owner is {@code null}
     * @throws IllegalStateException if called off the server thread or after the service closes
     */
    public JointSelection select(ResourceLocation owner) {
        return JointSelection.owned(this, level, owner);
    }

    /**
     * Finds the live declaration for the supplied owner and identifier. The lookup uses the
     * canonical string form of the identifier as the slot.
     *
     * @param owner owner namespace, never {@code null}
     * @param id declaration identifier, never {@code null}
     * @return the live declaration, or an empty optional when no live declaration uses the key
     * @throws NullPointerException if owner or id is {@code null}
     * @throws IllegalStateException if called off the server thread or after the service closes
     */
    public Optional<JointRef> find(ResourceLocation owner, UUID id) {
        return find(Key.of(owner, id));
    }

    /**
     * Inserts or replaces the declaration under the supplied key. An existing live reference keeps
     * its identity and is updated in place. Replacing an active or queued declaration with an equal
     * request has no effect, while failed or waiting declarations are resubmitted even for an equal
     * request. Independent collision records reject changes to their request, temporary attractions
     * reject all edits, and a pending weld rejects changes until it completes or is removed.
     *
     * @param key declaration key, never {@code null}
     * @param request valid replacement or new request, never {@code null}
     * @return the live declaration for the key
     * @throws IllegalArgumentException if the request belongs to another dimension, is rejected, or
     *     changes an independent collision record
     * @throws IllegalStateException if called off the server thread, inside a physics step, on an
     *     inactive service, for a temporary reference, for a pending weld change, or when a slot is
     *     reserved by an unread stored record
     * @throws NullPointerException if key or request is {@code null}
     */
    public JointRef declare(Key key, Joint request) {
        return declare(key, request, null);
    }

    private JointRef declare(Key key, Joint request, JointGroup group) {
        return declare(key, request, group, null);
    }

    private JointRef declare(Key key, Joint request, JointGroup group, Weld.Alignment alignment) {
        checkEdit();
        Objects.requireNonNull(key);
        request.a().checkLevel(level);
        var archive = archives.get(key.owner());
        if (archive != null) archive.checkSlot(key.slot());
        JointRef ref = lookup(key);
        if (ref == null) {
            ref = new JointRef(this, key, request);
            ref.pending = group;
            ref.alignment = alignment;
        } else {
            if (!ref.replace(request)) return ref;
        }
        if (archive != null && ref.pending == null && ref.alignment == null)
            archive.put(key.slot(), ref.snapshot());
        submit(ref, request.a().body(), request.b().body());
        return ref;
    }

    /**
     * Finds the live declaration for the supplied key. A {@code null} key is treated as absent.
     *
     * @param key declaration key, or {@code null} to receive an empty optional
     * @return the live declaration, or an empty optional when the key is not live
     * @throws IllegalStateException if called off the server thread or after the service closes
     */
    public Optional<JointRef> find(Key key) {
        return Optional.ofNullable(lookup(key));
    }

    /**
     * Removes every live declaration owned by the supplied owner. Removal cancels scheduled retries
     * and pending group creation for those references. A {@code null} owner matches nothing, and
     * repeated calls have no effect.
     *
     * @param owner owner namespace, or {@code null} to remove nothing
     * @throws IllegalStateException if called off the server thread, after the service closes, or
     *     inside a physics step while at least one declaration is removed
     */
    public void removeOwned(ResourceLocation owner) {
        check();
        for (JointRef ref : List.copyOf(all())) if (ref.key().owner().equals(owner)) ref.remove();
    }

    /**
     * Returns a diagnostic snapshot computed on demand. Phase counts describe current live
     * declarations, and the remaining counters are cumulative. Released includes invalidated
     * bindings.
     *
     * @return current service statistics
     * @throws IllegalStateException if called off the server thread or after the service closes
     */
    public Stats stats() {
        check();
        int active = 0, failed = 0, waiting = 0;
        for (var ref : all()) {
            switch (ref.phase()) {
                case ACTIVE -> active++;
                case WAITING -> waiting++;
                case FAILED -> failed++;
                default -> {}
            }
        }
        return new Stats(
                all().size(),
                active,
                waiting,
                failed,
                counters.created,
                counters.released,
                counters.rebuilt,
                counters.updates,
                lastUpdateNanos());
    }
}
