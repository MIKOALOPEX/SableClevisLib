package com.mikoalopex.sableclevislib.compat.common;

import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.JointGroup;
import com.mikoalopex.sableclevislib.api.JointRef;
import com.mikoalopex.sableclevislib.api.JointSnapshot;
import com.mikoalopex.sableclevislib.compat.BlueprintOwners;
import com.mikoalopex.sableclevislib.compat.common.BlueprintHooks.SkipReason;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mojang.logging.LogUtils;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;

import java.io.IOException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Filters and restores persistent body pairs independently of the schematic provider. */
public final class BlueprintJoints {
    /**
     * Export result for callers that only need the joint count and budget status.
     *
     * @param saved number of restorable joints, excluding cleanup notices
     * @param limitExceeded true when a budget prevented export
     */
    public record SaveResult(int saved, boolean limitExceeded) {}

    /**
     * Detailed capture outcome. A refused capture leaves the output empty.
     *
     * @param saved number of restorable joints, excluding notices
     * @param limitExceeded true if any size or count limit prevented export
     * @param ownerRejected true if an owner refused export or its callback failed
     * @param skipped number of cleanup notices written separately from joint requests
     */
    public record CaptureResult(
            int saved, boolean limitExceeded, boolean ownerRejected, int skipped) {}

    /** Resolves only bodies created by the current placement operation. */
    @FunctionalInterface
    public interface Destination {
        /**
         * Resolves a saved body to its new plot.
         *
         * @param id body index assigned at capture
         * @param source original body UUID to verify against the host mapping
         * @return destination body and translation into its plot, in blocks
         * @throws IllegalArgumentException if the mapping is missing or inconsistent
         */
        BlueprintFrames resolve(int id, UUID source);

        /**
         * Supplies a verified original plot origin for a copy without stored block translations.
         * The default keeps UUID mappings available without inferring a block position.
         *
         * @param id body index assigned at capture
         * @param source original body UUID
         * @return original block storage coordinates of the blueprint origin, if known
         */
        default Optional<BlockPos> sourceOrigin(int id, UUID source) {
            return Optional.empty();
        }
    }

    private BlueprintJoints() {}

    private static boolean enabled(Clevis service, ResourceLocation owner) {
        return BlueprintOwners.registered(owner) && JointSnapshot.hasStore(service, owner);
    }

    /**
     * Writes a best-effort copy. Use {@link #captureDetailed} before destructive operations.
     *
     * @param level source level on its server thread
     * @param selection frames with distinct bodies and indices
     * @param data dedicated output compound, whose entries will be replaced
     * @throws IllegalArgumentException if the selection contains duplicate frames
     * @throws IllegalStateException if the service is unavailable or access is off-thread
     */
    public static void save(
            ServerLevel level, Collection<BlueprintFrames> selection, CompoundTag data) {
        captureDetailed(level, selection, data);
    }

    /**
     * Captures joints under the same limits as {@link #captureDetailed}. Owner failures abort the
     * operation so a refused export cannot be confused with an empty selection.
     *
     * @param level source level on its server thread outside physics callbacks
     * @param selection frames with distinct bodies and indices
     * @param data dedicated output compound, whose entries will be replaced
     * @return exported joint count and budget status
     * @throws IllegalArgumentException if the selection contains duplicate frames
     * @throws IllegalStateException on owner rejection, unavailable service or invalid timing
     */
    public static SaveResult capture(
            ServerLevel level, Collection<BlueprintFrames> selection, CompoundTag data) {
        var result = captureDetailed(level, selection, data);
        if (result.ownerRejected()) throw new IllegalStateException("Owner rejected joint export");
        return new SaveResult(result.saved(), result.limitExceeded());
    }

