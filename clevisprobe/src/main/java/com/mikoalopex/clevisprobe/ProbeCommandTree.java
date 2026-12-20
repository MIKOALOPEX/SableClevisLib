package com.mikoalopex.clevisprobe;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;

/** Builds the Brigadier command tree and binds named executors and suggestions. */
final class ProbeCommandTree {
    private static final List<String> OPTIONS = suggestions();

    private static List<String> suggestions() {
        var commands =
                new ArrayList<>(
                        List.of(
                                "area box",
                                "area multi",
                                "area anchors",
                                "area query",
                                "area depth 4",
                                "area scope inside",
                                "area scope both",
                                "area scope any",
                                "area scope crossing",
                                "area scope ground",
                                "area loaded",
                                "area clear",
                                "area discard",
                                "area kind",
                                "area state",
                                "area disable joint",
                                "area disable independent",
                                "area restore joint",
                                "area restore independent",
                                "area disable",
                                "area restore",
                                "area undo",
                                "area delete",
                                "area confirm",
                                "area relations",
                                "area on",
                                "area off",
                                "id",
                                "pick",
                                "snap free",
                                "snap center",
                                "snap face",
                                "snap grid 5",
                                "new custom none",
                                "new custom tx,rx",
                                "new custom ry,rz",
                                "new assemble rx face 0 20",
                                "new assemble tx,rx keep 0 0",
                                "new assemble none keep 0 20",
                                "new rope 2 b",
                                "new attract point",
                                "new attract face",
                                "new attract exact 90",
                                "new custom rx:-30:60",
                                "new assemble ry:-45:45 face 0 0",
                                "transfer 2 1 1",
                                "new custom rx",
                                "wand",
                                "ui",
                                "view",
                                "params",
                                "route",
                                "load",
                                "flex",
                                "status",
                                "links",
                                "list",
                                "inspect",
                                "all",
                                "select 1",
                                "page 1",
                                "deselect",
                                "winch a",
                                "winch b",
                                "env",
                                "stopsample",
                                "cancel",
                                "contacts on",
                                "contacts off",
                                "remove",
                                "stats",
                                "sample",
                                "retry",
                                "help",
                                "share 1",
                                "trace",
                                "path line 6",
                                "path arc 4 90",
                                "path bezier 3 0 0 3 0 3 6 0 3"));
        for (var mode : Bench.Mode.values()) {
            String name = mode.name().toLowerCase(Locale.ROOT);
            commands.add("mode " + name);
            commands.add("new " + name);
        }
        return List.copyOf(commands);
    }

    private ProbeCommandTree() {}

    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(clevisCommand());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> clevisCommand() {
        var root = Commands.literal("clevis");
        root.requires(ProbeCommandTree::canUse);
        root.then(purgeCommand());
        root.executes(ProbeCommandTree::showHelp);
        root.then(optionsCommand());
        return root;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> purgeCommand() {
        var purge = Commands.literal("purge");
        purge.requires(ProbeCommandTree::canPurge);
        purge.executes(ProbeCommandTree::previewPurge);
        purge.then(confirmPurgeCommand());
        return purge;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> confirmPurgeCommand() {
        var confirm = Commands.literal("confirm");
        confirm.executes(ProbeCommandTree::confirmPurge);
        return confirm;
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> optionsCommand() {
        var options = Commands.argument("options", StringArgumentType.greedyString());
        options.requires(ProbeCommandTree::canUseOptions);
        options.suggests(ProbeCommandTree::suggestOptions);
        options.executes(ProbeCommandTree::runOptions);
        return options;
    }

    private static boolean canUse(CommandSourceStack source) {
        return source.hasPermission(2)
                || source.getEntity() instanceof ServerPlayer p && ProbeMod.allowed(p);
    }

    private static boolean canPurge(CommandSourceStack source) {
        return source.hasPermission(2);
    }

    private static boolean canUseOptions(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer p && ProbeMod.allowed(p);
    }

    private static int showHelp(CommandContext<CommandSourceStack> context)
            throws CommandSyntaxException {
        return ProbeCommands.run(context.getSource().getPlayerOrException(), "help");
    }

    private static int previewPurge(CommandContext<CommandSourceStack> context) {
        return purge(context.getSource(), false);
    }

    private static int confirmPurge(CommandContext<CommandSourceStack> context) {
        return purge(context.getSource(), true);
    }

    private static int runOptions(CommandContext<CommandSourceStack> context)
            throws CommandSyntaxException {
        return ProbeCommands.run(
                context.getSource().getPlayerOrException(),
                StringArgumentType.getString(context, "options"));
    }

    private static CompletableFuture<Suggestions> suggestOptions(
            CommandContext<CommandSourceStack> context, SuggestionsBuilder builder)
            throws CommandSyntaxException {
        var player = context.getSource().getPlayerOrException();
        var ref = Bench.get(player.serverLevel()).selected(player.getUUID());
        if (ref == null) return SharedSuggestionProvider.suggest(OPTIONS, builder);
        var options = new ArrayList<>(OPTIONS);
        options.addAll(ProbeAxes.options(ref.request()));
        return SharedSuggestionProvider.suggest(options, builder);
    }

    private static int purge(CommandSourceStack source, boolean confirm) {
        try (var language =
                Text.forPlayer(source.getEntity() instanceof ServerPlayer player ? player : null)) {
            try {
                String text = Bench.purge(source, confirm);
                source.sendSuccess(() -> Component.literal(text), confirm);
                return 1;
            } catch (IllegalStateException e) {
                source.sendFailure(Component.literal(Text.error(e)));
                return 0;
            }
        }
    }
}
