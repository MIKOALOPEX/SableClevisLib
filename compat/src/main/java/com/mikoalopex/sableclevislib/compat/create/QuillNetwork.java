package com.mikoalopex.sableclevislib.compat.create;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.schematics.SchematicAndQuillItem;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/** A single bounded snapshot per quill export. No tracking subscription or per-tick traffic. */
public final class QuillNetwork {
    private static final int PART = 256 * 1024, MAX = 5 * 1024 * 1024;
    private static final Map<ServerPlayer, Integer> LAST = new WeakHashMap<>();
    private static final ThreadLocal<CompoundTag> CURRENT = new ThreadLocal<>();

    private QuillNetwork() {}

    static CompoundTag current() {
        return CURRENT.get();
    }

    public record Request(UUID token, List<UUID> ids) implements CustomPacketPayload {
        public static final Type<Request> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("sableclevislib", "quill"));
        static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC =
                StreamCodec.of(
                        (buf, value) -> {
                            buf.writeUUID(value.token);
                            buf.writeCollection(value.ids, (out, id) -> out.writeUUID(id));
                        },
                        buf -> {
                            UUID id = buf.readUUID();
                            int size = buf.readVarInt();
                            if (size < 0 || size > CreateJoints.MAX_BODIES)
                                throw new IllegalArgumentException("Invalid schematic selection");
                            var ids = new java.util.ArrayList<UUID>(size);
                            for (int i = 0; i < size; i++) ids.add(buf.readUUID());
                            return new Request(id, ids);
                        });

        public Type<Request> type() {
            return TYPE;
        }
    }

    private record Part(UUID token, int offset, boolean last, byte[] bytes)
            implements CustomPacketPayload {
        static final Type<Part> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("sableclevislib", "quill_data"));
        static final StreamCodec<RegistryFriendlyByteBuf, Part> CODEC =
                StreamCodec.of(
                        (buf, value) -> {
                            buf.writeUUID(value.token);
                            buf.writeVarInt(value.offset);
                            buf.writeBoolean(value.last);
                            buf.writeByteArray(value.bytes);
                        },
                        buf ->
                                new Part(
                                        buf.readUUID(),
                                        buf.readVarInt(),
                                        buf.readBoolean(),
                                        buf.readByteArray(PART)));

        public Type<Part> type() {
            return TYPE;
        }
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var channel = event.registrar("sableclevislib").optional();
        channel.playToServer(
                Request.TYPE,
                Request.CODEC,
                (request, ctx) -> {
                    if (ctx.player() instanceof ServerPlayer player) reply(player, request);
                });
        channel.playToClient(Part.TYPE, Part.CODEC, (part, ctx) -> receive(part));
    }

    private static void reply(ServerPlayer player, Request request) {
        byte[] bytes = null;
        int tick = player.tickCount;
        if (tick - LAST.getOrDefault(player, -10) >= 4
                && player.getMainHandItem().getItem() instanceof SchematicAndQuillItem) {
            LAST.put(player, tick);
            var level = player.serverLevel();
            var container = SubLevelContainer.getContainer(level);
            var near = new LinkedHashSet<UUID>();
            if (container != null)
                for (var id : request.ids()) {
                    var sub = container.getSubLevel(id);
                    if (sub == null || sub.isRemoved()) continue;
                    var b = sub.boundingBox();
                    if (!(b.minX() <= b.maxX() && b.minY() <= b.maxY() && b.minZ() <= b.maxZ()))
                        continue;
                    double dx = Math.clamp(player.getX(), b.minX(), b.maxX()) - player.getX();
                    double dy = Math.clamp(player.getY(), b.minY(), b.maxY()) - player.getY();
                    double dz = Math.clamp(player.getZ(), b.minZ(), b.maxZ()) - player.getZ();
                    if (dx * dx + dy * dy + dz * dz <= 256 * 256) near.add(id);
                }
            try {
                var data = CreateJoints.capture(level, near);
                if (data.isEmpty()) bytes = new byte[0];
                else {
                    var out = new ByteArrayOutputStream();
                    NbtIo.writeCompressed(data, out);
                    if (out.size() <= MAX) bytes = out.toByteArray();
                }
            } catch (IOException | RuntimeException ex) {
                LogUtils.getLogger().warn("Could not capture schematic joints", ex);
            }
        }
        if (bytes == null) {
            PacketDistributor.sendToPlayer(player, new Part(request.token, -1, true, new byte[0]));
            return;
        }
        for (int i = 0; i < bytes.length || i == 0; i += PART) {
            int end = Math.min(i + PART, bytes.length);
            PacketDistributor.sendToPlayer(
                    player,
                    new Part(
                            request.token,
                            i,
                            end == bytes.length,
                            Arrays.copyOfRange(bytes, i, end)));
        }
    }

    private record Pending(UUID token, ByteArrayOutputStream bytes, Consumer<Boolean> resume) {}

    private static Pending pending;

    public static void request(Request request, Consumer<Boolean> resume) {
        pending = new Pending(request.token, new ByteArrayOutputStream(), resume);
        PacketDistributor.sendToServer(request);
    }

    public static void expire(UUID token) {
        if (pending != null && pending.token.equals(token)) finish(null);
    }

    private static void receive(Part part) {
        var active = pending;
        if (active == null || !active.token.equals(part.token)) return;
        if (part.offset != active.bytes.size() || part.offset + part.bytes.length > MAX) {
            finish(null);
            return;
        }
        active.bytes.writeBytes(part.bytes);
        if (!part.last) return;
        CompoundTag tag = active.bytes.size() == 0 ? new CompoundTag() : null;
        if (active.bytes.size() > 0)
            try {
                tag =
                        NbtIo.readCompressed(
                                new ByteArrayInputStream(active.bytes.toByteArray()),
                                NbtAccounter.create(8 * 1024 * 1024));
            } catch (IOException | RuntimeException ex) {
                LogUtils.getLogger().warn("Invalid schematic joint reply", ex);
            }
        finish(tag);
    }

    private static void finish(CompoundTag data) {
        var resume = pending.resume;
        pending = null;
        CURRENT.set(data == null ? new CompoundTag() : data);
        try {
            resume.accept(data != null);
        } finally {
            CURRENT.remove();
        }
    }

    public static boolean resuming() {
        return CURRENT.get() != null;
    }
}
