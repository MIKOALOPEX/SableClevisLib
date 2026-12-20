package com.mikoalopex.clevisprobe;

/**
 * Handles placement alignment, creation mode and cancellation commands. A null response requests
 * the default status reply.
 */
final class ProbePlacementCommands {
    private ProbePlacementCommands() {}

    static String snap(Bench.Selection s, String[] w) {
        s.snap = PlacementOptions.snap(w, s.snap);
        return s.effectiveSnap().equals(s.snap)
                ? Text.get("sableclevistest.probe_panel.pick_points")
                        + PlacementOptions.label(s.snap)
                : Text.get("sableclevistest.probe_commands.this_alignment_uses_the_face_center");
    }

    static String start(Bench bench, Bench.Selection s, String action, String[] w) {
        var request = PlacementRequest.parse(w);
        var mode = request.mode();
        var options = request.options();
        if (action.equals("new")) bench.directory.choose(s, 0);
        s.area.stopPicking();
        s.mode = mode;
        s.cancel();
        s.options = options;
        s.entry = request.entry();
        if (action.equals("new"))
            return Text.get("sableclevistest.probe_client.new")
                    + s.modeLabel()
                    + " · "
                    + mode.prompt(true);
        return null;
    }

    static String cancel(Bench.Selection s) {
        s.cancel();
        s.area.stopPicking();
        return null;
    }
}
