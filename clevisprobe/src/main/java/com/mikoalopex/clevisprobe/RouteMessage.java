package com.mikoalopex.clevisprobe;

import com.google.gson.Gson;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.RotationLayers;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import org.joml.Vector3d;

import java.nio.charset.StandardCharsets;

/** One draft for geometry, freedoms and angles. Endpoints and joint drives remain authoritative. */
record RouteMessage(long revision, byte[] plan, String angles)
        implements CustomPacketPayload, DraftMessage.Step {
    RouteMessage(long revision, byte[] plan) {
        this(revision, plan, "");
    }

    static final int LIMIT = 30000;
    private static final Gson GSON = new Gson();
    static final Type<RouteMessage> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("sableclevistest", "route"));
    static final StreamCodec<RegistryFriendlyByteBuf, RouteMessage> CODEC =
            StreamCodec.of(
                    (buf, m) -> {
                        buf.writeLong(m.revision);
                        buf.writeByteArray(m.plan);
                        buf.writeUtf(m.angles, LayerMessage.LIMIT);
                    },
                    buf ->
                            new RouteMessage(
                                    buf.readLong(),
                                    buf.readByteArray(LIMIT),
                                    buf.readUtf(LayerMessage.LIMIT)));

    @Override
    public Type<RouteMessage> type() {
        return TYPE;
    }

    record Picked(long revision, double x, double y, double z) implements CustomPacketPayload {
        static final Type<Picked> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("sableclevistest", "picked"));
        static final StreamCodec<RegistryFriendlyByteBuf, Picked> CODEC =
                StreamCodec.of(
                        (buf, p) -> {
                            buf.writeLong(p.revision);
                            buf.writeDouble(p.x);
                            buf.writeDouble(p.y);
                            buf.writeDouble(p.z);
                        },
                        buf ->
                                new Picked(
                                        buf.readLong(),
                                        buf.readDouble(),
                                        buf.readDouble(),
                                        buf.readDouble()));

        @Override
        public Type<Picked> type() {
            return TYPE;
        }
    }

    static void point(ServerPlayer p, long revision, Vector3d v) {
        PacketDistributor.sendToPlayer(p, new Picked(revision, v.x, v.y, v.z));
    }

    static RouteMessage encode(long revision, MotionPlan plan, RotationLayers group) {
        byte[] bytes = GSON.toJson(plan).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > LIMIT)
            throw Text.invalid(
                    "sableclevistest.route_message.exceeds_the_single_edit_packet_capacity");
        return new RouteMessage(revision, bytes, group == null ? "" : LayerMessage.encode(group));
    }

    static void register(PayloadRegistrar r) {
        r.playToServer(
                TYPE,
                CODEC,
                (m, ctx) -> {
                    if (!(ctx.player() instanceof ServerPlayer p) || !ProbeMod.allowed(p)) return;
                    try (var language = Text.forPlayer(p)) {

                        var bench = Bench.get(p.serverLevel());
                        var state = bench.player(p.getUUID());
                        var ref = bench.selected(p.getUUID());
                        var ticket = state.ticket;
                        if (ticket == null
                                || m.revision != ticket.revision()
                                || !ticket.matches(ref)
                                || m.plan.length != 0
                                || ref.temporary()
                                || ref.independentCollision()) {
                            ProbeLink.feedback(
                                    p,
                                    Text.get(
                                            "sableclevistest.route_message.the_track_changed_select_the_constraint"));
                            return;
                        }
                        state.area.stopPicking();
                        state.pick = ticket;
                        ProbeLink.feedback(
                                p,
                                Text.get("sableclevistest.route_message.use_the_wand_to_pick_a"));
                    }
                });
    }

    public Joint apply(Joint current) {
        if (current.path() == null)
            throw Text.invalid("sableclevistest.route_message.convert_the_rail_to_a_path");
        var definition = GSON.fromJson(new String(plan, StandardCharsets.UTF_8), MotionPlan.class);
        var path = definition.compile();
        if (angles.isEmpty()) return current.withLayers(null).reshape(path);
        return current.reshape(path).withLayers(LayerMessage.parse(angles));
    }
}
