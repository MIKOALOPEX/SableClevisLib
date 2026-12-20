package com.mikoalopex.sableclevislib.compat.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mikoalopex.sableclevislib.compat.create.CreateJoints;
import com.mikoalopex.sableclevislib.compat.create.PrinterData;
import com.simibubi.create.content.schematics.packet.SchematicPlacePacket;

import dev.ryanhcode.sable.api.schematic.SubLevelSchematicSerializationContext;

import net.minecraft.server.level.ServerPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Only an accepted creative placement reaches the point where Sable has allocated the new bodies.
 */
@Mixin(value = SchematicPlacePacket.class, remap = false)
abstract class InstantPlacementMixin {
    @WrapMethod(method = "handle")
    private void clevis$place(ServerPlayer player, Operation<Void> original) {
        var packet = (SchematicPlacePacket) (Object) this;
        try (var scope = PrinterData.open(packet.stack(), false)) {
            original.call(player);
        }
    }

    @Inject(
            method = "handle",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lcom/simibubi/create/infrastructure/config/AllConfigs;server()Lcom/simibubi/create/infrastructure/config/CServer;",
                            shift = At.Shift.AFTER))
    private void clevis$restore(ServerPlayer player, CallbackInfo ci) {
        CreateJoints.restore(
                player.serverLevel(),
                PrinterData.joints(),
                SubLevelSchematicSerializationContext.getCurrentContext());
    }
}
