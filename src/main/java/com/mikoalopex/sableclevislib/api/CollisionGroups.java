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
 * Owner-local collision requests. Attached requests use the existing handle. Independent batches
 * share a free joint.
 */
public final class CollisionGroups {
    /** Immutable snapshot of independent exclusion batches for a body pair. */
    public static Set<UUID> batches(JointRef ref) {
        return ref.exclusions();
    }

    public enum Source {
        JOINT,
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
     * Counts requested exclusions, including pending ones. This is not a world-wide contact test.
     */
    public record Status(int joints, int batches) {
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

    /** Both sources in one query, with the original keys, request identity and batch snapshots. */
    public JointSelection requests(JointSelection scope) {
        return scope.collisionRecords(service, owner).where(i -> !i.joint().contacts());
    }

    /** Only preview changes to existing records. Use plan() to create independent pairs. */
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

    public static final class Change {
        private final JointSelection records;
        private final Source source;
        private final boolean excluded;

        private Change(JointSelection records, Source source, boolean excluded) {
            this.records = records;
            this.source = source;
            this.excluded = excluded;
        }

        public JointSelection records() {
            return records;
        }

        public Source source() {
            return source;
        }

        public JointSelection.Result apply() {
            // Only independent records may be removed. Releasing a joint request keeps its
            // settings.
            return source == Source.INDEPENDENT
                    ? records.remove()
                    : records.edit(j -> j.contacts(!excluded));
        }
    }

    public record Pair(UUID first, UUID second) {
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

    /** Independent carriers only. Use requests(scope) to include attached requests too. */
    public Map<Pair, JointRef> relations() {
        var result = new LinkedHashMap<Pair, JointRef>();
        for (var ref : service.owned(owner))
            if (!ref.exclusions().isEmpty())
                result.put(new Pair(ref.firstBody(), ref.secondBody()), ref);
        return Map.copyOf(result);
    }

    public static long pairCount(long n) {
        return Math.multiplyExact(n, n - 1) / 2;
    }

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

    /** Execute on the server thread. A new batch can share pairs with earlier batches. */
    public final class Plan {
        private final List<Pair> pairs;
        private final UUID batch = UUID.randomUUID();
        private int cursor, created, shared, skipped;

        private Plan(List<Pair> pairs) {
            this.pairs = List.copyOf(pairs);
        }

        public List<Pair> pairs() {
            return pairs;
        }

        public UUID batch() {
            return batch;
        }

        public int created() {
            return created;
        }

        public int shared() {
            return shared;
        }

        public int skipped() {
            return skipped;
        }

        public int remaining() {
            return pairs.size() - cursor;
        }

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

    /** Release only this batch. A pair remains disabled while any other batch requests it. */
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

    /** Explicitly clear all of this owner's batch requests for a particular pair. */
    public boolean clear(Pair pair) {
        var ref = relations().get(pair);
        if (ref == null) return false;
        ref.remove();
        return true;
    }
}
