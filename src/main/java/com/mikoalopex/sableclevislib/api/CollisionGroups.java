package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Owner-local collision requests. Attached requests use the existing declaration handle.
 * Independent batches share one free declaration per body pair. A manager is scoped to one owner
 * and one service level. Methods that access live declarations require the server thread, and
 * changes are rejected inside physics steps.
 */
public final class CollisionGroups {
    /**
     * Returns the independent collision batches registered on one reference. The returned set is
     * immutable and is empty when no independent batch is registered. This method performs no
     * service or thread check.
     *
     * @param ref reference to query, never {@code null}
     * @return immutable set of independent batch identifiers
     * @throws NullPointerException if ref is {@code null}
     */
    public static Set<UUID> batches(JointRef ref) {
        return ref.exclusions();
    }

    /** Source of a collision request. */
    public enum Source {
        /** Contact flag of an existing regular declaration. */
        JOINT,
        /** Independent batch exclusions on a free body pair. */
        INDEPENDENT
    }

    static boolean independentCarrier(Joint joint) {
        return joint.kind() == Joint.Kind.FREE
                && !joint.contacts()
                && joint.drives().isEmpty()
                && joint.mount() == null
                && !joint.a().isGround()
                && !joint.b().isGround();
    }

    /**
     * Counts requested exclusions for one body pair, including queued, waiting and failed
     * declarations. This is not a world-wide contact test.
     *
     * @param joints number of attached joint exclusions for the owner and pair
     * @param batches number of independent batch exclusions for the owner and pair
     */
    public record Status(int joints, int batches) {
        /**
         * Returns whether at least one exclusion is requested.
         *
         * @return {@code true} when joints or batches is positive
         */
        public boolean excluded() {
            return joints > 0 || batches > 0;
        }
    }

    private void check(JointRef ref) {
        if (!ref.key().owner().equals(owner) || service.find(ref.key()).orElse(null) != ref)
            throw Diagnostic.invalid(
                    "exclusion_record",
                    "This collision exclusion record is outside this manager's scope");
    }

    /**
     * Counts collision exclusion requests for the pair of the supplied reference. Attached joint
     * exclusions and independent batch exclusions from this owner on the same body pair are
     * included regardless of declaration phase. The reference itself participates when it matches
     * these rules. This does not test physical contact.
     *
     * @param ref live reference owned by this manager, never {@code null}
     * @return exclusion counts for the pair
     * @throws IllegalArgumentException if ref is outside this manager's owner or is no longer live
     * @throws IllegalStateException if called off the server thread or after the service closes
     * @throws NullPointerException if ref is {@code null}
     */
    public Status status(JointRef ref) {
        check(ref);
        UUID a = ref.firstBody(), b = ref.secondBody();
        int joints = 0, batches = 0;
        for (var other : service.connected(a != null ? a : b)) {
            if (!owner.equals(other.key().owner())
                    || other.request().contacts()
                    || other.request().rope() != null
                    || other.temporary()) continue;
            if (!(Objects.equals(a, other.firstBody()) && Objects.equals(b, other.secondBody())
                    || Objects.equals(a, other.secondBody())
                            && Objects.equals(b, other.firstBody()))) continue;
            if (other.exclusions().isEmpty()) joints++;
            else batches += other.exclusions().size();
        }
        return new Status(joints, batches);
    }

    /**
     * Sets whether the supplied regular declaration disables contacts between its two bodies. A
     * change from the current contact state is submitted as an edit and takes effect at the next
     * level-tick flush. Rope declarations, temporary attractions and references with independent
     * batch exclusions are rejected. The declaration must belong to this manager's owner and still
     * be live.
     *
     * @param ref regular declaration owned by this manager, never {@code null}
     * @param excluded {@code true} to disable contacts, {@code false} to restore them
     * @return exclusion counts for the pair
     * @throws IllegalArgumentException if ref is outside this manager's owner, no longer live, or
     *     is a rope, temporary, or independent-batch declaration
     * @throws IllegalStateException if called off the server thread, after the service closes, or
     *     inside a physics step while the contact state must change
     * @throws NullPointerException if ref is {@code null}
     */
    public Status setAttached(JointRef ref, boolean excluded) {
        check(ref);
        if (ref.request().rope() != null || ref.temporary() || !ref.exclusions().isEmpty())
            throw Diagnostic.invalid(
                    "regular_required",
                    "Only regular constraints can change their attached collision exclusion");
        boolean contacts = !excluded;
        if (ref.request().contacts() != contacts) ref.edit(j -> j.contacts(contacts));
        return status(ref);
    }

