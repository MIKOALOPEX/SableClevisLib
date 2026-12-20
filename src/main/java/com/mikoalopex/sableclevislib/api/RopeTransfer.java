package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.Objects;

/**
 * Two native ropes with their winches at the same guide point and no intermediate body or
 * controller. The operation changes target lengths and reel speeds only. The two ropes continue to
 * run independently, so the caller must coordinate stopping, removal, or retargeting.
 */
public final class RopeTransfer {
    private RopeTransfer() {}

    private static Anchor guide(JointRef ref) {
        var joint = ref.request();
        if (ref.phase() != Phase.ACTIVE || joint.rope() == null)
            throw Diagnostic.invalid("active_ropes", "Select two active ropes");
        return joint.rope().winch() == RopeSpec.End.A ? joint.a() : joint.b();
    }

    /**
     * Replaces the two length commands together. The source rope targets its current payout minus
     * {@code blocks}, and the destination rope targets its current payout plus {@code blocks}. Both
     * commands use {@code speed}. Current lengths, collision radii, and winch ends are preserved.
     * Both ropes must remain active to finish in sync.
     *
     * <p>A rope's winch end is anchor A for {@link RopeSpec.End#A} and anchor B for {@link
     * RopeSpec.End#B}. Both winch ends must share a dimension, a body identity, and a position
     * within {@code 1e-4} blocks. The resulting targets must stay within the {@link RopeSpec}
     * length range. Both references must be non-null and distinct.
     *
     * <p>Call on the server thread outside physics steps. The source edit is applied before the
     * destination edit, so a destination edit failure does not roll back the source edit.
     *
     * @param from active source rope whose target payout is reduced
     * @param to active destination rope whose target payout is increased, must differ from {@code
     *     from}
     * @param blocks positive finite transfer amount in blocks
     * @param speed new reel speed for both ropes in blocks per second, finite and positive
     * @throws NullPointerException if one reference is null and the other is not
     * @throws IllegalArgumentException if the references are equal, the amount is not finite and
     *     positive, either rope is not active or has no rope, the winch ends do not share a guide
     *     point, or a resulting length or speed is invalid
     * @throws IllegalStateException if an edit is rejected in the current thread, physics step, or
     *     lifecycle state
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
