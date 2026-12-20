package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.RailPath;

import java.util.Arrays;
import java.util.IdentityHashMap;

/**
 * Render-thread cache. Bound the work of the two overlay passes independently of solver sampling.
 */
final class PathOutline {
    private static final int MAX_LINES = 512;
    private static final double TOLERANCE = 1.0 / 256;
    private static final IdentityHashMap<RailPath, int[]> cache = new IdentityHashMap<>();

    static void clear() {
        cache.clear();
    }

    static int[] indices(RailPath path) {
        var result = cache.get(path);
        if (result != null) return result;
        if (cache.size() >= 16) cache.clear();
        int last = path.points().size() - 1;
        int[] out = new int[Math.min(last, MAX_LINES)];
        int count = collect(path, 0, last, MAX_LINES, out, 0);
        result = count == out.length ? out : Arrays.copyOf(out, count);
        cache.put(path, result);
        return result;
    }

    // Bisect until every intermediate sample is close to the chord, or the old line budget is
    // reached.
    private static int collect(RailPath path, int from, int to, int budget, int[] out, int size) {
        if (to - from > 1 && budget > 1 && !straight(path, from, to)) {
            int mid = (from + to) >>> 1;
            size = collect(path, from, mid, budget / 2, out, size);
            return collect(path, mid, to, budget / 2, out, size);
        }
        out[size] = to;
        return size + 1;
    }

    private static boolean straight(RailPath path, int from, int to) {
        var points = path.points();
        var a = points.get(from);
        var b = points.get(to);
        double dx = b.x() - a.x(), dy = b.y() - a.y(), dz = b.z() - a.z();
        double length2 = dx * dx + dy * dy + dz * dz;
        if (length2 == 0) return false;
        for (int i = from + 1; i < to; i++) {
            var p = points.get(i);
            double x = p.x() - a.x(), y = p.y() - a.y(), z = p.z() - a.z();
            double t = Math.clamp((x * dx + y * dy + z * dz) / length2, 0, 1);
            x -= t * dx;
            y -= t * dy;
            z -= t * dz;
            if (x * x + y * y + z * z > TOLERANCE * TOLERANCE) return false;
        }
        return true;
    }

    private PathOutline() {}
}
