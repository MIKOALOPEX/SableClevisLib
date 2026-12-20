package com.mikoalopex.sableclevislib.compat.create.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import com.mikoalopex.sableclevislib.compat.create.CreateJoints;
import com.simibubi.create.content.schematics.SchematicExport;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Sable still owns the export mapping before Create finishes clipping glue. */
@Mixin(value = SchematicExport.class, remap = false)
abstract class ExportMixin {
    @Inject(
            method = "saveSchematic",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lcom/simibubi/create/content/schematics/SchematicAndQuillItem;clampGlueBoxes(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/nbt/CompoundTag;)V"))
    private static void clevis$save(
            CallbackInfoReturnable<?> cir,
            @Local(argsOnly = true) Level level,
            @Local CompoundTag data) {
        CreateJoints.export(level, data);
    }
}
