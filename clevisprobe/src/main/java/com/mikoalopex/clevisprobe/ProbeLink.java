package com.mikoalopex.clevisprobe;

import com.google.gson.Gson;
import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.FacePick;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.JointRef;
import com.mikoalopex.sableclevislib.api.Weld;
import com.mikoalopex.sableclevislib.api.motion.AxisFrame;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import org.joml.Vector3d;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** Only local anchor definitions cross the network. The client samples interpolated body poses. */
final class ProbeLink {
    private static final Gson JSON = new Gson();
    private static final int LIMIT = 512 * 1024;
    static final int PAGE_INTERVAL = 3;
    private static long nextRevision;

    record Ticket(long revision, JointRef ref, Joint request) {
        boolean matches(JointRef current) {
            return ref == current && request == current.request();
        }
    }

    record Entry(
            int slot,
            Phase state,
            Joint joint,
            boolean managed,
            boolean temporary,
            String exclusions) {
        Entry(int slot, JointRef ref) {
            this(slot, ref.phase(), ref.request(), ref.independentCollision(), ref.temporary(), "");
        }
    }

    record Row(int number, String kind, Phase state) {}

    record View(
            String dimension,
            int slot,
            Bench.Mode mode,
            Anchor first,
            Anchor middle,
            boolean sharing,
            List<Entry> entries,
            List<Row> rows,
            int page,
            int total,
            String scope,
            AreaSession.View area,
            long revision,
            FacePick snap,
            Set<Joint.Axis> axes,
            AxisFrame movement,
            AxisFrame rotation,
            Double faceTwist) {
        Entry current() {
            return !entries.isEmpty() && entries.getFirst().slot == slot
                    ? entries.getFirst()
                    : null;
        }
    }

    record Watch(int flags) implements CustomPacketPayload {
        static final Type<Watch> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("sableclevistest", "watch"));
        static final StreamCodec<RegistryFriendlyByteBuf, Watch> CODEC =
                StreamCodec.of(
                        (buf, p) -> buf.writeByte(p.flags),
                        buf -> new Watch(buf.readUnsignedByte()));

