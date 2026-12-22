package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.api.Clevis.Key;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Per-owner persistence and coalesced rope snapshots for one level. */
final class JointArchives {
    private final Map<ResourceLocation, JointData> archives = new HashMap<>();
    private final Set<JointRef> payouts = new LinkedHashSet<>();

    JointData get(ResourceLocation owner) {
        return archives.get(owner);
    }

    void open(Clevis service, ResourceLocation owner, String name) {
        ServerLevel level = service.world();
        var archive = archives.get(owner);
        if (archive != null) {
            if (!archive.name.equals(name))
                throw Diagnostic.state("store_conflict", "Owner already has a different store");
            return;
        }
        if (!service.owned(owner).isEmpty())
            throw Diagnostic.state("persistence_order", "Open persistence before declaring joints");
        var store = JointData.open(level, owner, name);
        store.restore(
                level.dimension().location().toString(),
                (slot, joint) -> {
                    var data = store.custom(slot);
                    var sources = store.sources(slot);
                    if (!sources.isEmpty() && !CollisionGroups.independentCarrier(joint))
                        throw new IllegalArgumentException("Unexpected collision batches");
                    var ref = service.declare(new Key(owner, slot), joint);
                    ref.restoreData(data);
                    if (!sources.isEmpty()) ref.restoreSources(sources);
                });
        archives.put(owner, store);
    }

    void recordPayout(JointRef ref) {
        if (archives.containsKey(ref.key().owner())) payouts.add(ref);
    }

    void forget(JointRef ref) {
        payouts.remove(ref);
        var archive = get(ref.key().owner());
        if (!ref.temporary() && archive != null) archive.remove(ref.key().slot());
    }

    void flush() {
        if (!payouts.isEmpty()) {
            for (var ref : payouts)
                if (ref.phase() != Phase.REMOVED && ref.request().rope() != null) {
                    var archive = archives.get(ref.key().owner());
                    if (archive != null) archive.put(ref.key().slot(), ref.snapshot());
                }
            payouts.clear();
        }
    }

    void clear() {
        archives.clear();
        payouts.clear();
    }
}
