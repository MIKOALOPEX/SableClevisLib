package com.mikoalopex.sableclevislib.compat.common;

import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.JointGroup;
import com.mikoalopex.sableclevislib.api.JointSnapshot;
import com.mojang.logging.LogUtils;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Holds only remapped requests until the host finishes placement or rolls it back. */
final class JointPlacement {
    private final Map<ResourceLocation, Map<UUID, JointSnapshot>> owners = new LinkedHashMap<>();

    void add(
            ServerLevel level,
            BlueprintJoints.Destination destination,
            UnaryOperator<UUID> identities,
            ResourceLocation owner,
            UUID source,
            int a,
            int b,
            JointSnapshot snapshot) {
        var joint = snapshot.joint();
        if (joint.a().isGround() || joint.b().isGround() || a == b)
            throw new IllegalArgumentException("Expected two different moving endpoints");
        var first = destination.resolve(a, joint.a().body());
        var second = destination.resolve(b, joint.b().body());
        if (first.blueprintId() != a
                || second.blueprintId() != b
                || first.body().equals(second.body())
                || first.body().equals(joint.a().body())
                || second.body().equals(joint.b().body())
                || first.body().equals(joint.b().body())
                || second.body().equals(joint.a().body()))
            throw new IllegalArgumentException("Invalid blueprint body mapping");
        var local = BlueprintFrames.map(level, joint.nearestEntry(), first, second);
        var id = identities.apply(source);
        var batches = new HashSet<UUID>();
        for (var batch : snapshot.batches()) batches.add(identities.apply(batch));
        if (owners.computeIfAbsent(owner, ignored -> new LinkedHashMap<>())
                        .putIfAbsent(id, new JointSnapshot(local, batches))
                != null) throw new IllegalArgumentException("Duplicate joint identity");
    }

    boolean isEmpty() {
        return owners.isEmpty();
    }

    List<JointGroup> restore(ServerLevel level, boolean strict) {
        if (isEmpty()) return List.of();
        var container = SubLevelContainer.getContainer(level);
        if (level.getServer().getLevel(level.dimension()) != level || container == null) {
            if (strict) throw new IllegalStateException("Destination level unavailable");
            return List.of();
        }
        var service = Clevis.in(level);
        var groups = new ArrayList<JointGroup>();
        for (var entry : owners.entrySet()) {
            var owner = entry.getKey();
            try {
                if (!JointSnapshot.hasStore(service, owner)) {
                    if (strict) throw new IllegalStateException("Destination store closed");
                    continue;
                }
                var records = new LinkedHashMap<String, JointSnapshot>();
                for (var record : entry.getValue().entrySet()) {
                    var id = record.getKey();
                    var copy = record.getValue();
                    var a = container.getSubLevel(copy.joint().a().body());
                    var b = container.getSubLevel(copy.joint().b().body());
                    if (a == null
                            || b == null
                            || a.isRemoved()
                            || b.isRemoved()
                            || service.find(owner, id).isPresent()) {
                        if (strict)
                            throw new IllegalStateException(
                                    "Destination unavailable or key occupied");
                        continue;
                    }
                    records.put(id.toString(), copy);
                }
                if (!records.isEmpty()) groups.add(JointSnapshot.restore(service, owner, records));
            } catch (RuntimeException failure) {
                if (strict) {
                    for (var group : groups) {
                        try {
                            group.remove();
                        } catch (RuntimeException cleanup) {
                            failure.addSuppressed(cleanup);
                        }
                    }
                    throw failure;
                }
                LogUtils.getLogger()
                        .warn("Cannot restore Clevis blueprint joints for {}", owner, failure);
            }
        }
        return List.copyOf(groups);
    }
}
