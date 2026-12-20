package com.mikoalopex.sableclevislib.core;

import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Direct, level-local access to one native constraint per namespaced key. Declarations live until
 * removal or level shutdown. No persistence or motion policy. Use fresh configuration values on
 * each creation. Never retain or remove a borrowed handle.
 */
public final class NativeConstraints
        extends ConstraintSet<ResourceLocation, NativeConstraints.Link<?>> {
    @FunctionalInterface
    public interface Step<H extends PhysicsConstraintHandle> {
        /** Write only the borrowed handle. Do not change membership from a physics callback. */
        void update(H handle, double seconds);
    }

    private NativeConstraints(ServerLevel level) {
        super(level);
    }

    public static NativeConstraints in(ServerLevel level) {
        return service(level, NativeConstraints.class, NativeConstraints::new);
    }

    /** Use the same namespace and UUID to locate a link after its native handle changes. */
    public static ResourceLocation key(String namespace, UUID id) {
        return ResourceLocation.fromNamespaceAndPath(namespace, id.toString());
    }

    public Optional<Link<?>> find(ResourceLocation key) {
        return Optional.ofNullable(lookup(key));
    }

    /** The factory runs at tick end and again after endpoint reload. One null UUID means ground. */
    public <H extends PhysicsConstraintHandle> Link<H> create(
            ResourceLocation key,
            UUID first,
            UUID second,
            Supplier<? extends PhysicsConstraintConfiguration<H>> factory) {
        var link = new Link<>(key, Objects.requireNonNull(factory));
        submit(link, first, second);
        return link;
    }

    public final class Link<H extends PhysicsConstraintHandle> extends Entry<ResourceLocation> {
        private final Supplier<? extends PhysicsConstraintConfiguration<H>> factory;
        private Consumer<H> settings;
        private Step<H> updater;
        private NativePair pair;
        private H handle;
        private boolean configuring;

        private Link(
                ResourceLocation key,
                Supplier<? extends PhysicsConstraintConfiguration<H>> factory) {
            super(NativeConstraints.this, key);
            this.factory = factory;
        }

        /**
         * Replace the writer, replayed at tick end on a live or recreated handle. Omitted
         * properties retain their values on a live handle. Recreate to clear a setting for which
         * the native API has no reset operation.
         */
        public Link<H> configure(Consumer<H> writer) {
            ensureEditable();
            settings = Objects.requireNonNull(writer);
            schedule(this);
            return this;
        }

        /** At most one writer per step. Pass null to stop stepping. */
        public Link<H> onStep(Step<H> writer) {
            ensureEditable();
            updater = writer;
            schedule(this);
            return this;
        }

        private void checkWriter() {
            if (configuring)
                throw Diagnostic.state(
                        "link_edit", "Cannot edit this link from its factory or settings writer");
        }

        private void ensureEditable() {
            checkEdit();
            checkWriter();
            if (phase() == Phase.REMOVED)
                throw Diagnostic.state("removed_constraint", "Removed constraint");
        }

        public void remove() {
            checkWriter();
            retire(this, diagnostic());
        }

        @Override
        protected void apply() {
            if (pair != null && (invalidated || !valid())) detach();
            invalidated = false;
            if (pair == null) pair = NativePair.open(observed, first, second);
            if (pair == null) {
                waitForBodies(this);
                return;
            }
            configuring = true;
            try {
                if (handle == null) handle = pair.add(factory.get());
                if (settings != null) settings.accept(handle);
            } finally {
                configuring = false;
            }
            pair.wake();
            activate(this, updater != null);
        }

        @Override
        protected StepResult step(double dt) {
            updater.update(handle, dt);
            return StepResult.CONTINUE;
        }

        @Override
        protected boolean valid() {
            return pair != null && pair.valid();
        }

        @Override
        protected void detach() {
            var previous = pair;
            discard();
            if (previous != null) previous.close();
        }

        @Override
        protected void discard() {
            pair = null;
            handle = null;
        }
    }
}