    /**
     * Captures active UUID-keyed joints between selected bodies for registered owners with open
     * stores. Ground and one-sided links can produce cleanup notices for registered hooks, even
     * when the selection contains only one body. Temporary requests are excluded. Limits are 1024
     * requests and notices combined, 1 MiB per request, 64 KiB per metadata tag and 4 MiB for
     * requests and metadata together. A budget failure never writes a partial list.
     *
     * @param level source level on its server thread outside physics callbacks
     * @param selection frames with distinct bodies and indices
     * @param data dedicated output compound, whose entries will be replaced
     * @return joint and cleanup counts, overflow status and owner rejection status
     * @throws IllegalArgumentException if the selection contains duplicate frames
     * @throws IllegalStateException if the service is unavailable or access is off-thread
     */
    public static CaptureResult captureDetailed(
            ServerLevel level, Collection<BlueprintFrames> selection, CompoundTag data) {
        data.remove("format");
        data.remove("entries");
        data.remove("skipped");
        if (selection.isEmpty()) return new CaptureResult(0, false, false, 0);
        var service = Clevis.in(level);
        var frames = new HashMap<UUID, BlueprintFrames>();
        var indices = new HashSet<Integer>();
        for (var frame : selection) {
            if (!indices.add(frame.blueprintId()) || frames.put(frame.body(), frame) != null)
                throw new IllegalArgumentException("Duplicate blueprint frame");
        }
        var entries = new ListTag();
        var skipped = new ListTag();
        long bytes = 0L;
        for (var frame : selection) {
            for (var ref : service.connected(frame.body())) {
                var owner = ref.key().owner();
                if (ref.temporary() || !enabled(service, owner)) continue;
                var id = ref.key().uuid();
                if (id.isEmpty()) continue;
                var joint = ref.request();
                var first = frames.get(joint.a().body());
                var second = frames.get(joint.b().body());
                // A owns complete pairs. Either endpoint can own a one-sided notice.
                if (first != null && !first.body().equals(frame.body())) continue;
                var hooks = BlueprintOwners.hooks(owner);
                SkipReason reason = null;
                if (first == null || second == null) {
                    if (hooks == null) continue;
                    reason =
                            joint.a().isGround() || joint.b().isGround()
                                    ? SkipReason.GROUND
                                    : SkipReason.OUTSIDE_SELECTION;
                } else if (ref.phase() != Phase.ACTIVE) continue;
                byte[] payload = null;
                if (reason == null) {
                    var snapshot = JointSnapshot.capture(ref);
                    var local =
                            BlueprintFrames.map(
                                    level, snapshot.joint().nearestEntry(), frame, second);
                    payload = BlueprintCodec.encode(new JointSnapshot(local, snapshot.batches()));
                }
                var custom = reason == null ? ref.customData() : new CompoundTag();
                if (hooks != null) {
                    try {
                        if (reason == null) hooks.capture(level, ref, custom);
                        else hooks.captureSkipped(level, ref, frame.body(), reason, custom);
                    } catch (RuntimeException failure) {
                        LogUtils.getLogger()
                                .warn("Cannot export joint data for {}", owner, failure);
                        return new CaptureResult(0, false, true, 0);
                    }
                }
                try {
                    bytes +=
                            (payload == null ? 0L : payload.length)
                                    + JointRef.customDataSize(custom);
                } catch (IllegalArgumentException invalid) {
                    LogUtils.getLogger()
                            .warn("Invalid or oversized metadata for {}", owner, invalid);
                    return new CaptureResult(0, true, false, 0);
                }
                if (entries.size() + skipped.size() >= BlueprintCodec.MAX_RECORDS
                        || payload != null && payload.length > BlueprintCodec.MAX_RECORD_BYTES
                        || bytes > BlueprintCodec.MAX_BYTES) {
                    LogUtils.getLogger()
                            .warn(
                                    "Skipping Clevis export: {} of {} records, {} of {} bytes, last request {} of {} bytes",
                                    entries.size() + skipped.size() + 1,
                                    BlueprintCodec.MAX_RECORDS,
                                    bytes,
                                    BlueprintCodec.MAX_BYTES,
                                    payload == null ? 0 : payload.length,
                                    BlueprintCodec.MAX_RECORD_BYTES);
                    return new CaptureResult(0, true, false, 0);
                }
                var tag = new CompoundTag();
                tag.putString("owner", owner.toString());
                tag.putUUID("id", id.get());
                tag.putInt("a", frame.blueprintId());
                if (!custom.isEmpty()) tag.put("custom", hooks == null ? custom : custom.copy());
                if (hooks != null) {
                    tag.putUUID("bodyA", frame.body());
                    tag.putIntArray("fromA", coordinates(frame.offset()));
                }
                if (reason != null) {
                    tag.putString("reason", reason.name());
                    skipped.add(tag);
                    continue;
                }
                tag.putInt("b", second.blueprintId());
                tag.putByteArray("request", payload);
                if (hooks != null) {
                    tag.putUUID("bodyB", second.body());
                    tag.putIntArray("fromB", coordinates(second.offset()));
                }
                entries.add(tag);
            }
        }
        BlueprintCodec.write(data, entries, skipped);
        return new CaptureResult(entries.size(), false, false, skipped.size());
    }

