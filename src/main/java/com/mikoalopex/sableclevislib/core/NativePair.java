package com.mikoalopex.sableclevislib.core;

import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.system.SubLevelPhysicsSystem;

import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;

/**
 * Native resources for one pair in one scene. Server thread only. Create, update and close at a
 * safe tick boundary. During a physics step only update the borrowed handles. Never reuse a handle
 * after close or scene loss.
 */
public final class NativePair implements AutoCloseable {
    private final ServerSubLevelContainer container;
    private final SubLevelPhysicsSystem scene;
    private final ServerSubLevel first, second;
    private final ArrayList<PhysicsConstraintHandle> handles = new ArrayList<>(2);
    private boolean closed;

    private NativePair(
            ServerSubLevelContainer container, ServerSubLevel first, ServerSubLevel second) {
        this.container = container;
        this.scene = Objects.requireNonNull(container.physicsSystem());
        this.first = first;
        this.second = second;
    }

    public ServerSubLevel first() {
        return first;
    }

    public ServerSubLevel second() {
        return second;
    }

    private static ServerSubLevel resolve(ServerSubLevelContainer container, UUID id) {
        return id != null
                        && container.getSubLevel(id) instanceof ServerSubLevel sub
                        && !sub.isRemoved()
                ? sub
                : null;
    }

    public static boolean present(ServerSubLevelContainer container, UUID id) {
        return id == null || resolve(container, id) != null;
    }

    /**
     * Null endpoint means ground. A missing body returns null, never an implicit ground attachment.
     */
    public static NativePair open(ServerSubLevelContainer container, UUID a, UUID b) {
        if (Objects.equals(a, b))
            throw Diagnostic.invalid("coincident_endpoints", "Expected two distinct endpoints");
        var first = resolve(container, a);
        var second = resolve(container, b);
        if (a != null && first == null || b != null && second == null) return null;
        return new NativePair(container, first, second);
    }

    private boolean live() {
        return !closed
                && container.physicsSystem() == scene
                && (first == null || !first.isRemoved())
                && (second == null || !second.isRemoved());
    }

    public boolean valid() {
        if (!live()) return false;
        for (int i = 0; i < handles.size(); i++) if (!handles.get(i).isValid()) return false;
        return true;
    }

    /** Add a native constraint. The caller supplies the finished frames and axes. */
    public <T extends PhysicsConstraintHandle> T add(
            PhysicsConstraintConfiguration<T> configuration) {
        if (!live()) throw Diagnostic.state("inactive_pair", "Inactive pair");
        T handle =
                scene.getPipeline()
                        .addConstraint(first, second, Objects.requireNonNull(configuration));
        if (handle == null || !handle.isValid())
            throw Diagnostic.state("native_unavailable", "Native constraint unavailable");
        handles.add(handle);
        return handle;
    }

    public void wake() {
        if (!live()) throw Diagnostic.state("inactive_pair", "Inactive pair");
        var pipeline = scene.getPipeline();
        if (first != null) pipeline.wakeUp(first);
        if (second != null) pipeline.wakeUp(second);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        if (container.physicsSystem() != scene) return;
        release(handles);
    }

    static void release(ArrayList<PhysicsConstraintHandle> handles) {
        RuntimeException failure = null;
        while (!handles.isEmpty()) {
            var handle = handles.removeLast();
            try {
                if (handle.isValid()) handle.remove();
            } catch (RuntimeException ex) {
                if (failure == null) failure = ex;
                else if (failure != ex) failure.addSuppressed(ex);
            }
        }
        if (failure != null) throw failure;
    }
}
