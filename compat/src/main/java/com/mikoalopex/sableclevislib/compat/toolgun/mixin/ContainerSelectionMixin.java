package com.mikoalopex.sableclevislib.compat.toolgun.mixin;

import com.enxv.aeronauticsstructuretool.vehicle.container.ContainerCaptureService;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mikoalopex.sableclevislib.compat.toolgun.ToolgunSelection;

import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import net.minecraft.server.level.ServerLevel;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Use the same selection for reservation and subsequent checks without forcing chunk loads. */
@Mixin(value = ContainerCaptureService.class, remap = false)
abstract class ContainerSelectionMixin {

    @WrapOperation(
            method = "begin",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lcom/enxv/aeronauticsstructuretool/blueprint/capture/ConnectedSubLevelCollector;collect(Lnet/minecraft/server/level/ServerLevel;Ldev/ryanhcode/sable/sublevel/ServerSubLevel;D)Ljava/util/List;"))
    private List<ServerSubLevel> clevis$begin(
            ServerLevel level,
            ServerSubLevel root,
            double gap,
            Operation<List<ServerSubLevel>> original) {
        return ToolgunSelection.collect(level, root, gap, original);
    }

    @WrapOperation(
            method = "tick",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lcom/enxv/aeronauticsstructuretool/blueprint/capture/ConnectedSubLevelCollector;collectLoaded(Lnet/minecraft/server/level/ServerLevel;Ldev/ryanhcode/sable/sublevel/ServerSubLevel;D)Ljava/util/List;"))
    private List<ServerSubLevel> clevis$tick(
            ServerLevel level,
            ServerSubLevel root,
            double gap,
            Operation<List<ServerSubLevel>> original) {
        return ToolgunSelection.collect(level, root, gap, original);
    }
}
