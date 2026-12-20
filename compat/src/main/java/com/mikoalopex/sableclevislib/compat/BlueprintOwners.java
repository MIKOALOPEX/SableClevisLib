package com.mikoalopex.sableclevislib.compat;

import net.minecraft.resources.ResourceLocation;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Selects owners whose persistent constraints can be restored with fresh UUIDs. Registration is
 * process-wide. The wand owner is registered by default. Each participating level also needs an
 * open store for the owner.
 */
public final class BlueprintOwners {
    private static final Set<ResourceLocation> OWNERS = ConcurrentHashMap.newKeySet();

    static {
        register(ResourceLocation.fromNamespaceAndPath("sableclevistest", "bench"));
    }

    private BlueprintOwners() {}

    /**
     * Enables copying for an owner during mod setup. Repeated calls have no additional effect.
     * Register only if the restored constraints can function without the original keys or other
     * owner-specific data.
     *
     * @param owner stable owner ID used for persistence in each level
     * @throws NullPointerException if the owner is null
     */
    public static void register(ResourceLocation owner) {
        OWNERS.add(owner);
    }

    /**
     * Checks the registration without opening a store or testing for a blueprint provider.
     *
     * @param owner owner ID to check
     * @return whether the owner has opted in
     * @throws NullPointerException if the owner is null
     */
    public static boolean registered(ResourceLocation owner) {
        return OWNERS.contains(owner);
    }
}
