package com.mikoalopex.sableclevislib.compat.toolgun.mixin;

import com.enxv.aeronauticsstructuretool.blueprint.capture.ConnectedSubLevelCollector;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.mikoalopex.sableclevislib.compat.toolgun.ToolgunSelection;

import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Feed loaded neighbors into the existing breadth-first queue. */
@Mixin(value = ConnectedSubLevelCollector.class, remap = false)
abstract class ConnectionsMixin {
    @ModifyReturnValue(method = "findToolgunConnections", at = @At("RETURN"))
    private static List<ServerSubLevel> clevis$neighbors(
            List<ServerSubLevel> result, ServerSubLevel current, Map<UUID, ServerSubLevel> loaded) {
        return ToolgunSelection.neighbors(result, current, loaded);
    }
}
