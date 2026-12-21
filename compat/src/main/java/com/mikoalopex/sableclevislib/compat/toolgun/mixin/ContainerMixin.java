package com.mikoalopex.sableclevislib.compat.toolgun.mixin;

import com.enxv.aeronauticsstructuretool.PortableStructureContainerItem;
import com.enxv.aeronauticsstructuretool.blueprint.model.CapturedBlueprintArchive;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mikoalopex.sableclevislib.compat.toolgun.ContainerRelease;
import com.mikoalopex.sableclevislib.compat.toolgun.ToolgunJoints;

import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.util.List;

/** Guard both destructive transitions for reusable and single-use containers. */
@Mixin(value = PortableStructureContainerItem.class, remap = false)
abstract class ContainerMixin {
    @Inject(
            method = "captureVehicle",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lcom/enxv/aeronauticsstructuretool/vehicle/container/ContainerCaptureReceipt;prepare(Lnet/minecraft/world/item/ItemStack;Ljava/lang/String;Ljava/util/List;)V"))
    private void clevis$verify(
            CallbackInfo ci,
            @Local(argsOnly = true) ServerLevel level,
            @Local(argsOnly = true) List<ServerSubLevel> expected,
            @Local CapturedBlueprintArchive saved,
            @Local(ordinal = 1) ItemStack prepared)
            throws IOException {
        ToolgunJoints.verify(level, expected, saved, prepared);
    }

    @WrapMethod(method = "placeStoredBlueprint")
    private void clevis$release(
            ServerLevel level, UseOnContext context, ItemStack stack, Operation<Void> original) {
        try (var release = new ContainerRelease()) {
            original.call(level, context, stack);
        }
    }
}
