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
    /**
     * Updates an active native constraint during physics.
     *
     * @param <H> Sable handle type borrowed for one invocation
     */
    @FunctionalInterface
    public interface Step<H extends PhysicsConstraintHandle> {
        /**
         * Writes only the supplied handle. Do not retain it or modify service membership. A runtime
         * failure is recorded on the link at the next flush.
         *
         * @param handle live native handle for this call
         * @param seconds duration of the physics step in seconds
         */
        void update(H handle, double seconds);
    }

    private NativeConstraints(ServerLevel level) {
        super(level);
    }

    /**
     * Obtains the native service for this level.
     *
     * @param level owning server level
     * @return the level-local service
     * @throws IllegalStateException if called off the server thread
     */
    public static NativeConstraints in(ServerLevel level) {
        return service(level, NativeConstraints.class, NativeConstraints::new);
    }

    /**
     * Builds a stable key independently of native handle recreation.
     *
     * @param namespace valid resource namespace of the calling mod
     * @param id persistent identifier chosen by the caller
     * @return resource key with the UUID as its path
     * @throws net.minecraft.ResourceLocationException if the namespace is invalid
     * @throws NullPointerException if the namespace or identifier is null
     */
    public static ResourceLocation key(String namespace, UUID id) {
        return ResourceLocation.fromNamespaceAndPath(namespace, id.toString());
    }

    /**
     * Looks up a declaration without forcing native creation.
     *
     * @param key service-local resource key
     * @return registered link, or empty if absent
     * @throws IllegalStateException if closed or off the server thread
     */
    public Optional<Link<?>> find(ResourceLocation key) {
        return Optional.ofNullable(lookup(key));
    }

    /**
     * Queues a link. The factory runs at tick end and again when a binding is recreated. Failures
     * during creation appear on the returned link.
     *
     * @param <H> handle produced by the Sable configuration
     * @param key non-null key that must not be occupied in this level's native service
     * @param first first body UUID or null for ground
     * @param second distinct second UUID or null for ground
     * @param factory supplies a fresh configuration with endpoint-local frames
     * @return newly queued link
     * @throws NullPointerException if the key or factory is null
     * @throws IllegalArgumentException for a duplicate key or equal endpoints
     * @throws IllegalStateException if closed, off the server thread or inside a physics step
     */
    public <H extends PhysicsConstraintHandle> Link<H> create(
            ResourceLocation key,
            UUID first,
            UUID second,
            Supplier<? extends PhysicsConstraintConfiguration<H>> factory) {
        var link = new Link<>(key, Objects.requireNonNull(factory));
        submit(link, first, second);
        return link;
    }

    /**
     * Owns one native constraint and replays its settings after recreation. Edit only on the server
     * thread outside physics steps and this link's factory and settings callbacks.
     *
     * @param <H> Sable handle type
     */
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
         * Replaces the settings writer. It runs at tick end on a live or recreated handle. Omitted
         * settings remain on a live handle. Recreate the link to clear settings without a native
         * reset operation.
         *
         * @param writer callback that configures the borrowed handle without retaining it
         * @return this link
         * @throws NullPointerException if the writer is null
         * @throws IllegalStateException if the link is removed or edits are unsafe
         */
        public Link<H> configure(Consumer<H> writer) {
            ensureEditable();
            settings = Objects.requireNonNull(writer);
            schedule(this);
            return this;
        }

        /**
         * Replaces the single per-step callback at the next flush.
         *
         * @param writer physics callback or null to disable stepping
         * @return this link
         * @throws IllegalStateException if the link is removed or edits are unsafe
         */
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

        /**
         * Unregisters this link and schedules native cleanup. Repeated calls while the level is
         * open are harmless.
         *
         * @throws IllegalStateException if the service is closed or edits are unsafe
         */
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
