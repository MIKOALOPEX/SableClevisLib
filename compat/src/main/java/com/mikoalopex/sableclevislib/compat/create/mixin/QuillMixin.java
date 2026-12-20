package com.mikoalopex.sableclevislib.compat.create.mixin;

import com.mikoalopex.sableclevislib.compat.create.CreateJoints;
import com.mikoalopex.sableclevislib.compat.create.QuillNetwork;
import com.simibubi.create.content.schematics.client.SchematicAndQuillHandler;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Delay local file creation until the server has supplied the selected bodies' declarations. */
@Mixin(value = SchematicAndQuillHandler.class, remap = false)
abstract class QuillMixin {
    @Shadow public BlockPos firstPos;
    @Shadow public BlockPos secondPos;

    @Shadow
    public abstract void saveSchematic(String name, boolean convert);

    @Inject(method = "saveSchematic", at = @At("HEAD"), cancellable = true)
    private void clevis$prefetch(String name, boolean convert, CallbackInfo ci) {
        var game = Minecraft.getInstance();
        var level = game.level;
        var connection = game.getConnection();
        var a = firstPos;
        var b = secondPos;
        if (QuillNetwork.resuming()
                || level == null
                || a == null
                || b == null
                || connection == null
                || !connection.hasChannel(QuillNetwork.Request.TYPE)) return;
        var box = BoundingBox.fromCorners(a, b);
        var bounds =
                new BoundingBox3d(
                        box.minX(),
                        box.minY(),
                        box.minZ(),
                        box.maxX() + 1.,
                        box.maxY() + 1.,
                        box.maxZ() + 1.);
        var parent = Sable.HELPER.getContaining(level, bounds.center(new Vector3d()));
        if (parent != null) bounds.transform(parent.logicalPose(), bounds);
        var ids = new ArrayList<UUID>();
        for (var sub : Sable.HELPER.getAllIntersecting(level, bounds)) {
            if (sub != parent) ids.add(sub.getUniqueId());
            if (ids.size() > CreateJoints.MAX_BODIES) {
                if (game.player != null)
                    game.player.displayClientMessage(
                            Component.translatable(
                                    "sableclevislib.create.too_many_bodies",
                                    CreateJoints.MAX_BODIES),
                            false);
                return;
            }
        }
        if (ids.size() < 2) return;
        var token = UUID.randomUUID();
        QuillNetwork.request(
                new QuillNetwork.Request(token, ids),
                success -> {
                    if (game.level != level || !a.equals(firstPos) || !b.equals(secondPos)) return;
                    if (!success && game.player != null)
                        game.player.displayClientMessage(
                                Component.translatable("sableclevislib.create.no_snapshot"), false);
                    saveSchematic(name, convert);
                });
        CompletableFuture.delayedExecutor(8, TimeUnit.SECONDS, game)
                .execute(() -> QuillNetwork.expire(token));
        ci.cancel();
    }
}