        @Override
        public Type<Watch> type() {
            return TYPE;
        }
    }

    enum Notice {
        NORMAL,
        CANCEL_PICK,
        ERROR
    }

    record Snapshot(int page, Notice notice, String message, byte[] bytes)
            implements CustomPacketPayload {
        static final Type<Snapshot> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("sableclevistest", "view"));
        static final StreamCodec<RegistryFriendlyByteBuf, Snapshot> CODEC =
                StreamCodec.of(
                        (buf, p) -> {
                            buf.writeByte(p.page);
                            buf.writeEnum(p.notice);
                            buf.writeUtf(p.message, 1024);
                            buf.writeByteArray(p.bytes);
                        },
                        buf ->
                                new Snapshot(
                                        buf.readUnsignedByte(),
                                        buf.readEnum(Notice.class),
                                        buf.readUtf(1024),
                                        buf.readByteArray(LIMIT)));

        View decode() {
            return JSON.fromJson(new String(bytes, StandardCharsets.UTF_8), View.class);
        }

        @Override
        public Type<Snapshot> type() {
            return TYPE;
        }
    }

    record LoadView(long revision, double mass) implements CustomPacketPayload {
        static final Type<LoadView> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("sableclevistest", "load"));
        static final StreamCodec<RegistryFriendlyByteBuf, LoadView> CODEC =
                StreamCodec.of(
                        (buf, p) -> {
                            buf.writeLong(p.revision);
                            buf.writeDouble(p.mass);
                        },
                        buf -> new LoadView(buf.readLong(), buf.readDouble()));

        @Override
        public Type<LoadView> type() {
            return TYPE;
        }
    }

    record RopeView(long revision, double length, List<Vector3d> points)
            implements CustomPacketPayload {
        static final Type<RopeView> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath("sableclevistest", "rope"));
        static final StreamCodec<RegistryFriendlyByteBuf, RopeView> CODEC =
                StreamCodec.of(
                        (buf, p) -> {
                            buf.writeLong(p.revision);
                            buf.writeDouble(p.length);
                            buf.writeByte(p.points.size());
                            for (var v : p.points) {
                                buf.writeDouble(v.x);
                                buf.writeDouble(v.y);
                                buf.writeDouble(v.z);
                            }
                        },
                        buf -> {
                            long revision = buf.readLong();
                            double length = buf.readDouble();
                            int count = buf.readUnsignedByte();
                            var points = new ArrayList<Vector3d>(count);
                            for (int i = 0; i < count; i++)
                                points.add(
                                        new Vector3d(
                                                buf.readDouble(),
                                                buf.readDouble(),
                                                buf.readDouble()));
                            return new RopeView(revision, length, points);
                        });

        boolean changedSince(RopeView sent) {
            if (sent == null
                    || revision != sent.revision
                    || length != sent.length
                    || points.size() != sent.points.size()) return true;
            // Compare against the last transmitted sample so slow movement accumulates.
            for (int i = 0; i < points.size(); i++)
                if (points.get(i).distanceSquared(sent.points.get(i)) > 1e-8) return true;
            return false;
        }

        @Override
        public Type<RopeView> type() {
            return TYPE;
        }
    }

    static void registerDedicated(RegisterPayloadHandlersEvent event) {
        register(
                event,
                packet -> {
                    throw new IllegalStateException(
                            "Unexpected clientbound packet on dedicated server");
                });
    }

    // Both physical sides register identical wire formats. Only the client loads the GUI handlers.
    static void register(
            RegisterPayloadHandlersEvent event, Consumer<CustomPacketPayload> receive) {
        var registrar = event.registrar(ProbeMod.version("sableclevislib"));
        registrar.playToServer(
                LayerMessage.TYPE,
                LayerMessage.CODEC,
                (packet, ctx) -> {
                    if (ctx.player() instanceof ServerPlayer player)
                        try (var language = Text.forPlayer(player)) {
                            packet.receive(player);
                        }
                });
        registrar.playToClient(
                LoadView.TYPE, LoadView.CODEC, (packet, ctx) -> receive.accept(packet));
        registrar.playToClient(
                RopeView.TYPE, RopeView.CODEC, (packet, ctx) -> receive.accept(packet));
        registrar.playToClient(
                RouteMessage.Picked.TYPE,
                RouteMessage.Picked.CODEC,
                (packet, ctx) -> receive.accept(packet));
        RouteMessage.register(registrar);
        registrar.playToServer(
                DraftMessage.TYPE,
                DraftMessage.CODEC,
                (packet, ctx) -> {
                    if (ctx.player() instanceof ServerPlayer player)
                        try (var language = Text.forPlayer(player)) {
                            packet.receive(player);
                        }
                });
        registrar.playToServer(
                Watch.TYPE,
                Watch.CODEC,
                (packet, ctx) -> {
                    if (ctx.player() instanceof ServerPlayer p && ProbeMod.allowed(p)) {
                        var s = Bench.get(p.serverLevel()).player(p.getUUID());
                        int watch = Math.clamp(packet.flags() & 3, 0, 2);
                        boolean lines = (packet.flags() & 4) != 0,
                                info = (packet.flags() & 8) != 0,
                                load = (packet.flags() & 16) != 0;
                        if (watch != s.watch || lines != s.ropeLines) {
                            s.lastSent = null;
                            s.pageCables.clear();
                        }
                        if (watch == 0
                                || s.watch == 0
                                || lines != s.ropeLines
                                || !lines && info != s.ropeInfo) s.lastRope = null;
                        if (load != s.loadInfo || watch == 0) s.lastLoad = null;
                        s.watch = watch;
                        s.ropeLines = lines;
                        s.ropeInfo = info;
                        s.loadInfo = load;
                        s.collisionInfo = (packet.flags() & 32) != 0;
                    }
                });
        registrar.playToClient(
                Snapshot.TYPE, Snapshot.CODEC, (packet, ctx) -> receive.accept(packet));
    }

    static void open(ServerPlayer p, int page) {
        Bench.get(p.serverLevel()).player(p.getUUID()).pick = null;
        send(p, page, Notice.NORMAL, "");
    }

    static void feedback(ServerPlayer p, String text) {
        send(p, 0, Notice.NORMAL, text);
    }

    static void notice(ServerPlayer player, Notice notice, String message) {
        send(player, 0, notice, message);
    }

    static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) Bench.forget(p.getUUID());
    }

    static void dimensionChanged(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) Bench.forget(p.getUUID());
    }

    static void tick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer p)) return;
        var bench = Bench.get(p.serverLevel());
        var state = bench.watching(p.getUUID());
        if (state == null) return;
        if (!ProbeMod.allowed(p)) {
            Bench.forget(p.getUUID());
            return;
        }
        if (state.bodyPreview != null
                && (!p.hasPermissions(2) || p.serverLevel().getGameTime() > state.bodyExpires))
            state.bodyPreview = null;
        state.area.tick(p);
        if (state.watch == 0) return;
        boolean refresh = p.tickCount % PAGE_INTERVAL == 0;
        if (refresh) {
            send(p, 0, Notice.NORMAL, "");
            syncPageRopes(p, bench, state);
        }
        var ticket = state.ticket;
        if (!refresh
                && (!state.ropeLines
                        || ticket == null
                        || ticket.request().rope() == null
                        || !ticket.matches(bench.selected(p.getUUID())))) return;
        if (state.loadInfo
                && ticket != null
                && ticket.ref().phase() == Phase.ACTIVE
                && (state.lastLoad == null
                        || state.lastLoad.revision() != ticket.revision()
                        || p.tickCount % 12 == 0)) {
            var j = ticket.request();
            var body = j.b().isGround() ? j.a() : j.b();
            var container = SubLevelContainer.getContainer(p.serverLevel());
            if (container != null
                    && container.getSubLevel(body.body()) instanceof ServerSubLevel sub) {
                var data = sub.getMassTracker();
                if (data != null
                        && !data.isInvalid()
                        && data.getMass() > 0
                        && Double.isFinite(data.getMass())) {
                    var load = new LoadView(ticket.revision(), data.getMass());
                    if (!load.equals(state.lastLoad)) PacketDistributor.sendToPlayer(p, load);
                    state.lastLoad = load;
                }
            }
        }
        if ((state.ropeLines || state.ropeInfo)
                && ticket != null
                && ticket.request().rope() != null
                && ticket.ref().phase() == Phase.ACTIVE) {
            var frame =
                    new RopeView(
                            ticket.revision(),
                            ticket.ref().ropeLength(),
                            state.ropeLines ? ticket.ref().ropePoints(64) : List.of());
            if (frame.changedSince(state.lastRope)) {
                PacketDistributor.sendToPlayer(p, frame);
                state.lastRope = frame;
            }
        } else state.lastRope = null;
    }

    // Unselected page samples use the negative session number. A selected ticket is always
    // positive.
    private static void syncPageRopes(ServerPlayer player, Bench bench, Bench.Selection state) {
        var view = state.lastSent;
        if (view == null || !state.ropeLines) return;
        state.pageCables
                .keySet()
                .removeIf(
                        n ->
                                view.entries().stream()
                                        .noneMatch(
                                                e ->
                                                        e.slot() == n
                                                                && n != view.slot()
                                                                && e.state() == Phase.ACTIVE
                                                                && e.joint().rope() != null));
        for (var entry : view.entries()) {
            int n = entry.slot();
            if (n <= 0
                    || n == view.slot()
                    || entry.state() != Phase.ACTIVE
                    || entry.joint().rope() == null) continue;
            var ref = bench.directory.require(n);
            var frame = new RopeView(-n, ref.ropeLength(), ref.ropePoints(64));
            if (frame.changedSince(state.pageCables.get(n))) {
                PacketDistributor.sendToPlayer(player, frame);
                state.pageCables.put(n, frame);
            }
        }
    }

    private static View capture(
            Bench bench, ServerPlayer player, Bench.Selection s, String dimension) {
        var id = player.getUUID();
        var entries = new ArrayList<Entry>();
        var visible = bench.directory.visible(s);
        var ref = bench.selected(id);
        if (ref == null) s.ticket = null;
        else if (s.ticket == null || !s.ticket.matches(ref))
            s.ticket = new Ticket(++nextRevision, ref, ref.request());
        if (ref != null) {
            if (s.collisionInfo && !ref.temporary() && ref.request().rope() == null)
                entries.add(
                        new Entry(
                                s.slot,
                                ref.phase(),
                                ref.request(),
                                ref.independentCollision(),
                                false,
                                BenchReport.collisionLabel(bench.collisionStatus(ref))));
            else entries.add(new Entry(s.slot, ref));
        }
        if (s.shared != null && s.shared.phase() != Phase.REMOVED)
            entries.add(new Entry(-1, s.shared));
        boolean nearby =
                ref == null
                        && s.ropeLines
                        && s.watch == 1
                        && s.filter == null
                        && s.results == null
                        && s.page == 0;
        if (nearby)
            for (int n : bench.directory.nearbyRopes(player, s)) {
                var cable = bench.directory.get(n);
                if (cable != null
                        && cable.request().rope() != null
                        && cable.phase() == Phase.ACTIVE) entries.add(new Entry(n, cable));
            }
        var rows = new ArrayList<Row>();
        for (int n : bench.directory.page(s)) {
            var other = bench.directory.require(n);
            String tag =
                    !other.independentCollision()
                                    && !other.temporary()
                                    && other.request().rope() == null
                                    && !other.request().contacts()
                            ? Text.get(
                                    "sableclevistest.probe_link.collision_disabled_with_constraint")
                            : "";
            rows.add(new Row(n, BenchReport.kind(other) + tag, other.phase()));
            if ((s.watch == 2
                            || (!nearby
                                    && ref == null
                                    && s.ropeLines
                                    && other.request().rope() != null))
                    && other != ref
                    && other != s.shared) entries.add(new Entry(n, other));
        }
        return new View(
                dimension,
                s.slot,
                s.mode,
                s.first,
                s.middle,
                s.shared != null,
                entries,
                rows,
                s.page,
                visible.size(),
                s.results != null
                        ? Text.get("sableclevistest.bench.filtered_results")
                        : s.filter != null
                                ? Text.get("sableclevistest.bench.selected_body")
                                : Text.get("sableclevistest.constraint_list.this_dimension"),
                s.area.view(),
                s.ticket == null ? 0 : s.ticket.revision(),
                s.effectiveSnap(),
                s.mode.custom() ? s.options.axes() : Set.of(),
                s.mode.custom()
                                && s.slot == 0
                                && !s.options.actions().movementFrame().equals(AxisFrame.ANCHOR)
                        ? s.options.actions().movementFrame()
                        : null,
                s.mode.custom()
                                && s.slot == 0
                                && !s.options.actions().rotationFrame().equals(AxisFrame.AUTO)
                        ? s.options.actions().rotationFrame()
                        : null,
                s.mode.welding()
                                && s.slot == 0
                                && s.first != null
                                && !s.options.axes().isEmpty()
                                && s.options.weld().orientation() == Weld.Orientation.MATCH_FACES
                        ? s.options.weld().twistRadians()
                        : null);
    }

    private static void send(ServerPlayer p, int page, Notice notice, String message) {
        try (var language = Text.forPlayer(p)) {

            var bench = Bench.get(p.serverLevel());
            var s = bench.player(p.getUUID());
            var view = capture(bench, p, s, p.serverLevel().dimension().location().toString());
            if (view.current() == null || view.current().state() != Phase.ACTIVE) s.lastRope = null;
            if (page == 0 && message.isEmpty() && view.equals(s.lastSent)) return;
            byte[] data = JSON.toJson(view).getBytes(StandardCharsets.UTF_8);
            if (data.length > LIMIT) {
                var primary =
                        new View(
                                view.dimension,
                                view.slot,
                                view.mode,
                                view.first,
                                view.middle,
                                view.sharing,
                                view.entries.subList(0, 1),
                                view.rows,
                                view.page,
                                view.total,
                                view.scope,
                                view.area,
                                view.revision,
                                view.snap,
                                view.axes,
                                view.movement,
                                view.rotation,
                                view.faceTwist);
                data = JSON.toJson(primary).getBytes(StandardCharsets.UTF_8);
                if (data.length > LIMIT) return;
                if (message.isEmpty())
                    message =
                            Text.get("sableclevistest.probe_link.track_data_is_large_showing_only");
            }
            PacketDistributor.sendToPlayer(p, new Snapshot(page, notice, message, data));
            s.lastSent = view;
        }
    }
}
