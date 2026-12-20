package com.mikoalopex.clevisprobe;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.Locale;
import java.util.UUID;

/** Routes wand command input to the command tree and its handlers. */
final class ProbeCommands {
    static void register(RegisterCommandsEvent event) {
        ProbeCommandTree.register(event);
    }

    static void startLayered(ServerPlayer p, String input) {
        run(p, "quick " + input);
    }

    static int run(ServerPlayer p, String input) {
        try (var language = Text.forPlayer(p)) {
            try {
                boolean quick = input.startsWith("quick ");
                String[] args =
                        (quick ? input.substring(6) : input)
                                .trim()
                                .toLowerCase(Locale.ROOT)
                                .split("\\s+");
                String response = execute(p, args);
                if (quick) ProbeLink.feedback(p, response.lines().findFirst().orElse(""));
                else if (!response.isEmpty()) p.sendSystemMessage(Component.literal(response));
                return 1;
            } catch (IllegalArgumentException | IllegalStateException ex) {
                if (input.startsWith("quick "))
                    ProbeLink.notice(
                            p,
                            ProbeLink.Notice.ERROR,
                            Text.get("sableclevistest.joint_tree.tip") + Text.error(ex));
                else p.sendSystemMessage(Component.literal(Text.error(ex) + " · /clevis help"));
                return 0;
            }
        }
    }

    private static String execute(ServerPlayer p, String[] w) {
        var level = p.serverLevel();
        var id = p.getUUID();
        var bench = Bench.get(level);
        var s = bench.player(id);
        String action = w[0];
        if (action.equals("area")) return s.area.command(p, bench, s, w);
        if (action.equals("id")) return ProbeDirectoryCommands.id(p, bench, id, w);
        int length = requiredLength(action, w);
        if (w.length != length)
            throw Text.invalid("sableclevistest.area_session.wrong_parameter_count");
        return dispatch(p, level, id, bench, s, action, w);
    }

    private static int requiredLength(String action, String[] w) {
        return switch (action) {
            case "new", "mode", "share", "snap" -> w.length >= 2 ? w.length : 2;
            case "remove", "clearbody", "inspect" -> w.length == 1 ? 1 : 2;
            case "contacts" -> w.length == 3 ? 3 : 2;
            case "winch",
                    "select",
                    "page",
                    "release",
                    "unlimit",
                    "lock",
                    "unlock",
                    "autolock",
                    "speed",
                    "spin",
                    "detach" ->
                    2;
            case "limit", "transfer" -> 4;
            case "reel", "distance" -> 3;
            case "path" ->
                    w.length < 2
                            ? 3
                            : switch (w[1]) {
                                case "line" -> 3;
                                case "arc" -> 4;
                                case "bezier" -> 11;
                                default ->
                                        throw Text.invalid(
                                                "sableclevistest.probe_commands.supports_line_arc_bezier");
                            };
            case "drive" -> w.length == 6 ? 6 : 5;
            default -> 1;
        };
    }

    private static String dispatch(
            ServerPlayer p,
            ServerLevel level,
            UUID id,
            Bench bench,
            Bench.Selection s,
            String action,
            String[] w) {
        String response =
                switch (action) {
                    case "help" -> Text.get("sableclevistest.commands.help");
                    case "env" -> bench.environment(level, id);
                    case "stopsample" -> ProbeSystemCommands.stopSample(id);
                    case "stats" -> ProbeSystemCommands.stats(level);
                    case "sample" -> ProbeSystemCommands.sample(p);
                    case "panel" -> ProbeUiCommands.open(p, 9);
                    case "load" -> ProbeUiCommands.open(p, 7);
                    case "flex" -> ProbeUiCommands.open(p, 8);
                    case "ui" -> ProbeUiCommands.open(p, 1);
                    case "view" -> ProbeUiCommands.open(p, 3);
                    case "params" -> ProbeUiCommands.open(p, 4);
                    case "route" -> ProbeUiCommands.open(p, 5);
                    case "wand" -> ProbeUiCommands.wand(p);
                    case "snap" -> ProbePlacementCommands.snap(s, w);
                    case "mode", "new" -> ProbePlacementCommands.start(bench, s, action, w);
                    case "cancel" -> ProbePlacementCommands.cancel(s);
                    case "pick", "inspect" ->
                            ProbeDirectoryCommands.pickOrInspect(p, level, id, bench, s, action, w);
                    case "all" -> bench.browse(id, null);
                    case "page" -> ProbeDirectoryCommands.page(id, bench, s, w);
                    case "select" -> ProbeDirectoryCommands.select(bench, s, w);
                    case "prev", "next" -> ProbeDirectoryCommands.step(bench, s, action);
                    case "deselect" -> ProbeDirectoryCommands.deselect(bench, s);
                    case "links" -> bench.links(id);
                    case "status" -> ProbeDirectoryCommands.status(level, id, bench);
                    case "list" -> bench.list(id);
                    case "remove" -> ProbeDirectoryCommands.remove(id, bench, s, w);
                    case "clearbody" -> ProbeDirectoryCommands.clearBody(p, level, bench, s, w);
                    case "distance" -> ProbeJointCommands.distance(id, bench, w);
                    case "transfer" -> ProbeJointCommands.transfer(id, bench, w);
                    case "winch" -> ProbeJointCommands.winch(id, bench, w);
                    case "reel" -> ProbeJointCommands.reel(id, bench, w);
                    case "stopreel" -> ProbeJointCommands.stopReel(id, bench);
                    case "path" -> ProbeJointCommands.path(level, id, bench, w);
                    case "trace" -> ProbeJointCommands.showTrace(p, level, id, bench);
                    case "share" -> bench.share(id, Integer.parseInt(w[1]), EntryChoice.parse(w));
                    case "hold" -> ProbeJointCommands.hold(id, bench);
                    case "resume" -> ProbeJointCommands.resume(id, bench);
                    case "autolock" -> ProbeJointCommands.autoLock(id, bench, w);
                    case "detach" -> ProbeJointCommands.detach(id, bench, w);
                    case "spin" -> ProbeJointCommands.spin(id, bench, w);
                    case "speed" -> ProbeJointCommands.speed(id, bench, w);
                    case "contacts" -> ProbeJointCommands.contacts(level, id, bench, s, w);
                    case "retry" -> ProbeJointCommands.retry(id, bench);
                    case "drive", "release", "limit", "unlimit", "lock", "unlock" ->
                            ProbeJointCommands.editAxisCommand(id, bench, s, action, w);
                    default -> throw Text.invalid("sableclevistest.probe_commands.unknown_action");
                };
        return response != null ? response : bench.status(level, id);
    }
}