    /**
     * Selects collision request records for this owner from an existing selection preview. The
     * result includes attached joint exclusions and independent batch records, excludes temporary
     * attractions and ropes, only selects records with contacts disabled, and keeps the original
     * keys, request identity, phases and batch snapshots. The preview is not expanded.
     *
     * @param scope selection preview from the same service, never {@code null}
     * @return selection of this owner's collision request records
     * @throws IllegalArgumentException if scope belongs to another service
     * @throws NullPointerException if scope is {@code null}
     */
    public JointSelection requests(JointSelection scope) {
        return scope.collisionRecords(service, owner).where(i -> !i.joint().contacts());
    }

    /**
     * Previews a collision request change over an existing selection. For {@code JOINT}, records
     * that still need the requested contact state are selected. For {@code INDEPENDENT}, only
     * records with independent batch exclusions can be selected, and adding an independent
     * exclusion is rejected because it requires {@code plan}. No declaration changes until the
     * returned change is applied.
     *
     * @param scope selection preview from the same service, never {@code null}
     * @param source source of the requested change, never {@code null}
     * @param excluded {@code true} to disable contacts for {@code JOINT}, or {@code false} to
     *     restore contacts or release independent exclusions
     * @return preview that selects the matching records
     * @throws IllegalArgumentException if scope belongs to another service, or if source is {@code
     *     INDEPENDENT} with excluded {@code true}
     * @throws NullPointerException if scope or source is {@code null}
     */
    public Change change(JointSelection scope, Source source, boolean excluded) {
        Objects.requireNonNull(source);
        if (source == Source.INDEPENDENT && excluded)
            throw Diagnostic.invalid(
                    "collision_exclusion_mode",
                    "For independent collision exclusions, use plan to select bodies");
        boolean contacts = !excluded;
        var matching =
                scope.collisionRecords(service, owner)
                        .where(
                                item -> {
                                    if (source == Source.INDEPENDENT)
                                        return !item.exclusions().isEmpty()
                                                && independentCarrier(item.joint());
                                    return item.exclusions().isEmpty()
                                            && item.joint().contacts() != contacts;
                                });
        return new Change(matching, source, excluded);
    }

    /**
     * Preview of one collision request change. The matching records and target state are fixed when
     * the change is created. Call {@link #apply()} to submit the change.
     */
    public static final class Change {
        private final JointSelection records;
        private final Source source;
        private final boolean excluded;

        private Change(JointSelection records, Source source, boolean excluded) {
            this.records = records;
            this.source = source;
            this.excluded = excluded;
        }

        /**
         * Returns the matched records for this change.
         *
         * @return selection of records that match the requested change
         */
        public JointSelection records() {
            return records;
        }

        /**
         * Returns the source of this change.
         *
         * @return collision source, never {@code null}
         */
        public Source source() {
            return source;
        }

        /**
         * Applies the change to records that still match the preview. Joint changes write the
         * requested contact state. Independent changes remove the matching independent records
         * together with all their batch sources. Records changed after the preview are skipped, and
         * per-record failures are returned in the result.
         *
         * <p>Call on the server thread outside a physics step. Inside a physics step, each matching
         * change is recorded as a failure. An off-thread or closed-service record lookup throws
         * {@link IllegalStateException}.
         *
         * @return result of the applied change
         * @throws IllegalStateException if a record is checked off the server thread or after the
         *     service closes
         */
        public JointSelection.Result apply() {
            // Only independent records may be removed. Releasing a joint request keeps its
            // settings.
            return source == Source.INDEPENDENT
                    ? records.remove()
                    : records.edit(j -> j.contacts(!excluded));
        }
    }

