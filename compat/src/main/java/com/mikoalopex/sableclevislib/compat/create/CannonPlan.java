package com.mikoalopex.sableclevislib.compat.create;

import com.simibubi.create.AllDataComponents;
import com.simibubi.create.content.schematics.SchematicPrinter;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.content.schematics.requirement.ItemRequirement;
import com.simibubi.create.foundation.utility.BlockHelper;

import dev.ryanhcode.sable.neoforge.mixinterface.compatibility.create.schematics.SchematicLevelExtension.SchematicSubLevel;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.BiPredicate;

/** Stable order allows a saved cannon to resume with only a cursor and a skipped-item mask. */
public record CannonPlan(
        BlockPos anchor, List<Delivery> deliveries, List<ChunkPos> chunks, int fingerprint) {
    public record Delivery(
            SchematicSubLevel body,
            BlockPos local,
            BlockPos target,
            BlockState state,
            BlockEntity block,
            Entity entity,
            ItemRequirement cost) {
        public ItemStack icon() {
            var items = cost.getRequiredItems();
            return items.isEmpty() ? ItemStack.EMPTY : items.getFirst().stack;
        }
    }

    public static CannonPlan build(
            SchematicannonBlockEntity cannon,
            ItemStack stack,
            BiPredicate<BlockState, BlockEntity> ignore) {
        var printer = cannon.printer;
        var bodies = PrinterData.bodies(printer);
        if (bodies.isEmpty()) return null;
        if (bodies.size() > CreateJoints.MAX_BODIES
                || stack.getOrDefault(AllDataComponents.SCHEMATIC_MIRROR, Mirror.NONE)
                        != Mirror.NONE)
            throw new IllegalArgumentException("Invalid or mirrored body selection");
        var seen = new HashSet<UUID>();
        var anchor = printer.getAnchor();
        var work = new ArrayList<Delivery>();
        var delayed = new ArrayList<Delivery>();
        var entities = new ArrayList<Delivery>();
        int fingerprint = 31 * anchor.hashCode() + PrinterData.bodyHash(), total = 0;
        for (var body : bodies) {
            if (!seen.add(body.uuid())
                    || !body.position().isFinite()
                    || !body.orientation().isFinite()
                    || Math.abs(body.orientation().lengthSquared() - 1) > 1e-5)
                throw new IllegalArgumentException("Invalid body transform");
            var source = body.level();
            total += source.getAllPositions().size() + source.getEntityList().size();
            if (total > 65536) throw new IllegalArgumentException("Too many schematic blocks");
            fingerprint = 31 * fingerprint + body.uuid().hashCode();
            fingerprint = 31 * fingerprint + body.orientation().hashCode();
            fingerprint = 31 * fingerprint + body.position().hashCode();
            var ordered = new ArrayList<>(source.getAllPositions());
            ordered.sort(Comparator.naturalOrder());
            for (var point : ordered) {
                var state = BlockHelper.setZeroAge(source.getBlockState(point));
                if (state.isAir() || state.is(Blocks.STRUCTURE_VOID)) continue;
                var be = source.getBlockEntity(point);
                if (ignore.test(state, be)) continue;
                var cost = ItemRequirement.of(state, be);
                if (cost.isInvalid()) continue;
                var target = target(cannon, anchor, body, point);
                var delivery = new Delivery(body, point, target, state, be, null, cost);
                (SchematicPrinter.shouldDeferBlock(state) ? delayed : work).add(delivery);
            }
            for (var entity : source.getEntityList()) {
                if (entity.onlyOpCanSetNbt() || entity.isPassenger() || entity.isVehicle())
                    continue;
                var cost = ItemRequirement.of(entity);
                if (cost.isInvalid()) continue;
                var point = entity.blockPosition();
                entities.add(
                        new Delivery(
                                body,
                                point,
                                target(cannon, anchor, body, point),
                                Blocks.AIR.defaultBlockState(),
                                null,
                                entity,
                                cost));
            }
        }
        work.addAll(delayed);
        work.addAll(entities);
        var chunks = new HashSet<ChunkPos>();
        for (var step : work) chunks.add(new ChunkPos(step.target()));
        return new CannonPlan(anchor, work, List.copyOf(chunks), fingerprint);
    }

    private static BlockPos target(
            SchematicannonBlockEntity cannon,
            BlockPos anchor,
            SchematicSubLevel body,
            BlockPos local) {
        var dest =
                body.orientation()
                        .transform(
                                new Vector3d(
                                        local.getX() + .5, local.getY() + .5, local.getZ() + .5))
                        .add(body.position())
                        .add(anchor.getX(), anchor.getY(), anchor.getZ());
        var pos = BlockPos.containing(dest.x, dest.y, dest.z);
        var level = cannon.getLevel();
        if (!pos.closerThan(cannon.getBlockPos(), SchematicannonBlockEntity.MAX_ANCHOR_DISTANCE)
                || level.isOutsideBuildHeight(pos)
                || !level.getWorldBorder().isWithinBounds(pos)
                || Math.abs((long) local.getX()) > 256
                || Math.abs((long) local.getZ()) > 256
                || Math.abs((long) local.getY()) > 256)
            throw new IllegalArgumentException("Body outside printable area");
        return pos;
    }
}
