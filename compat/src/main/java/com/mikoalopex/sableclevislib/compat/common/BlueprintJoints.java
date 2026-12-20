package com.mikoalopex.sableclevislib.compat.common;

import com.google.gson.Gson;
import com.google.gson.stream.JsonReader;
import com.mikoalopex.sableclevislib.api.Clevis;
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
import java.util.UUID;
import java.util.function.UnaryOperator;

/** Filters and restores persistent body pairs independently of the schematic provider. */
public final class BlueprintJoints {
    @FunctionalInterface
    public interface Destination {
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

    public static void save(
            ServerLevel level, Collection<BlueprintFrames> selection, CompoundTag data) {
        data.remove("entries");
        if (selection.size() < 2) return;
        var service = Clevis.in(level);
        var frames = new HashMap<UUID, BlueprintFrames>();
        for (var frame : selection) frames.put(frame.body(), frame);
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
                    return;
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
    }

    public static void place(
            ServerLevel level,
            CompoundTag data,
            Destination destination,
            UnaryOperator<UUID> allocate) {
        var entries = data.getList("entries", Tag.TAG_COMPOUND);
        if (entries.isEmpty() || entries.size() > MAX_RECORDS) return;
        var service = Clevis.in(level);
        var placement = new JointPlacement();
        int bytes = 0;
        int rejected = 0;
        for (int i = 0; i < entries.size(); i++) {
            var tag = entries.getCompound(i);
            var owner = ResourceLocation.tryParse(tag.getString("owner"));
            if (owner == null || !enabled(service, owner)) continue;
            var payload = tag.getByteArray("request");
            bytes += payload.length;
            if (bytes > MAX_BYTES) return;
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
                        allocate,
                        owner,
                        tag.getUUID("id"),
                        tag.getInt("a"),
                        tag.getInt("b"),
                        snapshot);
            } catch (IOException | RuntimeException invalid) {
                rejected++;
            }
        }
        if (rejected > 0)
            LogUtils.getLogger().warn("Skipped {} invalid Clevis blueprint entries", rejected);
        // The host can still discard empty plots or roll back the placement after this callback.
        var server = level.getServer();
        if (!placement.isEmpty())
            server.tell(new TickTask(server.getTickCount(), () -> placement.restore(level)));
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
