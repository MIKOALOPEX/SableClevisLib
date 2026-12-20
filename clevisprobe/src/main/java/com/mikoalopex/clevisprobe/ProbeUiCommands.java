package com.mikoalopex.clevisprobe;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** Handles wand, panel-page and view-opening commands. */
final class ProbeUiCommands {
    private ProbeUiCommands() {}

    static String open(ServerPlayer player, int page) {
        if (page != 9 || player.isHolding(ProbeMod.PROBE.get())) ProbeLink.open(player, page);
        return "";
    }

    static String wand(ServerPlayer p) {
        if (!p.addItem(new ItemStack(ProbeMod.PROBE.get())))
            return Text.get("sableclevistest.probe_commands.inventory_full");
        return Text.get("sableclevistest.probe_commands.hold_the_wand_and_press_tab");
    }
}
