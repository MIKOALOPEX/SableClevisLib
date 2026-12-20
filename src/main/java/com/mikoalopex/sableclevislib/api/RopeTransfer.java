package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.Objects;

/** Two native ropes with their winches at the same guide. No intermediate body or controller. */
public final class RopeTransfer {
    private RopeTransfer() {}

    private static Anchor guide(JointRef ref) {
        var joint = ref.request();
        if (ref.phase() != Phase.ACTIVE || joint.rope() == null)
            throw Diagnostic.invalid("active_ropes", "Select two active ropes");
        return joint.rope().winch() == RopeSpec.End.A ? joint.a() : joint.b();
    }

    /**
     * Replace the two length commands together. Both ropes must remain active to finish in sync.
     */
    public static void move(JointRef from, JointRef to, double blocks, double speed) {
        if (from == to || !Double.isFinite(blocks) || blocks <= 0)
            throw Diagnostic.invalid(
                    "distinct_ropes",
                    "Requires two different ropes and a positive transfer amount");
        var a = guide(from);
        var b = guide(to);
        if (!a.dimension().equals(b.dimension())
                || !Objects.equals(a.body(), b.body())
                || a.point().distanceSquared(b.point()) > 1e-8)
            throw Diagnostic.invalid(
                    "winch_body", "Both ropes' winch ends must share the same attachment point");
        double current = from.ropeLength(), other = to.ropeLength();
        var shorter = from.request().reel(current - blocks, speed);
        var longer = to.request().reel(other + blocks, speed);
        from.edit(j -> shorter);
        to.edit(j -> longer);
    }
}
