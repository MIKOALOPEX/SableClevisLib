package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.AngleArc;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.JointActions;
import com.mikoalopex.sableclevislib.api.RotationLayers;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

/** Bounded text shared by the angle editor, commands and server-side validation. */
record LayerMessage(long revision, String text) implements CustomPacketPayload {
    static final int LIMIT = 24576;
    static final Type<LayerMessage> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("sableclevistest", "angles"));
    static final StreamCodec<RegistryFriendlyByteBuf, LayerMessage> CODEC =
            StreamCodec.of(
                    (buf, msg) -> {
                        buf.writeLong(msg.revision);
                        buf.writeUtf(msg.text, LIMIT);
                    },
                    buf -> new LayerMessage(buf.readLong(), buf.readUtf(LIMIT)));

    @Override
    public Type<LayerMessage> type() {
        return TYPE;
    }

    static String encode(RotationLayers layers) {
        var encoded = new StringBuilder();
        encodeLevel(encoded, "", layers);
        if (encoded.length() > LIMIT)
            throw Text.invalid("sableclevistest.layer_message.too_many_angle_segments_please_use");
        return encoded.toString();
    }

    private static void encodeLevel(StringBuilder encoded, String path, RotationLayers layers) {
        var result = new StringJoiner(":");
        result.add(layers.parent().name())
                .add(layers.child() == null ? "none" : layers.child().name())
                .add(layers.overlap().name());
        for (var band : layers.bands()) {
            append(result, band.when());
            if (band.allow() != null) append(result, band.allow());
            else if (layers.child() != null) result.add("_").add("_");
        }
        if (!path.isEmpty()) encoded.append('|').append(path).append('=');
        encoded.append(result.toString().toLowerCase(Locale.ROOT));
        for (int i = 0; i < layers.bands().size(); i++) {
            var nested = layers.bands().get(i).nested();
            if (nested != null)
                encodeLevel(encoded, path.isEmpty() ? Integer.toString(i) : path + "." + i, nested);
        }
    }

    private static void append(StringJoiner result, AngleArc arc) {
        result.add(DecimalField.degrees(arc.start())).add(DecimalField.degrees(arc.end()));
    }

    static RotationLayers parse(String text) {
        if (text.length() > LIMIT)
            throw Text.invalid("sableclevistest.layer_message.angle_data_is_too_long");
        var pieces = text.split("\\|", -1);
        var branches = new HashMap<String, String>();
        for (int i = 1; i < pieces.length; i++) {
            var branch = pieces[i].split("=", 2);
            if (branch.length != 2 || branches.putIfAbsent(branch[0], branch[1]) != null)
                throw Text.invalid(
                        "sableclevistest.layer_message.check_which_angle_segment_the_subgroup");
        }
        var main = parseLevel(pieces[0], "", branches, 0);
        if (!branches.isEmpty())
            throw Text.invalid(
                    "sableclevistest.layer_message.check_which_angle_segment_the_subgroup");
        return main;
    }

    private static RotationLayers parseLevel(
            String text, String prefix, Map<String, String> branches, int depth) {
        if (depth > 2)
            throw Text.invalid("sableclevistest.layer_message.each_rotation_axis_can_be_used");
        var fields = text.toUpperCase(Locale.ROOT).split(":", -1);
        if (fields.length < 5 || fields.length > 67)
            throw Text.invalid(
                    "sableclevistest.layer_message.check_the_segment_count_and_endpoints");
        var parent = Axis.valueOf(fields[0]);
        var child = fields[1].equals("NONE") ? null : Axis.valueOf(fields[1]);
        var overlap = RotationLayers.Overlap.valueOf(fields[2]);
        int stride = child == null ? 2 : 4;
        if ((fields.length - 3) % stride != 0)
            throw Text.invalid("sableclevistest.layer_message.each_segment_needs_a_start_and");
        var bands = new ArrayList<RotationLayers.Band>();
        for (int i = 3; i < fields.length; i += stride) {
            String path = prefix + bands.size();
            var sub = branches.remove(path);
            var when = arc(fields, i);
            boolean missing =
                    child == null || fields[i + 2].equals("_") && fields[i + 3].equals("_");
            var allow = missing ? null : arc(fields, i + 2);
            if (sub == null) bands.add(new RotationLayers.Band(when, allow));
            else {
                if (allow != null && (allow.start() != 0 || allow.end() != 0))
                    throw Text.invalid(
                            "sableclevistest.layer_message.subgroup_conflicts_with_an_existing_angle");
                bands.add(
                        RotationLayers.Band.branch(
                                when, parseLevel(sub, path + ".", branches, depth + 1)));
            }
        }
        return new RotationLayers(parent, child, bands, overlap);
    }

    private static AngleArc arc(String[] fields, int i) {
        return AngleArc.degrees(DecimalField.parse(fields[i]), DecimalField.parse(fields[i + 1]));
    }

    static Joint replace(Joint original, RotationLayers settings) {
        if (original.path() != null
                || original.held()
                || original.radial()
                || original.rope() != null)
            throw Text.invalid(
                    "sableclevistest.layer_message.select_an_editable_regular_motion_check");
        if (settings == null) return original.withLayers(null);
        var joint = original.withLayers(null);
        var actions = JointActions.from(joint);
        for (var axis : Axis.values())
            if (axis.ordinal() >= 3) {
                actions = actions.remove(axis);
                if (joint.limits().containsKey(axis)) joint = joint.unlimited(axis);
                if (!settings.uses(axis) && joint.drives().containsKey(axis))
                    throw new Text.Feedback(
                            Text.get("sableclevistest.layer_message.remove_it_first")
                                    + ProbeAxes.label(axis)
                                    + Text.get("sableclevistest.creation_motion.drive_first"));
            }
        return actions.layered(settings).applyTo(joint);
    }

    void receive(ServerPlayer player) {
        if (!ProbeMod.allowed(player)) return;
        try {
            if (revision == 0) {
                if (!text.startsWith("new custom ") && !text.startsWith("new assemble "))
                    throw Text.invalid("sableclevistest.layer_message.choose_connect_or_weld");
                ProbeCommands.startLayered(player, text);
                return;
            }
            throw Text.invalid("sableclevistest.layer_message.use_a_draft_for_an_existing");
        } catch (IllegalStateException | IllegalArgumentException e) {
            ProbeLink.notice(
                    player,
                    ProbeLink.Notice.ERROR,
                    Text.get("sableclevistest.joint_tree.tip") + Text.error(e));
        }
    }
}
