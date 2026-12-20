package com.mikoalopex.sableclevislib.compat.create;

import com.simibubi.create.content.contraptions.StructureTransform;
import com.simibubi.create.content.kinetics.belt.BeltBlock;
import com.simibubi.create.content.schematics.SchematicItem;
import com.simibubi.create.foundation.utility.BlockHelper;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.SubLevelAssemblyHelper;
import dev.ryanhcode.sable.api.schematic.SubLevelSchematicSerializationContext;
import dev.ryanhcode.sable.api.schematic.SubLevelSchematicSerializationContext.SchematicMapping;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.Pose3d;
import dev.ryanhcode.sable.neoforge.mixinterface.compatibility.create.schematics.SchematicLevelExtension.SchematicSubLevel;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;

import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.UUID;

/** Allocate all paid plots together so links between block entities can resolve in either order. */
final class CannonAssembly {
    private CannonAssembly() {}

    static void place(
            ServerLevel level,
            ItemStack stack,
            CannonPlan plan,
            BitSet skipped,
            CompoundTag joints) {
        var container = SubLevelContainer.getContainer(level);
        if (container == null) throw new IllegalStateException("Missing physics scene");
        var built = new LinkedHashMap<UUID, Plot>();
        var previous = SubLevelSchematicSerializationContext.getCurrentContext();
        var context =
                new SubLevelSchematicSerializationContext(
                        SubLevelSchematicSerializationContext.Type.PLACE, null);
        var settings = SchematicItem.getSettings(stack, true);
        var transform =
                new StructureTransform(
                        settings.getRotationPivot(),
                        Direction.Axis.Y,
                        settings.getRotation(),
                        settings.getMirror());
        context.setSetupTransform(pos -> transform.apply((BlockPos) pos));
        context.setPlaceTransform(pos -> ((BlockPos) pos).offset(plan.anchor()));
        var paid = new ArrayList<CannonPlan.Delivery>();
        try {
            for (int i = 0; i < plan.deliveries().size(); i++) {
                if (skipped.get(i)) continue;
                var entry = plan.deliveries().get(i);
                paid.add(entry);
                if (entry.entity() != null || built.containsKey(entry.body().uuid())) continue;
                var pose = new Pose3d();
                pose.orientation().set(entry.body().orientation());
                pose.position().set(entry.body().position());
                var sub = (ServerSubLevel) container.allocateNewSubLevel(pose);
                var plot = new Plot(entry.body(), sub);
                built.put(entry.body().uuid(), plot);
                context.getMappings()
                        .put(
                                entry.body().uuid(),
                                new SchematicMapping(
                                        null,
                                        null,
                                        sub.getUniqueId(),
                                        pos -> plot.storage((BlockPos) pos)));
            }
            SubLevelSchematicSerializationContext.setCurrentContext(context);
            for (var entry : paid)
                if (entry.entity() == null)
                    built.get(entry.body().uuid()).prepare(level, entry.local());
            var belts = new ArrayList<CannonPlan.Delivery>();
            var beltEnds = new HashMap<UUID, Set<BlockPos>>();
            for (var entry : paid) {
                if (entry.entity() != null) continue;
                if (entry.state().getBlock() instanceof BeltBlock) {
                    belts.add(entry);
                    beltEnds.computeIfAbsent(entry.body().uuid(), id -> new HashSet<>())
                            .add(entry.local());
                    continue;
                }
                var plot = built.get(entry.body().uuid());
                var tag = BlockHelper.prepareBlockEntityData(level, entry.state(), entry.block());
                BlockHelper.placeSchematicBlock(
                        level, entry.state(), plot.storage(entry.local()), entry.icon(), tag);
            }
            for (var belt : belts) {
                var id = belt.body().uuid();
                CannonBelt.place(level, belt, built.get(id).origin, beltEnds.get(id));
            }
            for (var plot : built.values()) plot.finish(container, plan.anchor());
            for (var entry : paid) {
                var entity = entry.entity();
                var plot = built.get(entry.body().uuid());
                if (entity == null || plot == null) continue;
                var center = plot.origin;
                entity.setUUID(UUID.randomUUID());
                entity.setPos(entity.position().add(center.getX(), center.getY(), center.getZ()));
                level.addFreshEntity(entity);
            }
            CreateJoints.restore(level, joints, context);
        } catch (RuntimeException failure) {
            for (var plot : built.values()) {
                try {
                    if (!plot.sub.isRemoved())
                        container.removeSubLevel(plot.sub, SubLevelRemovalReason.REMOVED);
                } catch (RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        } finally {
            SubLevelSchematicSerializationContext.setCurrentContext(previous);
        }
    }

    private static final class Plot {
        final SchematicSubLevel source;
        final ServerSubLevel sub;
        final BlockPos origin;
        final HashSet<ChunkPos> chunks = new HashSet<>();

        Plot(SchematicSubLevel source, ServerSubLevel sub) {
            this.source = source;
            this.sub = sub;
            origin = sub.getPlot().getCenterBlock();
        }

        BlockPos storage(BlockPos pos) {
            return origin.offset(pos);
        }

        void prepare(ServerLevel level, BlockPos local) {
            var pos = storage(local);
            var chunk = new ChunkPos(pos);
            if (!sub.getPlot().contains(chunk) || level.isOutsideBuildHeight(pos))
                throw new IllegalArgumentException("Block outside the allocated plot");
            if (chunks.add(chunk)) sub.getPlot().newEmptyChunk(chunk);
        }

        void finish(ServerSubLevelContainer container, BlockPos anchor) {
            var physics = container.physicsSystem();
            var pipeline = physics.getPipeline();
            var pose = sub.logicalPose();
            var relative =
                    pose.transformPosition(
                            new Vector3d(origin.getX(), origin.getY(), origin.getZ()));
            pose.position()
                    .add(
                            new Vector3d(source.position())
                                    .add(anchor.getX(), anchor.getY(), anchor.getZ())
                                    .sub(relative));
            var parent = Sable.HELPER.getContaining(container.getLevel(), pose.position());
            if (parent != null && parent != sub) {
                SubLevelAssemblyHelper.kickFromContainingSubLevel(
                        container.getLevel(), physics, pipeline, sub, parent);
                pose.orientation().premul(parent.logicalPose().orientation());
            }
            pipeline.teleport(sub, pose.position(), pose.orientation());
            sub.updateLastPose();
        }
    }
}