    /**
     * Queues best-effort restoration after the host finishes placement. Invalid or unavailable
     * records are skipped individually. Hooks can reject individual entries in {@link
     * BlueprintHooks#accept}. An unsupported format, malformed list or excessive total is logged
     * and rejected before invoking the destination or allocating IDs. Use {@link #restore} when the
     * host can roll back a failed submission.
     *
     * @param level destination level on its server thread
     * @param data captured compound
     * @param destination mapping limited to the newly placed bodies
     * @param allocate supplies a fresh UUID once per distinct joint or batch ID in this copy
     * @throws IllegalStateException if service access is off-thread or the level is closed
     */
    public static void place(
            ServerLevel level,
            CompoundTag data,
            Destination destination,
            UnaryOperator<UUID> allocate) {
        var placement = read(level, data, destination, allocate, false);
        var server = level.getServer();
        if (!placement.isEmpty())
            server.tell(new TickTask(server.getTickCount(), () -> placement.restore(level, false)));
    }

    /**
     * Validates all entries and submits groups synchronously, rolling back earlier submissions on
     * error. Native activation still occurs at the level flush. Keep the returned handles if the
     * host may roll back after submission. A rejected candidate aborts the entire operation. A
     * notice-only placement runs its cleanup callbacks and returns an empty list.
     *
     * @param level destination level on its server thread outside physics callbacks
     * @param data captured compound, empty for a copy without joints
     * @param destination mapping limited to the newly placed bodies
     * @param allocate supplies a fresh UUID once per distinct joint or batch ID in this copy
     * @return immutable list of submitted groups, one per owner
     * @throws IllegalArgumentException for invalid records, remappings or size limits
     * @throws IllegalStateException for missing owners, bodies, unavailable service or invalid
     *     timing
     */
    public static List<JointGroup> restore(
            ServerLevel level,
            CompoundTag data,
            Destination destination,
            UnaryOperator<UUID> allocate) {
        return read(level, data, destination, allocate, true).restore(level, true);
    }

    private static int[] coordinates(BlockPos offset) {
        return new int[] {offset.getX(), offset.getY(), offset.getZ()};
    }

    private static BlockPos offset(CompoundTag tag, String key) {
        int[] coordinates = tag.getIntArray(key);
        if (coordinates.length != 3)
            throw new IllegalArgumentException("Missing source plot mapping");
        return new BlockPos(coordinates[0], coordinates[1], coordinates[2]);
    }

