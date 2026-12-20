package com.mikoalopex.sableclevislib.core;

import com.mojang.logging.LogUtils;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelObserver;
import dev.ryanhcode.sable.neoforge.event.ForgeSablePrePhysicsTickEvent;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;

import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Function;

/** One event source per level. Each registered service owns its own keys and resources. */
public final class PhysicsWorld {
    private static final Map<ServerLevel, PhysicsWorld> LEVELS = new IdentityHashMap<>();
    private static boolean installed, stepping;

    static boolean stepping() {
        return stepping;
    }

    private final Map<Class<?>, ConstraintSet<?, ?>> services = new IdentityHashMap<>();
    private ConstraintSet<?, ?>[] listeners = new ConstraintSet<?, ?>[0];
    private ServerSubLevelContainer observed;
    private SubLevelPhysicsSystem scene;
    private Observer observer;

    private PhysicsWorld() {}

    /**
     * Registers the shared NeoForge listeners once during mod initialization. The library entry
     * point calls this automatically.
     */
    public static synchronized void install() {
        if (installed) return;
        installed = true;
        NeoForge.EVENT_BUS.addListener(PhysicsWorld::tick);
        NeoForge.EVENT_BUS.addListener(PhysicsWorld::beforePhysics);
        NeoForge.EVENT_BUS.addListener(PhysicsWorld::unload);
        NeoForge.EVENT_BUS.addListener(PhysicsWorld::stop);
    }

    static <T extends ConstraintSet<?, ?>> T service(
            ServerLevel level, Class<T> type, Function<ServerLevel, T> factory) {
        if (!level.getServer().isSameThread())
            throw Diagnostic.state("server_thread", "Server thread required");
        var world = LEVELS.computeIfAbsent(level, ignored -> new PhysicsWorld());
        var existing = world.services.get(type);
        if (existing != null) return type.cast(existing);
        T service = factory.apply(level);
        if (service.level != level)
            throw Diagnostic.invalid("wrong_service", "Wrong service level");
        world.services.put(type, service);
        world.listeners = world.services.values().toArray(ConstraintSet[]::new);
        return service;
    }

    private static void beforePhysics(ForgeSablePrePhysicsTickEvent event) {
        var system = event.getPhysicsSystem();
        var level = system.getLevel();
        if (!level.getServer().isSameThread()) return;
        var world = LEVELS.get(level);
        if (world == null || world.scene != system || world.observed.physicsSystem() != system)
            return;
        stepping = true;
        try {
            for (var service : world.listeners) service.advance(event.getTimeStep());
        } finally {
            stepping = false;
        }
    }

    private static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var world = LEVELS.get(level);
        if (world == null) return;
        var container = SubLevelContainer.getContainer(level);
        if (container == null || container.physicsSystem() == null) return;
        if (container != world.observed || container.physicsSystem() != world.scene) {
            if (world.observer != null) world.observer.clear();
            world.observed = container;
            world.scene = container.physicsSystem();
            world.observer = new Observer(world);
            container.addObserver(world.observer);
        }
        for (var service : world.listeners) service.flush(container, world.scene);
    }

    private static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            var world = LEVELS.remove(level);
            if (world != null) world.close();
        }
    }

    private static void stop(ServerStoppingEvent event) {
        LEVELS.values().forEach(PhysicsWorld::close);
        LEVELS.clear();
    }

    private void close() {
        if (observer != null) observer.clear();
        for (var service : listeners) {
            try {
                service.shutdown();
            } catch (RuntimeException ex) {
                LogUtils.getLogger().warn("Cannot close constraint service", ex);
            }
        }
        services.clear();
        listeners = new ConstraintSet<?, ?>[0];
        observed = null;
        scene = null;
    }

    // Sable provides addObserver but no removeObserver. Invalidate the weak target on replacement.
    private static final class Observer extends WeakReference<PhysicsWorld>
            implements SubLevelObserver {
        Observer(PhysicsWorld world) {
            super(world);
        }

        @Override
        public void onSubLevelAdded(SubLevel body) {
            var world = get();
            if (world != null)
                for (var service : world.listeners) service.added(body.getUniqueId());
        }

        @Override
        public void onSubLevelRemoved(SubLevel body, SubLevelRemovalReason reason) {
            var world = get();
            if (world != null)
                for (var service : world.listeners)
                    service.removed(body.getUniqueId(), reason == SubLevelRemovalReason.REMOVED);
        }
    }
}
