package com.mikoalopex.sableclevislib.compat.common;

import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.JointGroup;
import com.mikoalopex.sableclevislib.api.JointRef;
import com.mikoalopex.sableclevislib.api.JointSnapshot;
import com.mikoalopex.sableclevislib.api.JointStorage;
import com.mikoalopex.sableclevislib.compat.BlueprintOwners;
import com.mikoalopex.sableclevislib.compat.common.BlueprintHooks.Body;
import com.mikoalopex.sableclevislib.compat.common.BlueprintHooks.Restore;
import com.mikoalopex.sableclevislib.compat.common.BlueprintHooks.SkipReason;
import com.mojang.logging.LogUtils;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Holds only remapped requests until the host finishes placement or rolls it back. */
final class JointPlacement {
    private record Copy(
            UUID source,
            UUID target,
            JointSnapshot snapshot,
            CompoundTag data,
            Map<UUID, Body> bodies) {}

    private record Notice(
            UUID source, SkipReason reason, CompoundTag data, Map<UUID, Body> bodies) {}

    private static final class Plan {
        final Map<UUID, Copy> copies = new LinkedHashMap<>();
        final Map<UUID, Notice> notices = new LinkedHashMap<>();
    }

    private final Map<ResourceLocation, Plan> owners = new LinkedHashMap<>();

    void notice(
            ResourceLocation owner,
            UUID source,
            SkipReason reason,
            CompoundTag data,
            Map<UUID, Body> mappings,
            boolean strict) {
        var plan = owners.computeIfAbsent(owner, ignored -> new Plan());
        if (plan.copies.containsKey(source) || plan.notices.containsKey(source)) {
            if (strict) throw new IllegalArgumentException("Duplicate cleanup identity");
            return;
        }
        plan.notices.put(source, new Notice(source, reason, data, mappings));
    }

    void add(
            ServerLevel level,
            BlueprintJoints.Destination destination,
            UnaryOperator<UUID> identities,
            ResourceLocation owner,
            UUID source,
            int a,
            int b,
            JointSnapshot snapshot,
            CompoundTag data,
            BlockPos fromA,
            BlockPos fromB) {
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
        Map<UUID, Body> bodies =
                BlueprintOwners.hooks(owner) == null
                        ? Map.of()
                        : Map.of(
                                joint.a().body(),
                                        Body.placed(destination, joint.a().body(), first, fromA),
                                joint.b().body(),
                                        Body.placed(destination, joint.b().body(), second, fromB));
        var copy = new Copy(source, id, new JointSnapshot(local, batches), data, bodies);
        var plan = owners.computeIfAbsent(owner, ignored -> new Plan());
        if (plan.copies.putIfAbsent(source, copy) != null)
            throw new IllegalArgumentException("Duplicate joint identity");
        plan.notices.remove(source);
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
        var batch = new Submission();
        for (var entry : owners.entrySet()) {
            var owner = entry.getKey();
            var hooks = BlueprintOwners.hooks(owner);
            try {
                if (!JointSnapshot.hasStore(service, owner))
                    throw new IllegalStateException("Destination store closed");
                var plan = entry.getValue();
                for (var notice : plan.notices.values())
                    notifySkipped(level, container, owner, hooks, notice, strict, batch);
                if (plan.copies.isEmpty()) continue;
                // Reserved keys have no live reference. Reject them before group submission.
                var reserved = JointStorage.unread(service, owner);
                var records = new LinkedHashMap<String, JointSnapshot>();
                var joints = new LinkedHashMap<UUID, BlueprintHooks.Entry>();
                var bodies = new LinkedHashMap<UUID, Body>();
                for (var copy : plan.copies.values()) {
                    var reason = unavailable(container, service, owner, copy, bodies, reserved);
                    if (reason != null) {
                        if (strict)
                            throw new IllegalStateException(
                                    "Destination unavailable or key occupied");
                        if (hooks != null)
                            notifySkipped(
                                    level,
                                    container,
                                    owner,
                                    hooks,
                                    new Notice(copy.source, reason, copy.data, copy.bodies),
                                    false,
                                    batch);
                        continue;
                    }
                    var item =
                            new BlueprintHooks.Entry(
                                    copy.target,
                                    copy.snapshot.joint(),
                                    hooks == null ? copy.data : copy.data.copy());
                    if (hooks != null && !accept(level, owner, hooks, copy, item, strict, batch)) {
                        if (strict)
                            throw new IllegalStateException("Owner rejected joint " + copy.source);
                        notifySkipped(
                                level,
                                container,
                                owner,
                                hooks,
                                new Notice(
                                        copy.source, SkipReason.REJECTED, copy.data, copy.bodies),
                                false,
                                batch);
                        continue;
                    }
                    records.put(copy.target.toString(), copy.snapshot);
                    joints.put(copy.source, item);
                    bodies.putAll(copy.bodies);
                }
                if (records.isEmpty()) continue;
                var context = new Restore(level, owner, strict, joints, bodies);
                if (hooks != null) {
                    batch.contexts.add(context);
                    hooks.beforeRestore(context);
                }
                var group = JointSnapshot.restore(service, owner, records);
                batch.submitted.add(group);
                for (var item : joints.values()) {
                    if (!item.data().isEmpty())
                        group.members().get(item.target().toString()).customData(item.data());
                }
                if (hooks != null) {
                    hooks.afterRestore(context, group);
                    batch.ready.add(() -> hooks.activated(context, group));
                }
                if (!strict) {
                    batch.link();
                    groups.add(group);
                    batch = new Submission();
                }
            } catch (RuntimeException failure) {
                batch.abort(failure);
                if (strict) throw failure;
                batch = new Submission();
                LogUtils.getLogger()
                        .warn("Cannot restore Clevis blueprint joints for {}", owner, failure);
            }
        }
        if (strict) {
            try {
                batch.link();
                groups.addAll(batch.submitted);
            } catch (RuntimeException failure) {
                batch.abort(failure);
                throw failure;
            }
        }
        return List.copyOf(groups);
    }

