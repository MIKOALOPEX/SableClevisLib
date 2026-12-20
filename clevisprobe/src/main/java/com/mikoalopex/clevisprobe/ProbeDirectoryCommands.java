package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Anchor;

import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.UUID;

/**
 * Handles directory browsing, selection, inspection and removal commands. A null response requests
 * the default status reply.
 */
final class ProbeDirectoryCommands {
    private ProbeDirectoryCommands() {}

    static String id(ServerPlayer p, Bench bench, UUID id, String[] w) {
        if (w.length == 2) return bench.locate(id, UUID.fromString(w[1]));
        if (w.length != 1)
            throw Text.invalid("sableclevistest.probe_commands.use_id_or_an_id_plus");
        String uuid = bench.require(id).key().slot();
        p.sendSystemMessage(
                Component.literal(Text.get("sableclevistest.probe_commands.click_to_copy") + uuid)
                        .withStyle(
                                style ->
                                        style.withClickEvent(
                                                new ClickEvent(
                                                        ClickEvent.Action.COPY_TO_CLIPBOARD,
                                                        uuid))));
        return "";
    }

    static String pickOrInspect(
            ServerPlayer p,
            ServerLevel level,
            UUID id,
            Bench bench,
            Bench.Selection s,
            String action,
            String[] w) {
        if (w.length == 2) return bench.browse(id, UUID.fromString(w[1]));
        var hit = p.pick(p.blockInteractionRange(), 1, false);
        if (action.equals("pick") && s.area.corner() && hit.getType() == HitResult.Type.MISS)
            return s.area.air(p);
        if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK)
            throw Text.invalid("sableclevistest.probe_commands.aim_at_a_reachable_block_surface");
        if (action.equals("inspect")) {
            var v = block.getLocation();
            var target =
                    Anchor.at(
                            level,
                            block.getBlockPos(),
                            new Vector3d(v.x, v.y, v.z),
                            new Quaterniond());
            if (target.isGround())
                throw Text.invalid("sableclevistest.probe_commands.aim_at_a_movable_body");
            return bench.browse(id, target.body());
        }
        return ProbeMod.pick(p, block.getBlockPos(), block.getDirection(), block.getLocation());
    }

    static String page(UUID id, Bench bench, Bench.Selection s, String[] w) {
        int page = Integer.parseInt(w[1]);
        int total = bench.directory.visible(s).size();
        if (page < 1 || page > Math.max(1, (total + WandDirectory.ROWS - 1) / WandDirectory.ROWS))
            throw Text.invalid("sableclevistest.probe_commands.page_out_of_range");
        s.page = page - 1;
        return bench.list(id);
    }

    static String select(Bench bench, Bench.Selection s, String[] w) {
        int n = Integer.parseInt(w[1]);
        if (n < 1)
            throw Text.invalid("sableclevistest.probe_commands.choose_a_number_from_the_list");
        bench.directory.choose(s, n);
        return null;
    }

    static String step(Bench bench, Bench.Selection s, String action) {
        bench.directory.step(s, action.equals("next"));
        return null;
    }

    static String deselect(Bench bench, Bench.Selection s) {
        bench.directory.choose(s, 0);
        return null;
    }

    static String status(ServerLevel level, UUID id, Bench bench) {
        String status = bench.status(level, id);
        return bench.selected(id) == null ? status : status + "\n" + bench.links(id);
    }

    static String remove(UUID id, Bench bench, Bench.Selection s, String[] w) {
        if (w.length == 2 && Integer.parseInt(w[1]) != s.slot)
            throw Text.invalid("sableclevistest.probe_commands.selection_changed");
        if (bench.require(id).independentCollision())
            throw new Text.Feedback(
                    Text.get(
                                    "sableclevistest.probe_commands.for_independent_collision_disables_preview_removal")
                            + s.slot);
        bench.remove(id);
        return Text.get("sableclevistest.probe_commands.removed_the_selected_public_constraint");
    }

    static String clearBody(
            ServerPlayer p, ServerLevel level, Bench bench, Bench.Selection s, String[] w) {
        if (!p.hasPermissions(2))
            throw Text.invalid(
                    "sableclevistest.probe_commands.batch_cleanup_requires_admin_permission");
        if (w.length == 2 && !w[1].equals("confirm"))
            throw Text.invalid("sableclevistest.probe_commands.use_clevis_clearbody_confirm");
        return bench.clearBody(s, level.getGameTime(), w.length == 2);
    }
}
