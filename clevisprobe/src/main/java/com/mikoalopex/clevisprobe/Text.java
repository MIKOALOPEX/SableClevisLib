package com.mikoalopex.clevisprobe;

import com.google.gson.JsonParser;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import net.minecraft.locale.Language;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.IllegalFormatException;
import java.util.Locale;
import java.util.Map;

/** Looks up wand text in the active client language or the current server recipient's language. */
final class Text {
    private record Bundle(boolean chinese, Map<String, String> messages) {}

    private static final ThreadLocal<Bundle> RECIPIENT = new ThreadLocal<>();

    private Text() {}

    static String get(String key) {
        var bundle = RECIPIENT.get();
        if (bundle == null) {
            var language = Language.getInstance();
            String value = language.getOrDefault(key);
            if (!key.equals(value)) return value;
        } else {
            String value = bundle.messages.get(key);
            if (value != null) return value;
        }
        return English.VALUES.messages.getOrDefault(key, key);
    }

    // Client and integrated server share a process. Never change the global language.
    static Scope forPlayer(ServerPlayer player) {
        return forLanguage(player == null ? "en_us" : player.clientInformation().language());
    }

    static Scope forLanguage(String locale) {
        boolean chinese = "zh_cn".equalsIgnoreCase(locale);
        return use(chinese ? Chinese.VALUES : English.VALUES);
    }

    static boolean chineseRecipient() {
        var recipient = RECIPIENT.get();
        return recipient != null && recipient.chinese;
    }

    private static Scope use(Bundle bundle) {
        var previous = RECIPIENT.get();
        if (previous == bundle) return Scope.UNCHANGED;
        RECIPIENT.set(bundle);
        return previous == null ? Scope.CLEAR : () -> RECIPIENT.set(previous);
    }

    interface Scope extends AutoCloseable {
        Scope UNCHANGED = () -> {};
        Scope CLEAR = RECIPIENT::remove;

        @Override
        void close();
    }

    private static class English {
        static final Bundle VALUES = new Bundle(false, load("en_us"));
    }

    private static class Chinese {
        static final Bundle VALUES = new Bundle(true, load("zh_cn"));
    }

    private static Map<String, String> load(String locale) {
        var result = new HashMap<String, String>();
        try (var stream =
                Text.class.getResourceAsStream(
                        "/assets/sableclevistest/lang/" + locale + ".json")) {
            if (stream == null) throw new IllegalStateException("Missing tool language: " + locale);
            var root =
                    JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8))
                            .getAsJsonObject();
            root.entrySet().forEach(e -> result.put(e.getKey(), e.getValue().getAsString()));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read tool language: " + locale, e);
        }
        return Map.copyOf(result);
    }

    static String error(Throwable exception) {
        if (exception instanceof Feedback || exception instanceof StateFeedback)
            return exception.getMessage();
        var problem = Diagnostic.from(exception);
        if (!problem.code().equals("unclassified")) return error(problem);
        return get(
                exception instanceof IllegalArgumentException
                        ? "sableclevistest.error.invalid"
                        : "sableclevistest.error.failure");
    }

    static Feedback invalid(String key) {
        return new Feedback(get(key));
    }

    static StateFeedback state(String key) {
        return new StateFeedback(get(key));
    }

    /** A tool validation message already resolved for the recipient. */
    static final class Feedback extends IllegalArgumentException {
        Feedback(String message) {
            super(message);
        }
    }

    static final class StateFeedback extends IllegalStateException {
        StateFeedback(String message) {
            super(message);
        }
    }

    static String error(Diagnostic problem) {
        if (problem == null) return "";
        var key = "sableclevistest.error.api." + problem.code();
        String pattern = get(key);
        if (pattern.equals(key)) return get("sableclevistest.error.failure");
        if (problem.arguments().isEmpty()) return pattern;
        try {
            return String.format(Locale.ROOT, pattern, problem.arguments().toArray());
        } catch (IllegalFormatException invalidTranslation) {
            return problem.message();
        }
    }
}
