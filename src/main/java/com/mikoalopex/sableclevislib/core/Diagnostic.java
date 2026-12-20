package com.mikoalopex.sableclevislib.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Stable failure identity and display arguments independent of language resources.
 *
 * @param code stable identifier for consumers
 * @param arguments ordered substitution strings copied into an immutable list
 * @param message developer-facing explanation
 */
public record Diagnostic(String code, List<String> arguments, String message) {
    /**
     * Copies a diagnostic and its arguments.
     *
     * @param code stable identifier for consumers
     * @param arguments ordered substitution strings copied into an immutable list
     * @param message developer-facing explanation
     * @throws NullPointerException if any component or list entry is null
     */
    public Diagnostic {
        Objects.requireNonNull(code);
        arguments = List.copyOf(arguments);
        Objects.requireNonNull(message);
    }

    private interface Classified {
        Diagnostic diagnostic();
    }

    private static final class Invalid extends IllegalArgumentException implements Classified {
        private final Diagnostic diagnostic;

        Invalid(Diagnostic diagnostic) {
            super(diagnostic.message());
            this.diagnostic = diagnostic;
        }

        public Diagnostic diagnostic() {
            return diagnostic;
        }
    }

    private static final class State extends IllegalStateException implements Classified {
        private final Diagnostic diagnostic;

        State(Diagnostic diagnostic) {
            super(diagnostic.message());
            this.diagnostic = diagnostic;
        }

        public Diagnostic diagnostic() {
            return diagnostic;
        }
    }

    /**
     * Extracts a classified failure without parsing its message.
     *
     * @param exception failure to describe
     * @return the original diagnostic or an {@code unclassified} diagnostic for external failures
     * @throws NullPointerException if the exception is null
     */
    public static Diagnostic from(Throwable exception) {
        if (exception instanceof Classified known) return known.diagnostic();
        return new Diagnostic("unclassified", List.of(), exception.toString());
    }

    /**
     * Formats with the root locale when arguments are supplied. A template without arguments is
     * used verbatim.
     *
     * @param code stable diagnostic identifier
     * @param template English message with string placeholders when arguments are supplied
     * @param values arguments converted to strings in order
     * @return an immutable diagnostic
     * @throws NullPointerException if the code, template or argument array is null
     * @throws java.util.IllegalFormatException if the template cannot format the supplied strings
     */
    public static Diagnostic of(String code, String template, Object... values) {
        if (values.length == 0) return new Diagnostic(code, List.of(), template);
        var args = new ArrayList<String>(values.length);
        for (Object value : values) args.add(String.valueOf(value));
        return new Diagnostic(code, args, String.format(Locale.ROOT, template, args.toArray()));
    }

    /**
     * Constructs a classified argument failure.
     *
     * @param code stable diagnostic identifier
     * @param template English message with string placeholders when arguments are supplied
     * @param values arguments converted to strings in order
     * @return the exception to throw
     * @throws NullPointerException if the code, template or argument array is null
     * @throws java.util.IllegalFormatException if the template cannot format the supplied strings
     */
    public static IllegalArgumentException invalid(String code, String template, Object... values) {
        return new Invalid(of(code, template, values));
    }

    /**
     * Constructs a classified state failure.
     *
     * @param code stable diagnostic identifier
     * @param template English message with string placeholders when arguments are supplied
     * @param values arguments converted to strings in order
     * @return the exception to throw
     * @throws NullPointerException if the code, template or argument array is null
     * @throws java.util.IllegalFormatException if the template cannot format the supplied strings
     */
    public static IllegalStateException state(String code, String template, Object... values) {
        return new State(of(code, template, values));
    }

    /**
     * Validates a required reference with a classified diagnostic.
     *
     * @param <T> reference type
     * @param value reference to check
     * @param code diagnostic identifier for a missing value
     * @param message English message for a missing value
     * @return the non-null value unchanged
     * @throws IllegalArgumentException if the value is null
     * @throws NullPointerException if the value is missing and the code or message is null
     */
    public static <T> T require(T value, String code, String message) {
        if (value == null) throw invalid(code, message);
        return value;
    }
}
