package com.mikoalopex.sableclevislib.compat.toolgun;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.JointSnapshot;
import com.mikoalopex.sableclevislib.compat.BlueprintOwners;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;

import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import net.minecraft.server.level.ServerLevel;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Extends only capture traversals. Toolgun also uses the collector for destructive removal. */
public final class ToolgunSelection {
    private static final ThreadLocal<Clevis> CAPTURE = new ThreadLocal<>();

    private ToolgunSelection() {}

    public static List<ServerSubLevel> collect(
            ServerLevel level,
            ServerSubLevel root,
            double gap,
            Operation<List<ServerSubLevel>> original) {
        var previous = CAPTURE.get();
        CAPTURE.set(Clevis.in(level));
        try {
            return original.call(level, root, gap);
        } finally {
            if (previous == null) CAPTURE.remove();
            else CAPTURE.set(previous);
        }
    }

    public static List<ServerSubLevel> neighbors(
            List<ServerSubLevel> original,
            ServerSubLevel current,
            Map<UUID, ServerSubLevel> loaded) {
        var service = CAPTURE.get();
        if (service == null) return original;
        var id = current.getUniqueId();
        var result = original;
        for (var ref : service.connected(id)) {
            var key = ref.key();
            if (ref.phase() != Phase.ACTIVE
                    || ref.temporary()
                    || ref.independentCollision()
                    || !BlueprintOwners.registered(key.owner())
                    || key.uuid().isEmpty()
                    || !JointSnapshot.hasStore(service, key.owner())) continue;
            var joint = ref.request();
            var other = id.equals(joint.a().body()) ? joint.b().body() : joint.a().body();
            if (other == null) continue;
            var body = loaded.get(other);
            if (body == null || body.isRemoved()) continue;
            // The host queue deduplicates bodies across all connection providers.
            if (result == original) result = new ArrayList<>(original);
            result.add(body);
        }
        return result;
    }
}
