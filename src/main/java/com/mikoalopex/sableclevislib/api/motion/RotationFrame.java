package com.mikoalopex.sableclevislib.api.motion;

import com.mikoalopex.sableclevislib.api.Anchor;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/**
 * Resolves independent and grouped angular coordinates without changing the installation pose. The
 * frame turns a measured anchor rotation into the selected reference axes and can remove the
 * attitude prescribed by a linked path.
 *
 * <p>Instances reuse mutable rotations and are not thread-safe. Reference rotations start as
 * identity and are replaced by {@link #update}.
 */
public final class RotationFrame {
    private final AxisFrame.Resolver resolver;
    private final boolean dynamic;
    private final Quaterniond first = new Quaterniond(),
            second = new Quaterniond(),
            relative = new Quaterniond();

    /**
     * Creates a frame for the given anchors and selected rotation axes. Automatic axes resolve with
     * the same rules as {@link AxisFrame#forBase(Anchor)}.
     *
     * @param a first anchor
     * @param b second anchor
     * @param axes rotation reference axes
     * @throws NullPointerException if a required argument is null
     */
    public RotationFrame(Anchor a, Anchor b, AxisFrame axes) {
        resolver = new AxisFrame.Resolver(axes, a, b);
        dynamic = axes.dynamic(a);
    }

    /**
     * Reports whether the selected axes can change relative to anchor A as the bodies move.
     *
     * @return {@code true} when body or world motion can change the frame
     */
    public boolean dynamic() {
        return dynamic;
    }

    /**
     * Remove prescribed path attitude before measuring additional rotation. Writes the selected
     * reference orientation for anchor A to {@link #first()} and the reference for anchor B to
     * {@link #second()}. When {@code linked} is non-null, the second rotation is the inverse of the
     * linked attitude multiplied by the first rotation. Otherwise both rotations are equal.
     *
     * @param tangent travel frame with local X along the path tangent
     * @param linked linked path attitude, or {@code null} when no linked attitude applies
     * @param measured rotation from the first anchor frame to the second
     * @param worldA world orientation of the first anchor frame
     * @throws NullPointerException if a rotation required by the selected axes is null
     */
    public void update(
            Quaterniondc tangent, Quaterniondc linked, Quaterniondc measured, Quaterniondc worldA) {
        resolver.resolve(worldA, measured, tangent, linked, first);
        if (linked == null) second.set(first);
        else second.set(linked).conjugate().mul(first);
    }

    /**
     * Returns the first reference orientation computed by the last {@link #update}. For a frame
     * selected as {@link AxisFrame.Space#LINKED}, this orientation includes the linked attitude.
     *
     * @return the internal first rotation, replaced by the next update
     */
    public Quaterniondc first() {
        return first;
    }

    /**
     * Returns the second reference orientation computed by the last {@link #update}. It is the
     * inverse of the linked attitude multiplied by the first rotation when a linked attitude was
     * supplied, otherwise equal to the first rotation.
     *
     * @return the internal second rotation, replaced by the next update
     */
    public Quaterniondc second() {
        return second;
    }

    /**
     * Computes the measured rotation in the selected axes after removing the prescribed path
     * attitude. The result is inverse(first) times measured times second using the stored reference
     * rotations.
     *
     * @param measured rotation from the first anchor frame to the second
     * @return the internal result rotation, reused by subsequent calls
     * @throws NullPointerException if {@code measured} is null
     */
    public Quaterniond relative(Quaterniondc measured) {
        return relative.set(first).conjugate().mul(measured).mul(second);
    }
}