    private static boolean present(ServerSubLevelContainer container, UUID id) {
        var body = container.getSubLevel(id);
        return body != null && !body.isRemoved();
    }

    private static SkipReason unavailable(
            ServerSubLevelContainer container,
            Clevis service,
            ResourceLocation owner,
            Copy copy,
            Map<UUID, Body> bodies,
            Set<String> reserved) {
        var joint = copy.snapshot.joint();
        if (!present(container, joint.a().body()) || !present(container, joint.b().body()))
            return SkipReason.MISSING_ENDPOINT;
        if (service.find(owner, copy.target).isPresent()
                || !reserved.isEmpty() && reserved.contains(copy.target.toString()))
            return SkipReason.OCCUPIED;
        for (var entry : copy.bodies.entrySet()) {
            var existing = bodies.get(entry.getKey());
            if (existing != null && !existing.equals(entry.getValue())) return SkipReason.INVALID;
        }
        return null;
    }

    private static boolean accept(
            ServerLevel level,
            ResourceLocation owner,
            BlueprintHooks hooks,
            Copy copy,
            BlueprintHooks.Entry item,
            boolean strict,
            Submission batch) {
        var context = new Restore(level, owner, strict, Map.of(copy.source, item), copy.bodies);
        try {
            if (hooks.accept(context, copy.source, item)) {
                JointRef.customDataSize(item.data());
                batch.remember(context);
                return true;
            }
        } catch (RuntimeException failure) {
            context.rollback();
            if (strict) throw failure;
            LogUtils.getLogger()
                    .warn("Rejected blueprint joint {} for {}", copy.source, owner, failure);
            return false;
        }
        context.rollback();
        return false;
    }

    private static void notifySkipped(
            ServerLevel level,
            ServerSubLevelContainer container,
            ResourceLocation owner,
            BlueprintHooks hooks,
            Notice notice,
            boolean strict,
            Submission batch) {
        var mapped = new LinkedHashMap<UUID, Body>();
        notice.bodies.forEach(
                (source, body) -> {
                    if (present(container, body.target())) mapped.put(source, body);
                });
        if (mapped.isEmpty()) {
            if (strict) throw new IllegalStateException("Missing cleanup destination");
            return;
        }
        var context = new Restore(level, owner, strict, Map.of(), mapped);
        try {
            hooks.skipped(context, notice.source, notice.reason, notice.data);
            // Ordinary cleanup stands even if an unrelated joint later fails.
            if (strict) batch.remember(context);
        } catch (RuntimeException failure) {
            context.rollback();
            if (strict) throw failure;
            LogUtils.getLogger()
                    .warn(
                            "Cannot clear skipped blueprint joint {} for {}",
                            notice.source,
                            owner,
                            failure);
        }
    }

    // Strict hosts coordinate the entire submission. Best-effort hosts isolate each owner.
    private static final class Submission {
        final List<JointGroup> submitted = new ArrayList<>();
        final List<BlueprintHooks.Restore> contexts = new ArrayList<>();
        final List<Runnable> ready = new ArrayList<>();

        void remember(Restore context) {
            if (context.hasUndo()) contexts.add(context);
        }

        void link() {
            if (!submitted.isEmpty() && (!contexts.isEmpty() || submitted.size() > 1))
                JointGroup.coordinate(
                        submitted, () -> ready.forEach(Runnable::run), this::rollback);
        }

        void rollback() {
            for (var context : contexts.reversed()) context.rollback();
        }

        void abort(RuntimeException failure) {
            for (var group : submitted.reversed()) {
                try {
                    group.remove();
                } catch (RuntimeException cleanup) {
                    if (cleanup != failure) failure.addSuppressed(cleanup);
                }
            }
            rollback();
        }
    }
}
