package com.mikoalopex.clevisprobe;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.RX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TX;

import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.Joint.Range;
import com.mikoalopex.sableclevislib.api.JointActions;

import java.util.Locale;
import java.util.Map;

/** Translate old command spellings before they enter the picking state. */
record PlacementRequest(Bench.Mode mode, PlacementOptions options, EntryChoice entry) {
    static PlacementRequest parse(String[] words) {
        var args = normalize(words);
        Bench.Mode mode;
        try {
            mode = Bench.Mode.valueOf(args[1].toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw Text.invalid(
                    "sableclevistest.placement_request.choose_connect_weld_path_two_point");
        }
        var options = PlacementOptions.parse(mode, args);
        var limits =
                switch (words[1]) {
                    case "hinge" -> Map.of(RX, new Range(-Math.PI / 2, Math.PI / 2));
                    case "cylinder" -> Map.of(TX, new Range(-2, 2));
                    default -> Map.<Axis, Range>of();
                };
        if (!limits.isEmpty())
            options =
                    new PlacementOptions(
                            options.pull(),
                            options.winch(),
                            options.slack(),
                            options.weld(),
                            new JointActions(options.axes(), limits, Map.of()),
                            false);
        var entry =
                mode.spatial() || mode == Bench.Mode.LOOP
                        ? EntryChoice.parse(args)
                        : EntryChoice.DEFAULT;
        return new PlacementRequest(mode, options, entry);
    }

    private static String[] normalize(String[] words) {
        var axes =
                switch (words[1]) {
                    case "fixed", "weld" -> "none";
                    case "rotary", "hinge" -> "rx";
                    case "generic" -> "rx,ry,rz";
                    case "cylinder" -> "tx,rx";
                    case "planar" -> "tx,ty,rz";
                    case "sync" -> "tx,ty,tz";
                    case "free" -> "tx,ty,tz,rx,ry,rz";
                    case "chain" ->
                            throw Text.invalid(
                                    "sableclevistest.placement_request.please_create_two_connect_constraints_separately");
                    default -> null;
                };
        if (axes == null) {
            if (!words[1].equals("line") && !words[1].equals("slider")) return words;
            var path = words.clone();
            path[1] = "segment";
            return path;
        }
        var args = new String[words.length + 1];
        args[0] = words[0];
        args[1] = words[1].equals("weld") ? "assemble" : "custom";
        args[2] = axes;
        System.arraycopy(words, 2, args, 3, words.length - 2);
        return args;
    }
}
