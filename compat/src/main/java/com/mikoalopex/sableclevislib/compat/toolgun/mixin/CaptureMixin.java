package com.mikoalopex.sableclevislib.compat.toolgun.mixin;

import com.enxv.aeronauticsstructuretool.blueprint.capture.NativeBlueprintCaptureService;
import com.enxv.aeronauticsstructuretool.blueprint.model.CapturePlan;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mikoalopex.sableclevislib.compat.toolgun.ToolgunJoints;
import com.mikoalopex.sableclevislib.compat.toolgun.ToolgunSelection;

import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/** Add a separate optional section immediately before the host compresses its archive. */
@Mixin(value = NativeBlueprintCaptureService.class, remap = false)
abstract class CaptureMixin {

    @WrapOperation(
            method = "capture",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lcom/enxv/aeronauticsstructuretool/blueprint/capture/ConnectedSubLevelCollector;collect(Lnet/minecraft/server/level/ServerLevel;Ldev/ryanhcode/sable/sublevel/ServerSubLevel;D)Ljava/util/List;"))
    private static List<ServerSubLevel> clevis$capture(
            ServerLevel level,
            ServerSubLevel root,
            double gap,
            Operation<List<ServerSubLevel>> original) {
        return ToolgunSelection.collect(level, root, gap, original);
    }

    @WrapOperation(
            method = "capture",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lcom/enxv/aeronauticsstructuretool/blueprint/codec/BlueprintArchiveCodec;encode(Lnet/minecraft/nbt/CompoundTag;)[B"))
    private static byte[] clevis$archive(
            CompoundTag root,
            Operation<byte[]> encode,
            @Local CapturePlan plan,
            @Local(argsOnly = true) ServerLevel level,
            @Local(argsOnly = true) boolean saving) {
        if (saving) ToolgunJoints.save(level, plan, root);
        return encode.call(root);
    }
}
