package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.JointRef;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.function.LongSupplier;

/** Only the opaque key persists. Short numbers are shared, never reused within a level session. */
final class WandDirectory {
    static final ResourceLocation OWNER =
            ResourceLocation.fromNamespaceAndPath("sableclevistest", "bench");
    static final int ROWS = 5;
    private final Clevis service;
    private final Map<Integer, JointRef> refs = new LinkedHashMap<>();
    private final Map<Clevis.Key, Integer> numbers = new HashMap<>();
    private List<Integer> all = List.of(), ropes = List.of();
    private long revision = -1;
    private int last;

    private final LinkedHashMap<Clevis.Key, Long> failures = new LinkedHashMap<>();

    WandDirectory(Clevis service, LongSupplier clock) {
        this.service = service;
        service.listen(
                change -> {
                    if (!OWNER.equals(change.key().owner())) return;
                    switch (change.current()) {
                        case FAILED -> failures.put(change.key(), clock.getAsLong() + 200);
                        default -> failures.remove(change.key());
                    }
                });
    }

    void cleanFailures(long now) {
        while (!failures.isEmpty() && failures.firstEntry().getValue() <= now) {
            var key = failures.pollFirstEntry().getKey();
            service.find(key)
                    .filter(ref -> ref.phase() == Phase.FAILED)
                    .ifPresent(JointRef::remove);
        }
    }

    static Clevis.Key newKey() {
        return Clevis.Key.fresh(OWNER);
    }

    private void refresh() {
        long change = service.topologyRevision();
        if (revision == change) return;
        refs.values()
                .removeIf(
                        ref -> {
                            if (ref.phase() != Phase.REMOVED) return false;
                            numbers.remove(ref.key());
                            return true;
                        });
        for (var ref : service.owned(OWNER)) {
            if (numbers.containsKey(ref.key())) continue;
            numbers.put(ref.key(), ++last);
            refs.put(last, ref);
        }
        all = List.copyOf(refs.keySet());
        ropes = all.stream().filter(n -> refs.get(n).request().rope() != null).toList();
        revision = change;
    }

    /** Bound unselected rope traffic even when a world contains many tools and machines. */
    List<Integer> nearbyRopes(ServerPlayer player, Bench.Selection selection) {
        if (ropes.isEmpty()) return List.of();
        if (player.tickCount >= selection.nextRopes || selection.nearbyRopes == null) {
            record Candidate(int slot, double distance) {}
            var closest =
                    new PriorityQueue<Candidate>(
                            Comparator.comparingDouble(Candidate::distance).reversed());
            for (int n : ropes) {
                var ref = refs.get(n);
                if (ref.phase() != Phase.ACTIVE) continue;
                double d =
                        Math.min(
                                distance(player, ref.request().a()),
                                distance(player, ref.request().b()));
                if (d >= 256 * 256 || closest.size() >= ROWS && d >= closest.element().distance())
                    continue;
                if (closest.size() >= ROWS) closest.remove();
                closest.add(new Candidate(n, d));
            }
            selection.nearbyRopes = closest.stream().map(Candidate::slot).sorted().toList();
            selection.nextRopes = player.tickCount + 20;
        }
        return selection.nearbyRopes;
    }

    private static double distance(ServerPlayer player, Anchor anchor) {
        var pose = anchor.world(player.serverLevel());
        if (pose.isEmpty()) return Double.POSITIVE_INFINITY;
        var v = pose.get().point();
        return player.distanceToSqr(v.x, v.y, v.z);
    }

    int number(Clevis.Key key) {
        refresh();
        return numbers.get(key);
    }

    JointRef get(int n) {
        refresh();
        return refs.get(n);
    }

    JointRef require(int n) {
        var ref = get(n);
        if (ref == null)
            throw Text.invalid("sableclevistest.wand_directory.the_number_is_no_longer_valid");
        return ref;
    }

    List<Integer> visible(Bench.Selection s) {
        refresh();
        if (s.membership != revision || !Objects.equals(s.filter, s.cachedFilter)) {
            s.visible =
                    s.results != null
                            ? s.results.stream()
                                    .map(numbers::get)
                                    .filter(Objects::nonNull)
                                    .sorted()
                                    .toList()
                            : s.filter == null
                                    ? all
                                    : service.connected(s.filter).stream()
                                            .map(ref -> numbers.get(ref.key()))
                                            .filter(Objects::nonNull)
                                            .sorted()
                                            .toList();
            s.membership = revision;
            s.cachedFilter = s.filter;
            if (s.slot > 0 && !refs.containsKey(s.slot)) {
                s.slot = 0;
                s.cancel();
            }
            if (s.shared != null && s.shared.phase() == Phase.REMOVED) s.cancel();
            s.page = Math.min(s.page, Math.max(0, (s.visible.size() - 1) / ROWS));
        }
        return s.visible;
    }

    void choose(Bench.Selection s, int n) {
        var list = visible(s);
        int index = Collections.binarySearch(list, n);
        if (n != 0 && index < 0)
            throw Text.invalid("sableclevistest.wand_directory.choose_a_valid_number_from_the");
        s.cancel();
        s.area.stopPicking();
        s.slot = n;
        if (index >= 0) s.page = index / ROWS;
    }

    void step(Bench.Selection s, boolean forward) {
        var list = visible(s);
        if (list.isEmpty()) throw Text.invalid("sableclevistest.wand_directory.the_list_is_empty");
        int i = Collections.binarySearch(list, s.slot);
        int next =
                i < 0
                        ? (forward ? 0 : list.size() - 1)
                        : Math.floorMod(i + (forward ? 1 : -1), list.size());
        choose(s, list.get(next));
    }

    List<Integer> page(Bench.Selection s) {
        var list = visible(s);
        int from = s.page * ROWS;
        return list.subList(from, Math.min(from + ROWS, list.size()));
    }
}
