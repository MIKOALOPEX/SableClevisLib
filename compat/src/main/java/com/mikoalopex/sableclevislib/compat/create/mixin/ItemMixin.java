package com.mikoalopex.sableclevislib.compat.create.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mikoalopex.sableclevislib.compat.create.PrinterData;
import com.simibubi.create.content.schematics.SchematicItem;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Read the joint section before the vanilla template discards unknown fields. */
@Mixin(value = SchematicItem.class, remap = false)
abstract class ItemMixin {
    @Inject(
            method = "loadSchematic",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplate;load(Lnet/minecraft/core/HolderGetter;Lnet/minecraft/nbt/CompoundTag;)V"))
    private static void clevis$read(
            CallbackInfoReturnable<?> cir,
            @Local(argsOnly = true) ItemStack stack,
            @Local CompoundTag root) {
        PrinterData.capture(stack, root);
    }
}
