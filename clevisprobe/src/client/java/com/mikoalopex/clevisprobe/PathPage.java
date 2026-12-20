package com.mikoalopex.clevisprobe;

import java.util.Locale;

/** Lists the path creation shortcuts and remembers the open section. */
final class PathPage {
    private final ProbePanel panel;
    private int group;

    PathPage(ProbePanel panel) {
        this.panel = panel;
    }

    void build() {
        var types =
                new Bench.Mode[][] {
                    {Bench.Mode.SEGMENT, Bench.Mode.ARC, Bench.Mode.LOOP, Bench.Mode.CURVE},
                    {Bench.Mode.PARABOLA, Bench.Mode.S_CURVE, Bench.Mode.WAVE, Bench.Mode.HELIX}
                };
        int y = 55;
        for (int i = 0; i < types.length; i++) {
            int id = i;
            panel.branch(
                    8,
                    y,
                    288,
                    i == 0
                            ? Text.get("sableclevistest.probe_panel.basic_paths")
                            : Text.get("sableclevistest.probe_panel.other_curves"),
                    group == i,
                    () -> {
                        group = group == id ? -1 : id;
                        panel.refreshEditor();
                    });
            y += 22;
            if (group != i) continue;
            for (int n = 0; n < types[i].length; n++) {
                var mode = types[i][n];
                panel.button(
                        18 + n % 2 * 140,
                        y + n / 2 * 22,
                        137,
                        mode.label(),
                        true,
                        () ->
                                panel.placement(
                                        "new " + mode.name().toLowerCase(Locale.ROOT),
                                        mode.label()));
            }
            y += 46;
        }
    }
}
