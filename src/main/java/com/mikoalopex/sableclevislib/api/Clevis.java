package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.ConstraintSet;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;

/**
 * Convenience API for composed joints, assembly and owner-specific storage. One service per server
 * level. Declare on the server thread, outside physics callbacks. Changes coalesce until the end of
 * the level tick. Persistence is opt-in per owner.
 */
public final class Clevis extends ConstraintSet<Clevis.Key, JointRef> {

    public record Key(ResourceLocation owner, String slot) {
        public static Key of(ResourceLocation owner, UUID id) {
            return new Key(owner, id.toString());
        }

        public static Key fresh(ResourceLocation owner) {
            return of(owner, UUID.randomUUID());
        }

        public Optional<UUID> uuid() {
            try {
                var id = UUID.fromString(slot);
                return id.toString().equals(slot) ? Optional.of(id) : Optional.empty();
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }

        public Key {
            Objects.requireNonNull(owner);
            if (slot == null || slot.isBlank())
                throw Diagnostic.invalid("empty_slot", "Empty slot");
        }
    }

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

    public static Clevis in(ServerLevel level) {
        return service(level, Clevis.class, Clevis::new);
    }

    @Override
    protected void onClose() {
        scheduler.clear();
        archives.clear();
    }

    /** The temporary request participates in ordinary queries and removal, never in the archive. */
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

    @Override
    protected void beforeFlush() {
        scheduler.flush();
        archives.flush();
    }

    public record Work(long nanos, long steps, long frames, long motors, long transitions) {}

    public Work work() {
        check();
        return new Work(
                controllerNanos(),
                controllerSteps(),
                counters.frameChanges,
                counters.motorChanges,
                counters.transitionSteps);
    }

    public record Travel(double position, double deviation) {}

    /** Names are owner-local slots. Occupied slots are never replaced. */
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
     * Open once per server level before declaring any of this owner's joints. Use a dedicated,
     * stable name. Loaded joints wait for missing bodies.
     */
    public void persist(ResourceLocation owner, String name) {
        checkEdit();
        archives.open(this, owner, name);
    }

    public List<JointRef> owned(ResourceLocation owner) {
        check();
        return all().stream().filter(ref -> ref.key().owner().equals(owner)).toList();
    }

    /** Capture just this owner's declarations. Call on demand, outside physics steps. */
    public ConnectionGraph graph(ResourceLocation owner) {
        return ConnectionGraph.capture(owned(Objects.requireNonNull(owner)));
    }

    /** In-place connection. The first pick supplies the common pivot and the zero pose. */
    public JointRef connect(Key key, Anchor first, Anchor second, JointActions motion) {
        checkEdit();
        return create(
                key, Mount.shared(first, second).bind(level, motion::between).contacts(false));
    }

    /** Install one joint after the requested weld pose has been verified. */
    public JointRef weld(Key key, Anchor first, Anchor second, Weld settings, JointActions motion) {
        return assemble(
                key, first, second, settings, (a, b) -> motion.between(a, b).contacts(false));
    }

    /**
     * Align the moving body once, then bind the two selected points. Ground is always stationary.
     */
    public JointRef weld(Key key, Anchor first, Anchor second, Weld settings) {
        return assemble(key, first, second, settings, (a, b) -> Joints.fixed(a, b).contacts(false));
    }

    /**
     * Align the two picks once, then attach the requested joint. The factory receives the final
     * solver frames in base/moving order. It must be pure and keep both frames. Motion axes are
     * selected independently of the installation pose. Only the finished joint survives a reload.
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

    /** Insert only. Use declare for explicit replacement. */
    public JointRef create(Key key, Joint request) {
        checkEdit();
        if (lookup(key) != null) throw Diagnostic.invalid("occupied_key", "Occupied key %s", key);
        return declare(key, request);
    }

    public CollisionGroups collisions(ResourceLocation owner) {
        check();
        return new CollisionGroups(this, level, Objects.requireNonNull(owner));
    }

    public JointSelection select(ResourceLocation owner) {
        return JointSelection.owned(this, level, owner);
    }

    public Optional<JointRef> find(ResourceLocation owner, UUID id) {
        return find(Key.of(owner, id));
    }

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

    public Optional<JointRef> find(Key key) {
        return Optional.ofNullable(lookup(key));
    }

    public void removeOwned(ResourceLocation owner) {
        check();
        for (JointRef ref : List.copyOf(all())) if (ref.key().owner().equals(owner)) ref.remove();
    }

    /** Diagnostic snapshot, computed only on demand. Released includes invalidated bindings. */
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
