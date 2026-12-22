package com.mikoalopex.sableclevislib.api;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mikoalopex.sableclevislib.core.Diagnostic;
import com.mojang.logging.LogUtils;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.ByteArrayTag;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

/** Only immutable requests survive scene teardown. Handles and runtime IDs stay in the service. */
final class JointData extends SavedData {
    // Match the entire immutable tag so other numeric NBT types cannot be coerced.
    private static final IntTag BASELINE = IntTag.valueOf(0);
    private static final Gson JSON = new Gson();
    private final Map<String, Joint> records = new LinkedHashMap<>();
    private final CompoundTag batches = new CompoundTag();
    private final CompoundTag custom = new CompoundTag();
    private final CompoundTag unread = new CompoundTag();
    final String name;
    private final ResourceLocation owner;
    private boolean invalidFile;

    JointData(ResourceLocation owner, String name) {
        this.owner = owner;
        this.name = name;
    }

    static JointData open(ServerLevel level, ResourceLocation owner, String name) {
        if (!name.matches("[a-z0-9_]+"))
            throw Diagnostic.invalid("file_name", "Invalid joint file name");
        var factory =
                new Factory<JointData>(
                        () -> new JointData(owner, name),
                        (tag, lookup) -> new JointData(owner, name).read(tag));
        var storage = level.getDataStorage();
        String id = owner.getNamespace() + "_" + name;
        SavedData cached = storage.get(factory, id);
        if (cached == null) {
            // Minecraft also returns null when the existing file could not be decoded.
            var file = JointStorage.directory(level).resolve(id + ".dat");
            if (!Files.notExists(file, LinkOption.NOFOLLOW_LINKS))
                throw Diagnostic.state(
                        "incompatible_file", "Incompatible joint file for %s", owner);
            var created = new JointData(owner, name);
            storage.set(id, created);
            return created;
        }
        if (!(cached instanceof JointData data)
                || !data.owner.equals(owner)
                || !data.name.equals(name))
            throw Diagnostic.state("file_in_use", "Joint file already in use");
        return data;
    }

    JointData read(CompoundTag tag) {
        // Published unmarked stores share the baseline layout. A malformed marker is not absent.
        if (tag.contains("format") && !BASELINE.equals(tag.get("format"))
                || !owner.toString().equals(tag.getString("owner"))
                || !tag.contains("records", Tag.TAG_COMPOUND)
                || (tag.contains("custom") && !tag.contains("custom", Tag.TAG_COMPOUND))
                || (tag.contains("collisionBatches")
                        && !tag.contains("collisionBatches", Tag.TAG_COMPOUND))) {
            invalidFile = true;
        } else {
            custom.merge(tag.getCompound("custom"));
            batches.merge(tag.getCompound("collisionBatches"));
            unread.merge(tag.getCompound("records"));
        }
        return this;
    }

    private static String encode(Joint joint) {
        JsonObject json = JSON.toJsonTree(joint).getAsJsonObject();
        json.getAsJsonObject("a").addProperty("space", joint.a().isGround() ? "world" : "plot");
        json.getAsJsonObject("b").addProperty("space", joint.b().isGround() ? "world" : "plot");
        return JSON.toJson(json);
    }

    private static Joint decode(String text) {
        var json = JsonParser.parseString(text).getAsJsonObject();
        for (String end : new String[] {"a", "b"}) {
            var anchor = json.getAsJsonObject(end);
            String space = anchor.get("space").getAsString();
            boolean body = anchor.has("body") && !anchor.get("body").isJsonNull();
            if (!(body ? "plot" : "world").equals(space))
                throw Diagnostic.invalid(
                        "body_identity", "Missing or conflicting body identity at %s", end);
        }
        return Objects.requireNonNull(JSON.fromJson(json, Joint.class));
    }

    void restore(String dimension, BiConsumer<String, Joint> declare) {
        if (invalidFile)
            throw Diagnostic.state("incompatible_file", "Incompatible joint file for %s", owner);
        records.forEach(declare);
        for (String slot : List.copyOf(unread.getAllKeys())) {
            try {
                String text =
                        unread.contains(slot, Tag.TAG_BYTE_ARRAY)
                                ? new String(unread.getByteArray(slot), StandardCharsets.UTF_8)
                                : unread.getString(slot);
                Joint joint = decode(text);
                if (!dimension.equals(joint.a().dimension()))
                    throw Diagnostic.invalid("wrong_dimension", "Wrong dimension");
                declare.accept(slot, joint);
                records.put(slot, joint);
                unread.remove(slot);
            } catch (RuntimeException e) {
                LogUtils.getLogger()
                        .warn("Retaining unread joint {} / {} in {}", owner, slot, dimension, e);
            }
        }
        if (!records.isEmpty())
            LogUtils.getLogger()
                    .info(
                            "Clevis restored {} requests for {} in {}",
                            records.size(),
                            owner,
                            dimension);
    }

