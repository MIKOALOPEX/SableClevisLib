package com.mikoalopex.sableclevislib.compat.common;

import com.google.gson.Gson;
import com.google.gson.stream.JsonReader;
import com.mikoalopex.sableclevislib.api.JointRef;
import com.mikoalopex.sableclevislib.api.JointSnapshot;

import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.BitSet;

/** Encodes joint snapshots and validates the shared NBT section before any host callback. */
final class BlueprintCodec {
    private static final Gson JSON = new Gson();
    // Match the entire immutable tag so other numeric NBT types cannot be coerced.
    private static final IntTag BASELINE = IntTag.valueOf(0);
    static final int MAX_RECORDS = 1024;
    static final int MAX_BYTES = 4 * 1024 * 1024;
    static final int MAX_RECORD_BYTES = 1024 * 1024;

    private BlueprintCodec() {}

    /** A validated section keeps the two original lists in place until remapping is complete. */
    record Input(ListTag entries, ListTag notices, BitSet invalidMetadata) {
        int size() {
            return entries.size() + notices.size();
        }

        boolean notice(int index) {
            return index >= entries.size();
        }

        CompoundTag row(int index) {
            return notice(index)
                    ? notices.getCompound(index - entries.size())
                    : entries.getCompound(index);
        }

        CompoundTag metadata(int index, CompoundTag row) {
            if (invalidMetadata.get(index))
                throw new IllegalArgumentException("Invalid owner metadata");
            return row.get("custom") instanceof CompoundTag custom
                    ? custom.copy()
                    : new CompoundTag();
        }
    }

    static void write(CompoundTag data, ListTag entries, ListTag notices) {
        if (entries.isEmpty() && notices.isEmpty()) return;
        data.put("format", BASELINE);
        if (!entries.isEmpty()) data.put("entries", entries);
        if (!notices.isEmpty()) data.put("skipped", notices);
    }

    static Input inspect(CompoundTag data, boolean strict) {
        if (data.contains("format") && !BASELINE.equals(data.get("format")))
            throw new IllegalArgumentException("Unsupported blueprint format");
        var entries = data.getList("entries", Tag.TAG_COMPOUND);
        var notices = data.getList("skipped", Tag.TAG_COMPOUND);
        long total = (long) entries.size() + notices.size();
        if (total > MAX_RECORDS)
            throw new IllegalArgumentException(
                    total + " records exceed the limit of " + MAX_RECORDS);
        if (total == 0
                || data.contains("entries") && entries.isEmpty()
                || data.contains("skipped") && notices.isEmpty())
            throw new IllegalArgumentException("Invalid blueprint joint list");

        // Validate the entire envelope before parsing requests or invoking host code.
        var input = new Input(entries, notices, new BitSet());
        long bytes = 0;
        for (int i = 0; i < input.size(); i++) {
            var tag = input.row(i);
            if (tag.get("request") instanceof ByteArrayTag payload) bytes += payload.size();
            if (!tag.contains("custom")) continue;
            try {
                if (!tag.contains("custom", Tag.TAG_COMPOUND))
                    throw new IllegalArgumentException("Invalid owner metadata");
                bytes += JointRef.customDataSize(tag.getCompound("custom"));
            } catch (IllegalArgumentException invalid) {
                if (strict)
                    throw new IllegalArgumentException("Invalid metadata at index " + i, invalid);
                input.invalidMetadata.set(i);
            }
        }
        if (bytes > MAX_BYTES)
            throw new IllegalArgumentException(bytes + " bytes exceed the limit of " + MAX_BYTES);
        return input;
    }

    static byte[] encode(JointSnapshot snapshot) {
        return JSON.toJson(snapshot).getBytes(StandardCharsets.UTF_8);
    }

    static JointSnapshot decode(CompoundTag tag) throws IOException {
        var payload = tag.getByteArray("request");
        if (payload.length == 0
                || payload.length > MAX_RECORD_BYTES
                || !tag.contains("b", Tag.TAG_INT))
            throw new IllegalArgumentException("Incomplete joint request");
        var text = new String(payload, StandardCharsets.UTF_8);
        checkDepth(text);
        return JSON.fromJson(text, JointSnapshot.class);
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
