package com.mikoalopex.clevisprobe;

import java.util.List;
import java.util.function.ToIntFunction;

/** Bit k stays set while the branch at indentation k still has another child below. */
record TreeGuides(int depth, int continuing) {
    static final TreeGuides ROOT = new TreeGuides(0, 0);

    boolean continues(int level) {
        return (continuing & (1 << level)) != 0;
    }

    // Work backwards through the expanded tree before clipping it to the scroll window.
    static <T> TreeGuides[] layout(List<T> rows, ToIntFunction<T> depthOf) {
        var result = new TreeGuides[rows.size()];
        int below = 0;
        for (int i = rows.size() - 1; i >= 0; i--) {
            int depth = depthOf.applyAsInt(rows.get(i));
            below &= (1 << depth) - 1;
            result[i] = depth == 0 ? ROOT : new TreeGuides(depth, below);
            if (depth > 0) below |= 1 << (depth - 1);
        }
        return result;
    }
}