    /**
     * Unordered pair of distinct body identifiers, stored in ascending UUID order.
     *
     * @param first lower body UUID of the pair
     * @param second higher body UUID of the pair
     */
    public record Pair(UUID first, UUID second) {
        /**
         * Creates a normalized pair.
         *
         * @param first one body UUID, never {@code null}
         * @param second the other body UUID, never {@code null}
         * @throws IllegalArgumentException if both UUIDs are equal
         * @throws NullPointerException if either UUID is {@code null}
         */
        public Pair {
            int order = first.compareTo(second);
            if (order == 0) throw Diagnostic.invalid("same_body", "Select different bodies");
            if (order > 0) {
                UUID temp = first;
                first = second;
                second = temp;
            }
        }
    }

    private final Clevis service;
    private final ServerLevel level;
    private final ResourceLocation owner;

    CollisionGroups(Clevis service, ServerLevel level, ResourceLocation owner) {
        this.service = service;
        this.level = level;
        this.owner = owner;
    }

    /**
     * Returns the independent collision records for this owner keyed by normalized body pair. Only
     * records with at least one batch source are included, and the returned map is immutable. Use
     * {@code requests} to include attached joint records as well.
     *
     * @return immutable map from normalized pair to independent batch record
     * @throws IllegalStateException if called off the server thread or after the service closes
     */
    public Map<Pair, JointRef> relations() {
        var result = new LinkedHashMap<Pair, JointRef>();
        for (var ref : service.owned(owner))
            if (!ref.exclusions().isEmpty())
                result.put(new Pair(ref.firstBody(), ref.secondBody()), ref);
        return Map.copyOf(result);
    }

    /**
     * Returns the number of unordered pairs among {@code n} bodies. The result is {@code n * (n -
     * 1) / 2}. Negative inputs are not rejected.
     *
     * @param n number of bodies, expected to be non-negative
     * @return number of unordered pairs
     * @throws ArithmeticException if the intermediate subtraction or multiplication overflows
     */
    public static long pairCount(long n) {
        return Math.multiplyExact(n, n - 1) / 2;
    }

    /**
     * Plans explicit independent exclusions for every unordered pair of distinct body identifiers.
     * The identifiers are deduplicated and sorted, and the plan stores a fresh batch UUID. No
     * declaration is created until the plan is advanced. A plan can be executed incrementally, and
     * its new batch can share pairs with earlier batches.
     *
     * @param bodies body identifiers to pair, at least two distinct values
     * @param maxPairs maximum number of planned pairs accepted by the caller
     * @return plan for the selected pairs
     * @throws IllegalArgumentException if fewer than two distinct bodies are supplied or the number
     *     of pairs exceeds maxPairs
     * @throws ArithmeticException if the pair count overflows
     * @throws NullPointerException if bodies or any body identifier is {@code null}
     */
    public Plan plan(Collection<UUID> bodies, int maxPairs) {
        var ids = List.copyOf(new TreeSet<>(bodies));
        long count = pairCount(ids.size());
        if (count == 0)
            throw Diagnostic.invalid("body_count", "Select at least two different bodies");
        if (count > maxPairs)
            throw Diagnostic.invalid(
                    "pair_limit",
                    "%s pairs exceed the limit of %s. Select a smaller area.",
                    count,
                    maxPairs);
        var pairs = new ArrayList<Pair>();
        for (int i = 0; i < ids.size(); i++)
            for (int j = i + 1; j < ids.size(); j++) pairs.add(new Pair(ids.get(i), ids.get(j)));
        return new Plan(pairs);
    }

    private Anchor center(UUID id) {
        var container = SubLevelContainer.getContainer(level);
        if (container == null
                || !(container.getSubLevel(id) instanceof ServerSubLevel sub)
                || sub.isRemoved()) return null;
        var pose = sub.logicalPose();
        return Anchor.local(
                level,
                id,
                pose.transformPositionInverse(new Vector3d(pose.position())),
                new Quaterniond());
    }

    /**
     * Incremental execution handle for a set of independent collision pairs. The plan owns a fresh
     * batch UUID and keeps progress across calls. Advance on the server thread outside physics
     * steps. A new batch can share pairs with earlier batches.
     */
    public final class Plan {
        private final List<Pair> pairs;
        private final UUID batch = UUID.randomUUID();
        private int cursor, created, shared, skipped;

