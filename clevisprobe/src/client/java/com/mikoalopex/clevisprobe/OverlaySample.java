package com.mikoalopex.clevisprobe;

import java.util.Arrays;
import java.util.Locale;

/** Alternate normal and suppressed world overlays without changing subscriptions or physics. */
final class OverlaySample {
    private static final long PHASE = 3_000_000_000L;
    private static final long WARMUP = 500_000_000L;
    private final long started;
    private long last;
    private int lastPhase = -1;
    private final Times visible = new Times(), hidden = new Times(), submit = new Times();
    private boolean record;

    OverlaySample(long start) {
        started = start;
    }

    boolean finished(long now) {
        return now - started >= 4 * PHASE;
    }

    boolean begin(long now) {
        long elapsed = now - started;
        int phase = (int) (elapsed / PHASE);
        boolean draw = (phase & 1) == 0;
        record = phase == lastPhase && elapsed % PHASE >= WARMUP;
        if (record) (draw ? visible : hidden).add(now - last);
        last = now;
        lastPhase = phase;
        return draw;
    }

    void submitted(long nanos) {
        if (record) submit.add(nanos);
    }

    String report() {
        return Text.get("sableclevistest.overlay_sample.clevis_client_sampling_ms_p50_p95")
                + visible.summary()
                + Text.get("sableclevistest.overlay_sample.off")
                + hidden.summary()
                + Text.get("sableclevistest.overlay_sample.draw_calls")
                + submit.summary();
    }

    private static final class Times {
        private final long[] values = new long[16384];
        private int size;

        void add(long value) {
            if (size < values.length) values[size++] = value;
        }

        String summary() {
            if (size < 10) return Text.get("sableclevistest.overlay_sample.not_enough_samples");
            Arrays.sort(values, 0, size);
            return String.format(
                    Locale.ROOT,
                    "%.3f/%.3f (n=%d)",
                    values[(size - 1) / 2] / 1e6,
                    values[(int) Math.ceil(.95 * size) - 1] / 1e6,
                    size);
        }
    }
}
