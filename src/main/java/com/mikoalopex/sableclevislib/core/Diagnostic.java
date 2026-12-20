package com.mikoalopex.sableclevislib.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Stable failure identity and display arguments, independent of any language or UI resources. */
public record Diagnostic(String code, List<String> arguments, String message) {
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

    /** Preserve the developer message for external failures without interpreting it as a code. */
    public static Diagnostic from(Throwable exception) {
        if (exception instanceof Classified known) return known.diagnostic();
        return new Diagnostic("unclassified", List.of(), exception.toString());
    }

    public static Diagnostic of(String code, String template, Object... values) {
        if (values.length == 0) return new Diagnostic(code, List.of(), template);
        var args = new ArrayList<String>(values.length);
        for (Object value : values) args.add(String.valueOf(value));
        return new Diagnostic(code, args, String.format(Locale.ROOT, template, args.toArray()));
    }

    public static IllegalArgumentException invalid(String code, String template, Object... values) {
        return new Invalid(of(code, template, values));
    }

    public static IllegalStateException state(String code, String template, Object... values) {
        return new State(of(code, template, values));
    }

    public static <T> T require(T value, String code, String message) {
        if (value == null) throw invalid(code, message);
        return value;
    }
}
