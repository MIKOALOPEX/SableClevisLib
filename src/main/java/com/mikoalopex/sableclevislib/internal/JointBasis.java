package com.mikoalopex.sableclevislib.internal;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.motion.AxisFrame;

import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

import java.util.EnumSet;

/** Installs non-path reference axes. Only mixed, directional constraints need a second handle. */
final class JointBasis {
    private final Joint joint;
    private final Channel primary, secondary;
    private final AxisFrame.Resolver movement, rotation;
    private final Quaterniond move = new Quaterniond(), turn = new Quaterniond();
    private final boolean dynamic;
    private final boolean useTurn;
    private final Vector3d pivot, end;
    private final Quaterniond a, b;
    private boolean initialized;
    long writes;

    static boolean custom(Joint j) {
        return j.kind() == Joint.Kind.GENERIC
                && j.path() == null
                && (j.options().movement() != null
                        || !j.rotationFrame().equals(AxisFrame.ANCHOR)
                                && (j.layers() != null || directional(j, true)));
    }

    private static boolean directional(Joint j, boolean angular) {
        int offset = angular ? 3 : 0;
        int locked = 0;
        for (var axis : Axis.values()) {
            if (axis.ordinal() < offset || axis.ordinal() >= offset + 3) continue;
            if (j.limits().containsKey(axis) || j.drives().containsKey(axis)) return true;
            if (j.locked().contains(axis)) locked++;
        }
        return locked > 0 && locked < 3;
    }

    static boolean separate(Joint j) {
        if (!custom(j)) return false;
        if (j.held() && j.layers() != null) return true;
        return !j.movementFrame().equals(j.rotationFrame())
                && directional(j, false)
                && (j.layers() != null || directional(j, true));
    }

    static GenericConstraintConfiguration angular(Joint j) {
        var locks = EnumSet.noneOf(ConstraintJointAxis.class);
        if (j.layers() == null || j.layers().child() == null || RotationRig.shared(j))
            for (var axis : j.locked()) if (axis.ordinal() >= 3) locks.add(Binding.axis(axis));
        return new GenericConstraintConfiguration(
                j.a().point(), j.b().point(), j.a().frame(), j.b().frame(), locks);
    }

    JointBasis(Joint j, GenericConstraintHandle linear, GenericConstraintHandle angular) {
        joint = j;
        a = j.a().frame();
        b = j.b().frame();
        pivot = j.a().point();
        end = j.b().point();
        useTurn = angular == null && (j.layers() != null || directional(j, true));
        // Grouped rotations own all writes to their angular handle.
        primary = j.layers() != null && angular == null ? null : new Channel(linear);
        secondary = j.layers() == null && angular != null ? new Channel(angular) : null;
        movement = new AxisFrame.Resolver(j.movementFrame(), j.a(), j.b());
        rotation = new AxisFrame.Resolver(j.rotationFrame(), j.a(), j.b());
        dynamic =
                (j.movementFrame().dynamic(j.a()) && (directional(j, false) || j.held()))
                        || j.layers() == null
                                && j.rotationFrame().dynamic(j.a())
                                && directional(j, true);
    }

    boolean dynamic() {
        return dynamic;
    }

    void update(Quaterniondc worldA, Quaterniondc measured) {
        if (initialized && !dynamic) return;
        movement.resolve(worldA, measured, null, null, move);
        rotation.resolve(worldA, measured, null, null, turn);
        if (primary != null) primary.install(useTurn ? turn : move, joint.held());
        if (secondary != null) secondary.install(turn, false);
        initialized = true;
    }

    Quaterniondc angular() {
        return turn;
    }

    void project(Vector3d point) {
        move.transformInverse(point);
    }

    private final class Channel {
        private final GenericConstraintHandle handle;
        private final Quaterniond last = new Quaterniond(), scratch = new Quaterniond();
        private final Vector3d point = new Vector3d(), previous = new Vector3d();

        Channel(GenericConstraintHandle handle) {
            this.handle = handle;
        }

        void install(Quaterniondc q, boolean held) {
            boolean rotated = !initialized || Math.abs(last.dot(q)) < 1 - 1e-13;
            if (!rotated && !held) return;
            point.set(pivot);
            if (held) {
                point.set(joint.guide().held(), 0, 0);
                move.transform(point);
                a.transform(point);
                point.add(pivot);
            }
            if (rotated || previous.distanceSquared(point) > 1e-14) {
                handle.setFrame1(point, scratch.set(a).mul(q));
                previous.set(point);
                writes++;
            }
            if (rotated) {
                handle.setFrame2(end, scratch.set(b).mul(q));
                last.set(q);
                writes++;
            }
        }
    }
}
