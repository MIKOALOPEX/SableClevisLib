package com.mikoalopex.sableclevislib.compat.create;

import com.simibubi.create.content.kinetics.belt.BeltBlock;
import com.simibubi.create.content.kinetics.belt.BeltBlockEntity;
import com.simibubi.create.content.kinetics.belt.BeltBlockEntity.CasingType;
import com.simibubi.create.content.kinetics.belt.BeltPart;
import com.simibubi.create.content.schematics.cannon.LaunchedItem;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.foundation.utility.BlockHelper;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.Set;

/** Use Create's belt landing operation only after both paid endpoints have arrived. */
final class CannonBelt {
    private CannonBelt() {}

    static void place(
            ServerLevel level, CannonPlan.Delivery entry, BlockPos offset, Set<BlockPos> paid) {
        var state = SchematicannonBlockEntity.stripBeltIfNotLast(entry.state());
        var target = offset.offset(entry.local());
        if (!(state.getBlock() instanceof BeltBlock)) {
            if (!state.isAir())
                BlockHelper.placeSchematicBlock(level, state, target, entry.icon(), null);
            return;
        }
        var reader = entry.body().level();
        var point = entry.local();
        boolean forward = state.getValue(BeltBlock.PART) == BeltPart.START;
        var casings = new ArrayList<CasingType>();
        while (casings.size() < 256) {
            BlockState segment = reader.getBlockState(point);
            if (!(segment.getBlock() instanceof BeltBlock)
                    || !(reader.getBlockEntity(point) instanceof BeltBlockEntity be)) break;
            casings.add(be.casing);
            if (casings.size() > 1 && segment.getValue(BeltBlock.PART) != BeltPart.MIDDLE) {
                if (!paid.contains(point)) break;
                var shot =
                        new LaunchedItem.ForBelt(
                                target,
                                target,
                                entry.icon(),
                                state,
                                casings.toArray(CasingType[]::new));
                shot.ticksRemaining = 0;
                shot.update(level);
                return;
            }
            point = BeltBlock.nextSegmentPosition(segment, point, forward);
        }
        // A skipped or missing opposite endpoint must not create an unpaid belt.
        var shaft =
                SchematicannonBlockEntity.stripBeltIfNotLast(
                        state.setValue(BeltBlock.PART, forward ? BeltPart.END : BeltPart.START));
        if (!(shaft.getBlock() instanceof BeltBlock))
            BlockHelper.placeSchematicBlock(level, shaft, target, entry.icon(), null);
    }
}
