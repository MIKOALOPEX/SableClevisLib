package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Joint;

import java.util.Locale;

/** Converts a path entry option into the target travel coordinate. */
record EntryChoice(Kind kind, int segment, double value) {
    enum Kind {
        NEAREST("sableclevistest.entry_choice.nearest_point"),
        START("sableclevistest.entry_choice.start_a"),
        END("sableclevistest.entry_choice.end_b"),
        PERCENT("sableclevistest.entry_choice.full_length_ratio"),
        DISTANCE("sableclevistest.entry_choice.blocks_along_path"),
        SPAN("sableclevistest.entry_choice.in_specified_segment");
        private final String label;

        String label() {
            return Text.get(label);
        }

        Kind(String label) {
            this.label = label;
        }
    }

    static final EntryChoice DEFAULT = new EntryChoice(Kind.NEAREST, 1, 0);

    EntryChoice {
        if (!Double.isFinite(value)
                || value < 0
                || (kind == Kind.PERCENT || kind == Kind.SPAN) && value > 100)
            throw Text.invalid("sableclevistest.entry_choice.enter_a_non_negative_block_count");
        if (segment < 1)
            throw Text.invalid("sableclevistest.entry_choice.segment_numbers_start_at_1");
    }

    static EntryChoice parse(String[] args) {
        if (args.length == 2) return DEFAULT;
        var type = Kind.valueOf(args[2].toUpperCase(Locale.ROOT));
        int expected =
                switch (type) {
                    case SPAN -> 5;
                    case PERCENT, DISTANCE -> 4;
                    default -> 3;
                };
        if (args.length != expected)
            throw Text.invalid(
                    "sableclevistest.entry_choice.incorrect_number_of_attachment_parameters");
        return new EntryChoice(
                type,
                expected == 5 ? Integer.parseInt(args[3]) : 1,
                expected > 3 ? DecimalField.parse(args[expected - 1]) : 0);
    }

    String argument() {
        String id = kind.name().toLowerCase(Locale.ROOT);
        return switch (kind) {
            case DISTANCE, PERCENT -> id + " " + value;
            case SPAN -> id + " " + segment + " " + value;
            default -> id;
        };
    }

    Joint apply(Joint joint) {
        return switch (kind) {
            case NEAREST -> joint;
            case START -> joint.enterAt(0);
            case END -> joint.enterAtFraction(1);
            case DISTANCE -> joint.enterAt(value);
            case PERCENT -> joint.enterAtFraction(value / 100);
            case SPAN -> joint.enterAtSegment(segment - 1, value / 100);
        };
    }
}