    Set<String> unreadSlots() {
        return Set.copyOf(unread.getAllKeys());
    }

    void discardUnread(Set<String> slots) {
        for (var slot : slots) {
            unread.remove(slot);
            custom.remove(slot);
            batches.remove(slot);
        }
        setDirty();
    }

    void checkSlot(String slot) {
        if (unread.contains(slot))
            throw Diagnostic.state("unread_slot", "Unread joint occupies slot %s", slot);
    }

    void put(String slot, Joint joint) {
        if (!joint.equals(records.put(slot, joint))) {
            setDirty();
        }
    }

    Set<UUID> sources(String slot) {
        if (!batches.contains(slot)) return Set.of();
        if (!(batches.get(slot) instanceof ListTag list) || list.isEmpty())
            throw new IllegalArgumentException("Invalid collision batch");
        var ids = new HashSet<UUID>();
        for (var tag : list) ids.add(NbtUtils.loadUUID(tag));
        return Set.copyOf(ids);
    }

    void sources(String slot, Set<UUID> ids) {
        var list = new ListTag();
        for (var id : ids) list.add(NbtUtils.createUUID(id));
        batches.put(slot, list);
        setDirty();
    }

    CompoundTag custom(String slot) {
        if (!custom.contains(slot)) return null;
        if (!(custom.get(slot) instanceof CompoundTag data))
            throw new IllegalArgumentException("Invalid joint metadata");
        customSize(data);
        return data;
    }

    // Only detached, immutable-by-convention tags may be shared with the live reference.
    void custom(String slot, CompoundTag data) {
        if (data == null) custom.remove(slot);
        else custom.put(slot, data);
        setDirty();
    }

    static int customSize(CompoundTag data) {
        if (data.isEmpty()) return 0;
        checkTree(data, 0, 65536);
        try (var output = new DataOutputStream(OutputStream.nullOutputStream())) {
            data.write(output);
            if (output.size() > 65536)
                throw new IllegalArgumentException("Joint metadata exceeds 64 KiB");
            return output.size();
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid joint metadata", e);
        }
    }

    // Bound recursive input before calling vanilla write/copy, even for cyclic caller-built tags.
    private static int checkTree(Tag tag, int depth, int budget) {
        if (tag == null || tag.getId() == Tag.TAG_END)
            throw new IllegalArgumentException("Invalid joint metadata");
        if (depth > 32 || --budget < 0)
            throw new IllegalArgumentException("Excessive joint metadata");
        if (tag instanceof CompoundTag compound) {
            for (var key : compound.getAllKeys())
                budget = checkTree(compound.get(key), depth + 1, budget - key.length());
        } else if (tag instanceof ListTag list) {
            for (var element : list) budget = checkTree(element, depth + 1, budget);
        } else if (tag instanceof ByteArrayTag bytes) budget -= bytes.size();
        else if (tag instanceof IntArrayTag ints) budget -= 4 * ints.size();
        else if (tag instanceof LongArrayTag longs) budget -= 8 * longs.size();
        else if (tag instanceof StringTag text) budget -= text.getAsString().length();
        if (budget < 0) throw new IllegalArgumentException("Joint metadata exceeds 64 KiB");
        return budget;
    }

    void remove(String slot) {
        custom.remove(slot);
        batches.remove(slot);
        if (records.remove(slot) != null) setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        if (invalidFile)
            throw Diagnostic.state("incompatible_file", "Incompatible joint file for %s", owner);
        var data = unread.copy();
        records.forEach(
                (slot, joint) -> {
                    String json = encode(joint);
                    if (json.length() > 20000)
                        data.putByteArray(slot, json.getBytes(StandardCharsets.UTF_8));
                    else data.putString(slot, json);
                });
        tag.put("format", BASELINE);
        tag.putString("owner", owner.toString());
        tag.put("records", data);
        if (!custom.isEmpty()) tag.put("custom", custom.copy());
        if (!batches.isEmpty()) tag.put("collisionBatches", batches.copy());
        return tag;
    }
}
