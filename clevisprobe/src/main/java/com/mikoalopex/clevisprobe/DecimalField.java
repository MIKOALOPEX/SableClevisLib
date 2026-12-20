package com.mikoalopex.clevisprobe;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Parses numeric input and formats decimal values shared by the editor and commands. */
final class DecimalField {
    /** Same limit as the EditBox widgets created by ProbePanel. */
    static final int MAX_LENGTH = 26;

    private static final double PLAIN_MIN = 1e-6;
    private static final double PLAIN_MAX = 1e10;
    private static final int SCALE = 6;

    private DecimalField() {}

    static String degrees(double radians) {
        return format(Math.toDegrees(radians));
    }

    /** Formats finite values without trailing zeros. */
    static String format(double value) {
        if (!Double.isFinite(value))
            throw Text.invalid("sableclevistest.decimal_field.only_finite_numbers_can_be_shown");
        if (value == 0) return "0";
        if (Math.abs(value) < PLAIN_MIN || Math.abs(value) >= PLAIN_MAX)
            return Double.toString(value);
        return BigDecimal.valueOf(value)
                .setScale(SCALE, RoundingMode.HALF_UP)
                .stripTrailingZeros()
                .toPlainString();
    }

    /** Accepts incomplete decimals while the player is typing. */
    static boolean accepts(String text) {
        if (text == null || text.length() > MAX_LENGTH) return false;
        int i = 0;
        int length = text.length();
        if (i < length && (text.charAt(i) == '+' || text.charAt(i) == '-')) i++;
        int digits = 0;
        int dots = 0;
        while (i < length) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                digits++;
                i++;
            } else if (c == '.' && dots == 0) {
                dots++;
                i++;
            } else {
                break;
            }
        }
        // Empty text or a lone sign is still a valid intermediate state.
        if (digits == 0 && dots == 0) return i == length;
        if (i < length && (text.charAt(i) == 'e' || text.charAt(i) == 'E')) {
            // A mantissa made only of "." cannot grow into a number once an
            // exponent follows, so reject ".e" instead of accepting a dead end.
            if (digits == 0) return false;
            i++;
            if (i < length && (text.charAt(i) == '+' || text.charAt(i) == '-')) i++;
            while (i < length && text.charAt(i) >= '0' && text.charAt(i) <= '9') i++;
        }
        return i == length;
    }

    /** Validates a complete finite decimal before applying a change. */
    static double parse(String text) {
        if (text == null) throw Text.invalid("sableclevistest.decimal_field.value_cannot_be_empty");
        if (text.isEmpty())
            throw Text.invalid("sableclevistest.decimal_field.please_enter_a_value");
        if (text.length() > MAX_LENGTH)
            throw new Text.Feedback(
                    Text.get("sableclevistest.decimal_field.at_most")
                            + MAX_LENGTH
                            + Text.get("sableclevistest.decimal_field.characters"));
        if (!accepts(text))
            throw Text.invalid("sableclevistest.decimal_field.value_can_only_contain_digits_signs");
        double value;
        try {
            value = Double.parseDouble(text);
        } catch (NumberFormatException e) {
            throw Text.invalid("sableclevistest.decimal_field.incomplete_number_format");
        }
        if (!Double.isFinite(value))
            throw Text.invalid("sableclevistest.decimal_field.value_must_be_a_finite_number");
        return value;
    }

    /** Adds a decimal step without accumulating binary rounding errors. */
    static String step(String text, double delta) {
        if (!Double.isFinite(delta))
            throw Text.invalid("sableclevistest.decimal_field.step_must_be_a_finite_number");
        BigDecimal next = BigDecimal.valueOf(parse(text)).add(BigDecimal.valueOf(delta));
        double value = next.doubleValue();
        if (!Double.isFinite(value))
            throw Text.invalid(
                    "sableclevistest.decimal_field.stepped_value_is_outside_the_displayable");
        return format(value);
    }
}
