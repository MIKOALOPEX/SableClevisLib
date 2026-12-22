package com.mikoalopex.sableclevislib.compat;

import com.mikoalopex.sableclevislib.compat.common.BlueprintHooks;

import net.minecraft.resources.ResourceLocation;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Selects owners whose persistent constraints can be restored with fresh UUIDs. Registration is
 * process-wide. The wand owner is registered by default. Each participating level also needs an
 * open store for the owner.
 */
public final class BlueprintOwners {
    private static final BlueprintHooks NONE = new BlueprintHooks() {};
    private static final Map<ResourceLocation, BlueprintHooks> OWNERS = new ConcurrentHashMap<>();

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
        OWNERS.putIfAbsent(owner, NONE);
    }

    /**
     * Registers a single process-wide handler during mod setup. Reusing the same instance is safe.
     * Keep level-specific state in each restore context.
     *
     * @param owner stable persistence owner
     * @param hooks owner callbacks for all supported blueprint providers
     * @throws IllegalStateException if another handler is already installed
     * @throws NullPointerException if either argument is null
     */
    public static void register(ResourceLocation owner, BlueprintHooks hooks) {
        Objects.requireNonNull(hooks);
        OWNERS.compute(
                owner,
                (id, previous) -> {
                    if (previous != null && previous != NONE && previous != hooks)
                        throw new IllegalStateException(
                                "Blueprint handler already registered for " + owner);
                    return hooks;
                });
    }

    /**
     * Looks up a registered handler without opening the owner store.
     *
     * @param owner persistence owner
     * @return custom handler or null for a simple or unregistered owner
     * @throws NullPointerException if the owner is null
     */
    public static BlueprintHooks hooks(ResourceLocation owner) {
        var hooks = OWNERS.get(owner);
        return hooks == NONE ? null : hooks;
    }

    /**
     * Checks the registration without opening a store or testing for a blueprint provider.
     *
     * @param owner owner ID to check
     * @return whether the owner has opted in
     * @throws NullPointerException if the owner is null
     */
    public static boolean registered(ResourceLocation owner) {
        return OWNERS.containsKey(owner);
    }
}