    private static JointPlacement read(
            ServerLevel level,
            CompoundTag data,
            Destination destination,
            UnaryOperator<UUID> allocate,
            boolean strict) {
        var placement = new JointPlacement();
        if (data.isEmpty()) return placement;
        BlueprintCodec.Input input;
        try {
            input = BlueprintCodec.inspect(data, strict);
        } catch (IllegalArgumentException invalid) {
            if (strict) throw invalid;
            LogUtils.getLogger().warn("Skipping Clevis blueprint data: {}", invalid.getMessage());
            return placement;
        }

        var service = Clevis.in(level);
        var identities = copyIdentities(allocate);
        int rejected = 0;
        for (int i = 0; i < input.size(); i++) {
            boolean notice = input.notice(i);
            var tag = input.row(i);
            var owner = ResourceLocation.tryParse(tag.getString("owner"));
            if (owner == null) {
                if (strict) throw new IllegalArgumentException("Invalid joint owner at index " + i);
                rejected++;
                continue;
            }
            if (!enabled(service, owner)) {
                if (strict)
                    throw new IllegalStateException("Blueprint joint owner unavailable: " + owner);
                continue;
            }
            var hooks = BlueprintOwners.hooks(owner);
            CompoundTag custom = null;
            JointSnapshot legacy = null;
            try {
                if (!tag.hasUUID("id") || !tag.contains("a", Tag.TAG_INT))
                    throw new IllegalArgumentException("Incomplete joint entry");
                custom = input.metadata(i, tag);
                var source = tag.getUUID("id");
                if (notice) {
                    var reason = SkipReason.valueOf(tag.getString("reason"));
                    if (hooks == null
                            || tag.contains("request")
                            || tag.contains("b")
                            || reason != SkipReason.GROUND
                                    && reason != SkipReason.OUTSIDE_SELECTION)
                        throw new IllegalArgumentException("Invalid cleanup notice");
                    var mapping = resolveNotice(destination, tag, true, null);
                    placement.notice(owner, source, reason, custom, mapping, strict);
                    continue;
                }
                var snapshot = BlueprintCodec.decode(tag);
                var joint = snapshot.joint();
                boolean mapped =
                        tag.contains("bodyA")
                                || tag.contains("bodyB")
                                || tag.contains("fromA")
                                || tag.contains("fromB");
                if (mapped
                        && (!tag.getUUID("bodyA").equals(joint.a().body())
                                || !tag.getUUID("bodyB").equals(joint.b().body())))
                    throw new IllegalArgumentException("Conflicting original body");
                if (!mapped) legacy = snapshot;
                placement.add(
                        level,
                        destination,
                        identities,
                        owner,
                        source,
                        tag.getInt("a"),
                        tag.getInt("b"),
                        snapshot,
                        custom,
                        !mapped || hooks == null ? null : offset(tag, "fromA"),
                        !mapped || hooks == null ? null : offset(tag, "fromB"));
            } catch (IOException | RuntimeException invalid) {
                if (strict)
                    throw new IllegalArgumentException("Invalid joint at index " + i, invalid);
                if (!notice && hooks != null && tag.hasUUID("id")) {
                    var mapped = resolveNotice(destination, tag, false, legacy);
                    if (!mapped.isEmpty())
                        placement.notice(
                                owner,
                                tag.getUUID("id"),
                                mapped.size() == 1
                                        ? SkipReason.MISSING_ENDPOINT
                                        : SkipReason.INVALID,
                                custom == null ? new CompoundTag() : custom,
                                mapped,
                                false);
                }
                rejected++;
            }
        }
        if (rejected > 0)
            LogUtils.getLogger().warn("Skipped {} invalid Clevis blueprint entries", rejected);
        return placement;
    }

    // Resolve only against the host's placement. Never look up original bodies in the world.
    private static Map<UUID, BlueprintHooks.Body> resolveNotice(
            Destination destination, CompoundTag tag, boolean single, JointSnapshot legacy) {
        var mapped = new HashMap<UUID, BlueprintHooks.Body>();
        for (int side = 0; side < (single ? 1 : 2); side++) {
            try {
                var index = side == 0 ? "a" : "b";
                if (!tag.contains(index, Tag.TAG_INT))
                    throw new IllegalArgumentException("Missing frame");
                int id = tag.getInt(index);
                UUID source;
                BlockPos from;
                if (legacy != null) {
                    // Earlier copies stored source identities only in the relative request.
                    var anchor = side == 0 ? legacy.joint().a() : legacy.joint().b();
                    if (anchor.isGround()) continue;
                    source = anchor.body();
                    from = null;
                } else {
                    source = tag.getUUID(side == 0 ? "bodyA" : "bodyB");
                    from = offset(tag, side == 0 ? "fromA" : "fromB");
                }
                var frame = destination.resolve(id, source);
                if (frame.blueprintId() != id || source.equals(frame.body()))
                    throw new IllegalArgumentException("Invalid cleanup destination");
                mapped.put(source, BlueprintHooks.Body.placed(destination, source, frame, from));
            } catch (RuntimeException missing) {
                if (single) throw missing;
                // A damaged pair can still identify the other placed endpoint.
            }
        }
        return mapped;
    }

    // Keep shared batches intact within one placement, even with a stateless UUID supplier.
    private static UnaryOperator<UUID> copyIdentities(UnaryOperator<UUID> allocate) {
        var copies = new HashMap<UUID, UUID>();
        var assigned = new HashSet<UUID>();
        return source ->
                copies.computeIfAbsent(
                        source,
                        original -> {
                            var copy = allocate.apply(original);
                            if (copy == null || copy.equals(original) || !assigned.add(copy))
                                throw new IllegalArgumentException(
                                        "Expected a fresh blueprint UUID");
                            return copy;
                        });
    }
}
