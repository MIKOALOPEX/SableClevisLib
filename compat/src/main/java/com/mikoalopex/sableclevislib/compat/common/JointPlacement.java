package com.mikoalopex.sableclevislib.compat.common;

import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.JointSnapshot;
import com.mojang.logging.LogUtils;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Holds only remapped requests until the host finishes placement or rolls it back. */
final class JointPlacement {
    private final Map<ResourceLocation, Map<UUID, JointSnapshot>> owners = new LinkedHashMap<>();

    void add(
            ServerLevel level,
            BlueprintJoints.Destination destination,
            UnaryOperator<UUID> allocate,
            ResourceLocation owner,
            UUID source,
            int a,
            int b,
            JointSnapshot snapshot) {
        var joint = snapshot.joint();
        if (joint.a().isGround() || joint.b().isGround()) return;
        var first = destination.resolve(a, joint.a().body());
        var second = destination.resolve(b, joint.b().body());
        if (first.body().equals(joint.a().body()) || second.body().equals(joint.b().body()))
            throw new IllegalArgumentException("Reused source body");
        var local = BlueprintFrames.map(level, joint.nearestEntry(), first, second);
        var id = remap(allocate, source);
        var batches = new HashSet<UUID>();
        for (var batch : snapshot.batches()) batches.add(remap(allocate, batch));
        owners.computeIfAbsent(owner, ignored -> new LinkedHashMap<>())
                .putIfAbsent(id, new JointSnapshot(local, batches));
    }

    private static UUID remap(UnaryOperator<UUID> allocate, UUID source) {
        UUID result = allocate.apply(source);
        if (result.equals(source)) throw new IllegalArgumentException("Reused source identity");
        return result;
    }

    boolean isEmpty() {
        return owners.isEmpty();
    }

    void restore(ServerLevel level) {
        if (level.getServer().getLevel(level.dimension()) != level) return;
        var container = SubLevelContainer.getContainer(level);
        if (container == null) return;
        var service = Clevis.in(level);
        for (var entry : owners.entrySet()) {
            var owner = entry.getKey();
            if (!JointSnapshot.hasStore(service, owner)) continue;
            var records = new LinkedHashMap<String, JointSnapshot>();
            for (var record : entry.getValue().entrySet()) {
                var id = record.getKey();
                var copy = record.getValue();
                var a = container.getSubLevel(copy.joint().a().body());
                var b = container.getSubLevel(copy.joint().b().body());
                if (a == null || b == null || a.isRemoved() || b.isRemoved()) continue;
                if (service.find(owner, id).isEmpty()) records.put(id.toString(), copy);
            }
            try {
                if (!records.isEmpty()) JointSnapshot.restore(service, owner, records);
            } catch (RuntimeException failure) {
                LogUtils.getLogger()
                        .warn("Cannot restore Clevis blueprint joints for {}", owner, failure);
            }
        }
    }
}
