package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joints;
import com.mikoalopex.sableclevislib.api.RopeSpec;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;

/**
 * Replay bounded edits on the server's own request. No anchors or complete joints from the client.
 */
record DraftMessage(long revision, List<Step> steps, Capture capture)
        implements CustomPacketPayload {
    sealed interface Step permits ParameterEdit, AngleChange, RouteMessage, FrameChange, Switch {
        Joint apply(Joint current);
    }

    enum Capture {
        NONE,
        HOLD,
        STOP
    }

    enum Switch implements Step {
        CONTACTS,
        AUTO_LOCK,
        RESUME,
        WINCH,
        CONVERT;

        public Joint apply(Joint j) {
            return switch (this) {
                case CONTACTS -> {
                    if (j.rope() != null)
                        throw Text.invalid(
                                "sableclevistest.draft_message.rope_collision_is_handled_by_sable");
                    yield j.contacts(!j.contacts());
                }
                case WINCH -> {
                    if (j.rope() == null)
                        throw Text.invalid("sableclevistest.draft_message.select_a_rope");
                    yield j.rope(
                            j.rope()
                                    .winch(
                                            j.rope().winch() == RopeSpec.End.A
                                                    ? RopeSpec.End.B
                                                    : RopeSpec.End.A));
                }
                case AUTO_LOCK, RESUME -> {
                    if (!ParameterEdit.canTravel(j))
                        throw Text.invalid(
                                "sableclevistest.draft_message.requires_a_track_or_path");
                    yield this == RESUME
                            ? j.resume()
                            : j.autoLock(j.guide() == null || !j.guide().autoLock());
                }
                case CONVERT -> Joints.asTrack(j);
            };
        }
    }

    private static final int MAX = 64;

    DraftMessage {
        steps = List.copyOf(steps);
        if (steps.size() > MAX)
            throw Text.invalid("sableclevistest.draft_message.too_many_changes_apply_them_first");
        int bytes = 16;
        for (var step : steps) {
            if (step instanceof ParameterEdit e && e.revision() != revision
                    || step instanceof RouteMessage r
                            && (r.revision() != revision || r.plan().length == 0))
                throw Text.invalid("sableclevistest.draft_message.draft_versions_do_not_match");
            bytes +=
                    step instanceof RouteMessage r
                            ? 24 + r.plan().length + r.angles().length()
                            : step instanceof AngleChange a
                                    ? 8 + a.encode().length()
                                    : step instanceof FrameChange f ? 8 + f.encode().length() : 72;
        }
        if (bytes > 60000)
            throw Text.invalid("sableclevistest.draft_message.draft_is_too_large_apply_it");
    }

    static final Type<DraftMessage> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("sableclevistest", "draft"));

    @Override
    public Type<DraftMessage> type() {
        return TYPE;
    }

    static final StreamCodec<RegistryFriendlyByteBuf, DraftMessage> CODEC =
            StreamCodec.of(
                    (buf, m) -> {
                        buf.writeLong(m.revision);
                        buf.writeEnum(m.capture);
                        buf.writeVarInt(m.steps.size());
                        for (var step : m.steps)
                            switch (step) {
                                case ParameterEdit e -> {
                                    buf.writeByte(0);
                                    ParameterEdit.CODEC.encode(buf, e);
                                }
                                case RouteMessage r -> {
                                    buf.writeByte(1);
                                    RouteMessage.CODEC.encode(buf, r);
                                }
                                case AngleChange a -> {
                                    buf.writeByte(2);
                                    buf.writeUtf(a.encode(), LayerMessage.LIMIT);
                                }
                                case Switch s -> {
                                    buf.writeByte(3);
                                    buf.writeEnum(s);
                                }
                                case FrameChange f -> {
                                    buf.writeByte(4);
                                    buf.writeUtf(f.encode(), FrameChange.LIMIT);
                                }
                            }
                    },
                    buf -> {
                        long revision = buf.readLong();
                        var capture = buf.readEnum(Capture.class);
                        int n = buf.readVarInt();
                        if (n < 0 || n > MAX)
                            throw Text.invalid(
                                    "sableclevistest.draft_message.invalid_draft_length");
                        var steps = new ArrayList<Step>(n);
                        for (int i = 0; i < n; i++)
                            steps.add(
                                    switch (buf.readByte()) {
                                        case 0 -> ParameterEdit.CODEC.decode(buf);
                                        case 1 -> RouteMessage.CODEC.decode(buf);
                                        case 2 ->
                                                AngleChange.decode(buf.readUtf(LayerMessage.LIMIT));
                                        case 3 -> buf.readEnum(Switch.class);
                                        case 4 ->
                                                FrameChange.decode(buf.readUtf(FrameChange.LIMIT));
                                        default ->
                                                throw Text.invalid(
                                                        "sableclevistest.draft_message.unknown_edit_operation");
                                    });
                        return new DraftMessage(revision, steps, capture);
                    });

    Joint replay(Joint original) {
        var j = original;
        for (var step : steps) j = step.apply(j);
        return j;
    }

    void receive(ServerPlayer player) {
        if (!ProbeMod.allowed(player)) return;
        var bench = Bench.get(player.serverLevel());
        var ticket = bench.player(player.getUUID()).ticket;
        var ref = bench.selected(player.getUUID());
        if (ticket == null
                || ticket.revision() != revision
                || !ticket.matches(ref)
                || !WandDirectory.OWNER.equals(ref.key().owner())
                || ref.temporary()
                || ref.independentCollision()) {
            ProbeLink.feedback(
                    player,
                    Text.get(
                            "sableclevistest.draft_message.selection_or_constraint_has_changed_draft"));
            return;
        }
        try {
            var j = replay(ref.request());
            if (capture == Capture.HOLD) {
                if (!ParameterEdit.canTravel(j) || ref.phase() != Phase.ACTIVE)
                    throw Text.invalid(
                            "sableclevistest.draft_message.only_an_active_track_or_path");
                double position = ref.travel().position();
                boolean axisChanged =
                        j.path() == null
                                && !j.movementFrame().equals(ref.request().movementFrame());
                if (axisChanged
                        || j.path() != null && !j.path().sameCenterline(ref.request().path())) {
                    var a =
                            j.a().world(player.serverLevel())
                                    .orElseThrow(
                                            () ->
                                                    Text.state(
                                                            "sableclevistest.draft_message.base_not_loaded"));
                    var b =
                            j.b().world(player.serverLevel())
                                    .orElseThrow(
                                            () ->
                                                    Text.state(
                                                            "sableclevistest.draft_message.body_not_loaded"));
                    var relative = j.movementCoordinates(a, b);
                    if (axisChanged) position = relative.x;
                    else
                        position =
                                j.path()
                                        .project(
                                                relative,
                                                ref.request().path() == null
                                                        ? Double.NaN
                                                        : position)
                                        .distance();
                }
                j = j.hold(position);
            } else if (capture == Capture.STOP) {
                if (j.rope() == null)
                    throw Text.invalid("sableclevistest.draft_message.select_a_rope");
                j = j.reel(ref.ropeLength(), j.rope().speed());
            }
            Joint result = j;
            ref.edit(ignored -> result);
            ProbeLink.feedback(
                    player,
                    Text.get(
                            "sableclevistest.draft_message.applied_changes_to_the_whole_constraint"));
        } catch (IllegalStateException | IllegalArgumentException e) {
            ProbeLink.feedback(
                    player, Text.get("sableclevistest.draft_message.not_applied") + Text.error(e));
        } catch (RuntimeException e) {
            ProbeLink.feedback(
                    player,
                    Text.get("sableclevistest.draft_message.unable_to_read_the_draft_check"));
        }
    }
}
