package com.mikoalopex.sableclevislib.api;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mikoalopex.sableclevislib.core.Diagnostic;
import com.mojang.logging.LogUtils;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.nio.charset.StandardCharsets;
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
    private static final Gson JSON = new Gson();
    private final Map<String, Joint> records = new LinkedHashMap<>();
    private final CompoundTag batches = new CompoundTag();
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
        var data =
                level.getDataStorage().computeIfAbsent(factory, owner.getNamespace() + "_" + name);
        if (!data.owner.equals(owner) || !data.name.equals(name))
            throw Diagnostic.state("file_in_use", "Joint file already in use");
        return data;
    }

    JointData read(CompoundTag tag) {
        if (!owner.toString().equals(tag.getString("owner"))
                || !tag.contains("records", Tag.TAG_COMPOUND)
                || (tag.contains("collisionBatches")
                        && !tag.contains("collisionBatches", Tag.TAG_COMPOUND))) {
            invalidFile = true;
        } else {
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
        var ids = new HashSet<UUID>();
        for (var tag : batches.getList(slot, Tag.TAG_INT_ARRAY)) {
            try {
                ids.add(NbtUtils.loadUUID(tag));
            } catch (IllegalArgumentException e) {
                LogUtils.getLogger().warn("Invalid collision batch for {}", slot);
            }
        }
        return Set.copyOf(ids);
    }

    void sources(String slot, Set<UUID> ids) {
        var list = new ListTag();
        for (var id : ids) list.add(NbtUtils.createUUID(id));
        batches.put(slot, list);
        setDirty();
    }

    void remove(String slot) {
        batches.remove(slot);
        if (records.remove(slot) != null) setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        var data = unread.copy();
        records.forEach(
                (slot, joint) -> {
                    String json = encode(joint);
                    if (json.length() > 20000)
                        data.putByteArray(slot, json.getBytes(StandardCharsets.UTF_8));
                    else data.putString(slot, json);
                });
        tag.putString("owner", owner.toString());
        tag.put("records", data);
        if (!batches.isEmpty()) tag.put("collisionBatches", batches.copy());
        return tag;
    }
}
