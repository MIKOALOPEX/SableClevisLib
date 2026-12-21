package com.mikoalopex.sableclevislib.compat.toolgun.mixin;

import com.enxv.aeronauticsstructuretool.blueprint.model.LoadedSubLevel;
import com.enxv.aeronauticsstructuretool.blueprint.placement.NativeBlueprintPlacementService;
import com.llamalad7.mixinextras.sugar.Local;
import com.mikoalopex.sableclevislib.compat.toolgun.ContainerRelease;
import com.mikoalopex.sableclevislib.compat.toolgun.ToolgunJoints;
import com.mojang.logging.LogUtils;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;
import java.util.UUID;

/** Submit after the host's notifications, while its placement rollback is still available. */
@Mixin(value = NativeBlueprintPlacementService.class, remap = false)
abstract class PlacementMixin {
    @Inject(
            method = "placeCurrent",
            at =
                    @At(
                            value = "NEW",
                            target =
                                    "Lcom/enxv/aeronauticsstructuretool/blueprint/model/NativeBlueprintPlacementResult;"))
    private static void clevis$place(
            CallbackInfoReturnable<?> ci,
            @Local(argsOnly = true) ServerLevel level,
            @Local(argsOnly = true) CompoundTag root,
            @Local(argsOnly = true, ordinal = 1) int percent,
            @Local Map<UUID, LoadedSubLevel> loaded,
            @Local(argsOnly = true) UUID playerId) {
        if (!root.contains(ToolgunJoints.KEY)) return;
        if (percent != 100) {
            if (ContainerRelease.active())
                throw new IllegalArgumentException("Cannot scale a stored Clevis assembly");
            var player =
                    playerId == null ? null : level.getServer().getPlayerList().getPlayer(playerId);
            if (player != null)
                player.sendSystemMessage(Component.translatable("sableclevislib.toolgun.scaled"));
            else LogUtils.getLogger().warn("Skipped Clevis joints for scaled Toolgun placement");
            return;
        }
        ToolgunJoints.place(
                level, root.getCompound(ToolgunJoints.KEY), loaded, ContainerRelease.active());
    }
}