        private Plan(List<Pair> pairs) {
            this.pairs = List.copyOf(pairs);
        }

        /**
         * Returns all planned body pairs in the order produced by {@code plan}.
         *
         * @return unmodifiable list of normalized body pairs
         */
        public List<Pair> pairs() {
            return pairs;
        }

        /**
         * Returns the batch UUID assigned to this plan. Pass it to {@link CollisionGroups#release}
         * to release this batch later.
         *
         * @return batch UUID
         */
        public UUID batch() {
            return batch;
        }

        /**
         * Returns the number of new independent records created by completed advance work.
         *
         * @return number of created records
         */
        public int created() {
            return created;
        }

        /**
         * Returns the number of pairs that reused an existing independent record.
         *
         * @return number of shared pairs
         */
        public int shared() {
            return shared;
        }

        /**
         * Returns the number of pairs skipped because at least one body could not be resolved to a
         * loaded, non-removed body when the pair was processed.
         *
         * @return number of skipped pairs
         */
        public int skipped() {
            return skipped;
        }

        /**
         * Returns the number of planned pairs that have not been processed yet, including pairs
         * that may be skipped.
         *
         * @return number of unprocessed pairs
         */
        public int remaining() {
            return pairs.size() - cursor;
        }

        /**
         * Processes up to {@code budget} planned pairs in order. Each pair whose two bodies resolve
         * to live bodies either reuses the current independent record for the pair or creates one,
         * then registers this plan's batch UUID on that record. Pairs with an unavailable body are
         * skipped. Progress and counters are retained across calls, including progress made before
         * an exception.
         *
         * @param budget maximum number of pairs to process, must be positive
         * @return number of unprocessed pairs after this call
         * @throws IllegalArgumentException if budget is less than 1
         * @throws IllegalStateException if the service is inactive or off-thread while records are
         *     accessed, or if a record is created or changed inside a physics step
         */
        public int advance(int budget) {
            if (budget < 1) throw Diagnostic.invalid("budget", "Expected positive budget");
            if (remaining() == 0) return 0;
            var existing = relations();
            while (budget-- > 0 && remaining() > 0) {
                var pair = pairs.get(cursor);
                var a = center(pair.first);
                var b = center(pair.second);
                if (a == null || b == null) skipped++;
                else {
                    var ref = existing.get(pair);
                    if (ref == null) {
                        ref =
                                service.create(
                                        Clevis.Key.fresh(owner), Joints.free(a, b).contacts(false));
                        created++;
                    } else shared++;
                    var sources = new HashSet<>(ref.exclusions());
                    sources.add(batch);
                    ref.exclusions(sources);
                }
                cursor++;
            }
            return remaining();
        }
    }

    /**
     * Releases one batch from this owner's independent records. Each record that lists the batch
     * removes it, or is removed when the batch was its last source. Pairs remain excluded while any
     * other batch still requests them.
     *
     * @param batch batch UUID to release, or {@code null} to match no record
     * @return number of independent records updated or removed, or zero when no record uses the
     *     batch
     * @throws IllegalStateException if called off the server thread, after the service closes, or
     *     inside a physics step when a record is changed
     */
    public int release(UUID batch) {
        int changed = 0;
        for (var ref : service.owned(owner)) {
            if (!ref.exclusions().contains(batch)) continue;
            var ids = new HashSet<>(ref.exclusions());
            ids.remove(batch);
            if (ids.isEmpty()) ref.remove();
            else ref.exclusions(ids);
            changed++;
        }
        return changed;
    }

    /**
     * Removes the independent collision record for one body pair, releasing all of its batch
     * sources. Attached joint contact settings are not changed.
     *
     * @param pair normalized body pair, never {@code null}
     * @return {@code true} when an independent record existed and was removed
     * @throws NullPointerException if pair is {@code null}
     * @throws IllegalStateException if called off the server thread, after the service closes, or
     *     inside a physics step when a record is removed
     */
    public boolean clear(Pair pair) {
        var ref = relations().get(pair);
        if (ref == null) return false;
        ref.remove();
        return true;
    }
}
