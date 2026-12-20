package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Clevis;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.Locale;
import java.util.UUID;

/** Handles help, environment, statistics and sampling commands. */
final class ProbeSystemCommands {
    private ProbeSystemCommands() {}

    static String stopSample(UUID id) {
        return Sampling.cancel(id)
                ? Text.get("sableclevistest.probe_commands.your_sampling_was_canceled")
                : Text.get("sableclevistest.probe_commands.you_have_no_running_sampling");
    }

    static String stats(ServerLevel level) {
        var stats = Clevis.in(level).stats();
        return String.format(
                Locale.ROOT,
                Text.get("sableclevistest.commands.stats"),
                stats.declared(),
                stats.active(),
                stats.waiting(),
                stats.failed(),
                stats.created(),
                stats.released(),
                stats.rebuilt(),
                stats.updates(),
                stats.tickNanos());
    }

    static String sample(ServerPlayer p) {
        Sampling.start(p);
        return Text.get("sableclevistest.probe_commands.warm_up_for_20_ticks_then");
    }
}
