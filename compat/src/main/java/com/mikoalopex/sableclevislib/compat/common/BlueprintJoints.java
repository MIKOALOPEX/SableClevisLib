package com.mikoalopex.sableclevislib.compat.common;

import com.google.gson.Gson;
import com.google.gson.stream.JsonReader;
import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.JointGroup;
import com.mikoalopex.sableclevislib.api.JointSnapshot;
import com.mikoalopex.sableclevislib.compat.BlueprintOwners;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mojang.logging.LogUtils;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Filters and restores persistent body pairs independently of the schematic provider. */
public final class BlueprintJoints {
    /**
     * Capture outcome. A refused capture leaves the output empty. A successful empty selection has
     * a count of zero and does not exceed the budget.
     *
     * @param saved number of records written
     * @param limitExceeded true if any size or count limit prevented export
     */
    public record SaveResult(int saved, boolean limitExceeded) {}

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
    }

    private static final Gson JSON = new Gson();
    private static final int MAX_RECORDS = 1024;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_RECORD_BYTES = 1024 * 1024;

    private BlueprintJoints() {}

    private static boolean enabled(Clevis service, ResourceLocation owner) {
        return BlueprintOwners.registered(owner) && JointSnapshot.hasStore(service, owner);
    }

    /**
     * Writes a best-effort copy. Use {@link #capture} before destructive operations.
     *
     * @param level source level on its server thread
     * @param selection frames with distinct bodies and indices
     * @param data dedicated output compound, whose entries will be replaced
     * @throws IllegalArgumentException if the selection contains duplicate frames
     * @throws IllegalStateException if the service is unavailable or access is off-thread
     */
    public static void save(
            ServerLevel level, Collection<BlueprintFrames> selection, CompoundTag data) {
        capture(level, selection, data);
    }

    /**
     * Captures active UUID-keyed joints between selected bodies for registered owners with open
     * stores. Ground links and temporary requests are excluded. Limits are 1024 records, 1 MiB per
     * request and 4 MiB in total. A budget failure never writes a partial list.
     *
     * @param level source level on its server thread outside physics callbacks
     * @param selection frames with distinct bodies and indices
     * @param data dedicated output compound, whose entries will be replaced
     * @return written count and overflow status
     * @throws IllegalArgumentException if the selection contains duplicate frames
     * @throws IllegalStateException if the service is unavailable or access is off-thread
     */
    public static SaveResult capture(
            ServerLevel level, Collection<BlueprintFrames> selection, CompoundTag data) {
        data.remove("entries");
        if (selection.size() < 2) return new SaveResult(0, false);
        var service = Clevis.in(level);
        var frames = new HashMap<UUID, BlueprintFrames>();
        var indices = new HashSet<Integer>();
        for (var frame : selection) {
            if (!indices.add(frame.blueprintId()) || frames.put(frame.body(), frame) != null)
                throw new IllegalArgumentException("Duplicate blueprint frame");
        }
        var entries = new ListTag();
        int bytes = 0;
        for (var frame : selection) {
            for (var ref : service.connected(frame.body())) {
                if (ref.phase() != Phase.ACTIVE
                        || ref.temporary()
                        || !enabled(service, ref.key().owner())) continue;
                var joint = ref.request();
                // Only A exports the pair. Both ends must be selected moving bodies.
                if (joint.a().isGround() || joint.b().isGround()) continue;
                if (!frame.body().equals(joint.a().body())) continue;
                var second = frames.get(joint.b().body());
                if (second == null) continue;
                var id = ref.key().uuid();
                if (id.isEmpty()) continue;
                var snapshot = JointSnapshot.capture(ref);
                var local =
                        BlueprintFrames.map(level, snapshot.joint().nearestEntry(), frame, second);
                byte[] payload =
                        JSON.toJson(new JointSnapshot(local, snapshot.batches()))
                                .getBytes(StandardCharsets.UTF_8);
                bytes += payload.length;
                if (entries.size() >= MAX_RECORDS
                        || payload.length > MAX_RECORD_BYTES
                        || bytes > MAX_BYTES) {
                    LogUtils.getLogger()
                            .warn(
                                    "Clevis blueprint exceeds the joint budget. No Clevis joints were exported.");
                    return new SaveResult(0, true);
                }
                var tag = new CompoundTag();
                tag.putString("owner", ref.key().owner().toString());
                tag.putUUID("id", id.get());
                tag.putInt("a", frame.blueprintId());
                tag.putInt("b", second.blueprintId());
                tag.putByteArray("request", payload);
                entries.add(tag);
            }
        }
        if (!entries.isEmpty()) data.put("entries", entries);
        return new SaveResult(entries.size(), false);
    }

    /**
     * Queues best-effort restoration after the host finishes placement. Invalid or unavailable
     * records are skipped. Use {@link #restore} when the host can roll back a failed submission.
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
     * host may roll back after submission.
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

    private static JointPlacement read(
            ServerLevel level,
            CompoundTag data,
            Destination destination,
            UnaryOperator<UUID> allocate,
            boolean strict) {
        var placement = new JointPlacement();
        if (data.isEmpty()) return placement;
        var entries = data.getList("entries", Tag.TAG_COMPOUND);
        if (entries.isEmpty() || entries.size() > MAX_RECORDS) {
            if (strict) throw new IllegalArgumentException("Invalid blueprint joint list");
            return placement;
        }
        var service = Clevis.in(level);
        var identities = copyIdentities(allocate);
        int bytes = 0;
        int rejected = 0;
        for (int i = 0; i < entries.size(); i++) {
            var tag = entries.getCompound(i);
            var payload = tag.getByteArray("request");
            if (payload.length > MAX_BYTES - bytes) {
                if (strict) throw new IllegalArgumentException("Blueprint joint budget exceeded");
                return new JointPlacement();
            }
            bytes += payload.length;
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
            try {
                if (payload.length == 0
                        || payload.length > MAX_RECORD_BYTES
                        || !tag.hasUUID("id")
                        || !tag.contains("a", Tag.TAG_INT)
                        || !tag.contains("b", Tag.TAG_INT))
                    throw new IllegalArgumentException("Incomplete joint entry");
                var text = new String(payload, StandardCharsets.UTF_8);
                checkDepth(text);
                var snapshot = JSON.fromJson(text, JointSnapshot.class);
                placement.add(
                        level,
                        destination,
                        identities,
                        owner,
                        tag.getUUID("id"),
                        tag.getInt("a"),
                        tag.getInt("b"),
                        snapshot);
            } catch (IOException | RuntimeException invalid) {
                if (strict)
                    throw new IllegalArgumentException("Invalid joint at index " + i, invalid);
                rejected++;
            }
        }
        if (rejected > 0)
            LogUtils.getLogger().warn("Skipped {} invalid Clevis blueprint entries", rejected);
        return placement;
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

    // Limit recursive records before deserialization, including deeply nested rotation bands.
    private static void checkDepth(String text) throws IOException {
        try (var reader = new JsonReader(new StringReader(text))) {
            int depth = 0;
            do {
                switch (reader.peek()) {
                    case BEGIN_ARRAY -> {
                        reader.beginArray();
                        depth++;
                    }
                    case BEGIN_OBJECT -> {
                        reader.beginObject();
                        depth++;
                    }
                    case END_ARRAY -> {
                        reader.endArray();
                        depth--;
                    }
                    case END_OBJECT -> {
                        reader.endObject();
                        depth--;
                    }
                    case NAME -> reader.nextName();
                    default -> reader.skipValue();
                }
                if (depth > 64) throw new IllegalArgumentException("Excessive joint nesting");
            } while (depth > 0);
        }
    }
}
