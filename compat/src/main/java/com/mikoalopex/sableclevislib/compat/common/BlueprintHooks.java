package com.mikoalopex.sableclevislib.compat.common;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.JointGroup;
import com.mikoalopex.sableclevislib.api.JointRef;
import com.mojang.logging.LogUtils;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Server-thread hooks for one registered owner. Treat blueprint data as untrusted. Validate the
 * destination block type and ownership before changing it. Use {@link #accept} for per-entry
 * validation. Do not remove or redeclare the submitted joints inside callbacks.
 */
public interface BlueprintHooks {
    /**
     * Adds safe owner fields to a detached copy of the source joint metadata.
     *
     * @param level source level
     * @param source active reference being exported
     * @param data mutable export data, subject to the joint metadata limit
     */
    default void capture(ServerLevel level, JointRef source, CompoundTag data) {}

    /** Why a source joint did not receive a working copy. */
    enum SkipReason {
        /** The other endpoint belongs to the static world. */
        GROUND,
        /** Only one endpoint was selected for export. */
        OUTSIDE_SELECTION,
        /** At least one endpoint was not placed or no longer exists. */
        MISSING_ENDPOINT,
        /** The allocated joint key is already occupied. */
        OCCUPIED,
        /** Invalid request or mapping with at least one identifiable destination. */
        INVALID,
        /** Owner validation refused this entry. */
        REJECTED
    }

    /**
     * Adds safe lookup fields for a connection deliberately excluded at capture. The output starts
     * empty. Do not export the other endpoint or mutate the original block.
     *
     * @param level source level
     * @param source connection touching the selected body
     * @param selected original UUID of the only selected endpoint
     * @param reason ground or outside the selection
     * @param data mutable notification metadata, limited like ordinary owner data
     */
    default void captureSkipped(
            ServerLevel level,
            JointRef source,
            UUID selected,
            SkipReason reason,
            CompoundTag data) {}

    /**
     * Validates one candidate before the accepted owner group is built. Returning false or throwing
     * rejects only this entry on ordinary copies and aborts a strict placement. Validate without
     * modifying blocks. Metadata edits on accepted entries are retained.
     *
     * @param copy placement restricted to this candidate and its two endpoint mappings
     * @param source original joint UUID
     * @param entry proposed copy
     * @return true to include the candidate in beforeRestore
     */
    default boolean accept(Restore copy, UUID source, Entry entry) {
        return true;
    }

    /**
     * Clears stale references on placed blocks. Check that the copied block still refers to the
     * source UUID before changing it. Register compensation before a strict cleanup. This
     * notification never creates a joint and may be the only callback for an owner.
     *
     * @param copy placement with no joints and only the verified, placed endpoint mappings
     * @param source original joint UUID
     * @param reason reason for skipping this connection
     * @param data detached notification data or the rejected candidate's original metadata. May be
     *     empty when no safe metadata is available
     */
    default void skipped(Restore copy, UUID source, SkipReason reason, CompoundTag data) {}

    /**
     * Checks the whole owner mapping and optionally rewrites metadata before submission.
     *
     * @param copy placement context containing only accepted joints for this owner
     */
    default void beforeRestore(Restore copy) {}

    /**
     * Connects destination blocks while the host can still reject synchronous submission.
     *
     * @param copy same context passed to beforeRestore
     * @param group submitted references keyed by the new UUID strings, still pending
     */
    default void afterRestore(Restore copy, JointGroup group) {}

    /**
     * Runs once at the native activation flush. A failure still rolls back the linked groups and
     * registered compensations. The external host may already have finished its placement.
     *
     * @param copy context of the activated copy
     * @param group active references for this owner
     */
    default void activated(Restore copy, JointGroup group) {}

    /**
     * One copied declaration. Data is copied into the new reference after beforeRestore returns.
     *
     * @param target new joint UUID
     * @param joint declaration in the destination level
     * @param data detached, mutable owner metadata
     */
    record Entry(UUID target, Joint joint, CompoundTag data) {}

    /**
     * Translation between source and destination storage coordinates. World rotation belongs to the
     * host's body pose.
     *
     * @param target new body UUID
     * @param offset translation in blocks, empty if the original plot origin is unavailable
     */
    record Body(UUID target, Optional<BlockPos> offset) {
        /**
         * Retains a stable translation even if the caller reuses a mutable position.
         *
         * @param target destination body identifier
         * @param offset translation in blocks
         * @throws NullPointerException for null arguments
         */
        public Body {
            java.util.Objects.requireNonNull(target);
            offset = offset.map(BlockPos::immutable);
        }

        static Body placed(
                BlueprintJoints.Destination destination,
                UUID source,
                BlueprintFrames frame,
                BlockPos from) {
            var translation =
                    from == null
                            ? destination
                                    .sourceOrigin(frame.blueprintId(), source)
                                    .map(frame.offset()::subtract)
                            : Optional.of(from.offset(frame.offset()));
            return new Body(frame.body(), translation);
        }
    }

    /**
     * Mappings for the current validation, notification or accepted group. Valid only during
     * callbacks.
     */
    final class Restore {
        private final ServerLevel level;
        private final ResourceLocation owner;
        private final boolean strict;
        private final Map<UUID, Entry> joints;
        private final Map<UUID, Body> bodies;
        private final ArrayDeque<Runnable> undo = new ArrayDeque<>();

        Restore(
                ServerLevel level,
                ResourceLocation owner,
                boolean strict,
                Map<UUID, Entry> joints,
                Map<UUID, Body> bodies) {
            this.level = level;
            this.owner = owner;
            this.strict = strict;
            this.joints = Map.copyOf(joints);
            this.bodies = Map.copyOf(bodies);
        }

        /**
         * Returns the level receiving the copy.
         *
         * @return destination server level
         */
        public ServerLevel level() {
            return level;
        }

        /**
         * Identifies this callback registration.
         *
         * @return registered owner of the copied joints
         */
        public ResourceLocation owner() {
            return owner;
        }

        /**
         * Identifies a placement that requires all archived joints.
         *
         * @return true for synchronous all-or-nothing restoration
         */
        public boolean strict() {
            return strict;
        }

        /**
         * Resolves joint identities and metadata.
         *
         * @return immutable index from original joint UUID to destination entry
         */
        public Map<UUID, Entry> joints() {
            return joints;
        }

        /**
         * Resolves endpoint identities and plot translations.
         *
         * @return immutable index from original endpoint UUID to destination body
         */
        public Map<UUID, Body> bodies() {
            return bodies;
        }

        /**
         * Checks whether a source has a coordinate translation. UUID mappings alone are sufficient
         * for owners that never need to resolve an original block position.
         *
         * @param source original body UUID
         * @return true if the translation is available for this source
         */
        public boolean canMapBlock(UUID source) {
            var mapping = bodies.get(source);
            return mapping != null && mapping.offset().isPresent();
        }

        /**
         * Maps a block in an original endpoint plot and checks destination plot membership. This
         * does not establish that a particular block was copied.
         *
         * @param source original body UUID
         * @param position original block storage coordinates
         * @return block storage coordinates in the destination plot
         * @throws IllegalArgumentException for a missing translation or a position outside the
         *     destination plot
         * @throws NullPointerException for null arguments
         */
        public BlockPos mapBlock(UUID source, BlockPos position) {
            var mapping = bodies.get(source);
            if (mapping == null) throw new IllegalArgumentException("Unknown blueprint endpoint");
            var container = SubLevelContainer.getContainer(level);
            var body = container == null ? null : container.getSubLevel(mapping.target());
            var offset =
                    mapping.offset()
                            .orElseThrow(
                                    () ->
                                            new IllegalArgumentException(
                                                    "Source plot origin unavailable"));
            var result = position.offset(offset).immutable();
            if (body == null
                    || body.isRemoved()
                    || level.isOutsideBuildHeight(result)
                    || !body.getPlot().contains(new ChunkPos(result)))
                throw new IllegalArgumentException("Block outside destination plot");
            return result;
        }

        /**
         * Registers compensation before modifying external state. Actions run once in reverse order
         * on failure, cancellation or shutdown before activation. Avoid service access at shutdown.
         *
         * @param action restores the destination block or owner index to its previous state
         * @throws NullPointerException if the action is null
         */
        public void onRollback(Runnable action) {
            undo.push(action);
        }

        boolean hasUndo() {
            return !undo.isEmpty();
        }

        void rollback() {
            while (!undo.isEmpty()) {
                try {
                    undo.pop().run();
                } catch (RuntimeException ex) {
                    LogUtils.getLogger()
                            .warn("Cannot undo blueprint owner changes for {}", owner, ex);
                }
            }
        }
    }
}
