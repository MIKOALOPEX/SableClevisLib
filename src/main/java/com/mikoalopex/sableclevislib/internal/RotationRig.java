package com.mikoalopex.sableclevislib.internal;

import com.mikoalopex.sableclevislib.api.AngleArc;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.RotationLayers;
import com.mikoalopex.sableclevislib.api.motion.AxisFrame;
import com.mikoalopex.sableclevislib.api.motion.RotationFrame;
import com.mikoalopex.sableclevislib.core.Diagnostic;
import com.mikoalopex.sableclevislib.core.NativePair;

import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintConfiguration;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.EnumSet;

/**
 * A parent axis in the selected frame and a child axis carried by its rotation. No intermediate
 * body.
 */
final class RotationRig {
    private final RotationLayers layers;
    private final GenericConstraintHandle main, child;
    private final Vector3d u, v, w, a, b;
    private final RotationLayers.Reader reader;
    private final RotationLayers.ThreeAngles three;
    private final Channel tip;
    private static final AngleArc ZERO = new AngleArc(0, 0);
    private RotationLayers.Band branch;
    private RotationLayers.Band lastPart;
    private double lastTip = Double.NaN;
    private final Quaterniond first, second, scratch = new Quaterniond();
    private final Channel outer, inner;
    private final RotationFrame frame;
    private final boolean separateTravel;
    private final Quaterniond heldTangent, heldAttitude;
    private boolean followChild;
    private double lastParent = Double.NaN, lastChild = Double.NaN;
    long frames, writes;

    // With a fixed pivot and free full-circle parent, the child frame can carry all locks.
    static boolean shared(Joint j) {
        return j.layers() != null
                && j.layers().child() != null
                && (j.path() != null
                        || j.locked().contains(Axis.TX)
                                && j.locked().contains(Axis.TY)
                                && j.locked().contains(Axis.TZ))
                && !j.drives().containsKey(j.layers().parent())
                && j.layers().component(0).equals(AngleArc.FULL);
    }

    boolean dynamic(MotionBinding binding) {
        var drive = binding.drive(layers.parent());
        var command = binding.command(layers.parent());
        return child != null
                || frame != null && frame.dynamic()
                || command != null && command.velocity()
                || drive != null && drive.angularRate() != 0;
    }

    RotationRig(NativePair pair, GenericConstraintHandle travel, Joint joint) {
        layers = joint.layers();
        a = joint.a().point();
        b = joint.b().point();
        first = joint.a().frame();
        second = joint.b().frame();
        u = unit(layers.parent());
        v = layers.child() == null ? null : unit(layers.child());
        reader = new RotationLayers.Reader(layers.parent(), layers.child());
        var third = layers.third();
        w = third == null ? null : unit(third);
        three =
                third == null
                        ? null
                        : new RotationLayers.ThreeAngles(layers.parent(), layers.child(), third);
        frame =
                joint.path() == null && joint.rotationFrame().equals(AxisFrame.ANCHOR)
                        ? null
                        : new RotationFrame(joint.a(), joint.b(), joint.rotationFrame());
        heldTangent =
                joint.path() != null && joint.held()
                        ? GuideController.basis(joint.path().at(joint.guide().held()).tangent())
                        : null;
        heldAttitude = heldTangent == null ? null : joint.path().orientation(joint.guide().held());
        boolean share = shared(joint);
        // The travel handle is rewritten by the guide. It must never receive an angular frame.
        separateTravel = joint.path() != null;
        main = !separateTravel ? travel : angular(pair, joint, v == null || share);
        outer = new Channel(main, layers.parent());
        if (v == null) {
            child = null;
            inner = null;
        } else {
            child = share ? main : angular(pair, joint, true);
            inner = new Channel(child, layers.child());
        }
        tip =
                third == null
                        ? null
                        : new Channel(
                                pair.add(
                                        new GenericConstraintConfiguration(
                                                a,
                                                b,
                                                first,
                                                second,
                                                EnumSet.noneOf(ConstraintJointAxis.class))),
                                third);
    }

    private GenericConstraintHandle angular(NativePair pair, Joint joint, boolean constrain) {
        var locks = EnumSet.noneOf(ConstraintJointAxis.class);
        if (constrain)
            for (var axis : joint.locked()) if (axis.ordinal() >= 3) locks.add(Binding.axis(axis));
        return pair.add(new GenericConstraintConfiguration(a, b, first, second, locks));
    }

    private static Vector3d unit(Axis axis) {
        return new Vector3d().setComponent(axis.ordinal() - 3, 1);
    }

    void direction(Axis axis, Vector3d out) {
        scratch.set(first);
        if (axis != layers.parent()) scratch.rotateAxis(lastParent, u);
        if (tip != null && axis == tip.axis) scratch.rotateAxis(lastChild, v);
        scratch.transform(out);
    }

    void contacts(boolean enabled) {
        if (separateTravel) main.setContactsEnabled(enabled);
        if (child != null && child != main) child.setContactsEnabled(enabled);
        if (tip != null) tip.handle.setContactsEnabled(enabled);
    }

    void step(
            MotionBinding binding,
            Quaterniond relative,
            Quaterniond worldA,
            GuideController guide,
            MotorGains gains,
            double dt) {
        var joint = binding.source;
        boolean initial = outer.range == null;
        boolean movedA = false, movedB = false;
        if (frame != null) {
            if (initial || frame.dynamic() || guide != null && guide.changed()) {
                frame.update(
                        guide == null ? heldTangent : guide.tangent(),
                        guide == null ? heldAttitude : guide.attitude(),
                        relative,
                        worldA);
                var start = joint.a();
                var end = joint.b();
                scratch.set(start.qx(), start.qy(), start.qz(), start.qw()).mul(frame.first());
                movedA = initial || Math.abs(first.dot(scratch)) < 1 - 1e-13;
                if (movedA) first.set(scratch);
                scratch.set(end.qx(), end.qy(), end.qz(), end.qw()).mul(frame.second());
                movedB = initial || Math.abs(second.dot(scratch)) < 1 - 1e-13;
                if (movedB) second.set(scratch);
            }
            relative = frame.relative(relative);
        }
        if (three != null) three.read(relative);
        double parent = three == null ? reader.parentAngle(relative) : three.first(), tilt = 0;
        if (initial) {
            outer.range(layers.component(parent));
            followChild =
                    outer.range.width() < 2 * Math.PI
                            || joint.drives().containsKey(layers.parent());
        }
        if (movedA && main != child) {
            main.setFrame1(a, first);
            frames++;
        }
        double end = three == null ? 0 : three.last();
        boolean movedTip = three != null && changed(end, lastTip);
        if (child != null) {
            tilt = three == null ? reader.childAngle(relative) : three.middle();
            double bounded = outer.bound(parent);
            var band = layers.at(bounded);
            if (band == null)
                throw Diagnostic.state("main_angle", "Main axis angle is outside the band range");
            boolean change = false, switched = band != branch;
            if (switched) {
                change = inner.range(rangeFor(band, tilt));
                branch = band;
            }
            if (change || movedTip || movedB) {
                scratch.set(second);
                if (three != null) scratch.rotateAxis(-end, w);
                child.setFrame2(b, scratch.rotateAxis(-inner.center, v));
                frames++;
            }
            if (tip != null) {
                var part = band.nested() == null ? null : band.nested().at(inner.bound(tilt));
                boolean adjust = switched || part != lastPart;
                lastPart = part;
                if (adjust && tip.range(rangeFor(part, end)) || movedB) {
                    tip.handle.setFrame2(b, scratch.set(second).rotateAxis(-tip.center, w));
                    frames++;
                }
                if (movedA || changed(parent, lastParent) || changed(tilt, lastChild)) {
                    tip.handle.setFrame1(
                            a, scratch.set(first).rotateAxis(parent, u).rotateAxis(tilt, v));
                    frames++;
                }
                tip.drive(binding, gains, end, dt);
            }
            if (movedA || changed(parent, lastParent)) {
                child.setFrame1(a, scratch.set(first).rotateAxis(parent, u));
                lastParent = parent;
                frames++;
            }
            inner.drive(binding, gains, tilt, dt);
        }
        if (movedB && main != child || followChild && (changed(tilt, lastChild) || movedTip)) {
            scratch.set(second);
            if (three != null) scratch.rotateAxis(-end, w);
            if (v != null) scratch.rotateAxis(-tilt, v);
            main.setFrame2(b, scratch.rotateAxis(-outer.center, u));
            frames++;
        }
        lastChild = tilt;
        lastTip = end;
        outer.drive(binding, gains, parent, dt);
    }

    private static AngleArc rangeFor(RotationLayers.Band band, double angle) {
        if (band == null) return ZERO;
        if (band.nested() != null) return band.nested().component(angle);
        return band.allow() == null ? ZERO : band.allow();
    }

    private static boolean changed(double value, double previous) {
        return Double.isNaN(previous) || Math.abs(value - previous) > 1e-8;
    }

    private final class Channel {
        final GenericConstraintHandle handle;
        final Axis axis;
        AngleArc range;
        Joint.Range speedBounds;
        double center, half, reference = Double.NaN, last = Double.NaN, gain;
        Joint.Drive motor;

        Channel(GenericConstraintHandle handle, Axis axis) {
            this.handle = handle;
            this.axis = axis;
        }

        boolean range(AngleArc next) {
            if (next.equals(range)) return false;
            boolean write = range != null || !next.equals(AngleArc.FULL);
            range = next;
            half = next.width() / 2;
            center = next.center();
            speedBounds = half < Math.PI ? new Joint.Range(-half, half) : null;
            if (write) handle.setLimit(Binding.axis(axis), -half, half);
            reference = last = Double.NaN;
            return true;
        }

        double local(double angle) {
            return Math.clamp(AngleArc.wrap(angle - center), -half, half);
        }

        double bound(double angle) {
            return center + local(angle);
        }

        void drive(MotionBinding binding, MotorGains gains, double angle, double dt) {
            var drive = binding.drive(axis);
            if (drive == null) return;
            double target = local(drive.target());
            var command = binding.command(axis);
            if (drive.angularRate() != 0 || command != null && command.velocity()) {
                reference =
                        JointDrives.advance(
                                reference,
                                AngleArc.wrap(angle - center),
                                command == null ? drive.angularRate() : command.rate,
                                dt,
                                speedBounds);
                target = reference;
            } else reference = Double.NaN;
            double factor = gains.get(axis);
            if (target == last && motor == drive && gain == factor) return;
            handle.setMotor(
                    Binding.axis(axis),
                    target,
                    MotorGains.scale(drive.stiffness(), factor),
                    MotorGains.scale(drive.damping(), factor),
                    drive.cap() > 0,
                    drive.cap());
            last = target;
            gain = factor;
            motor = drive;
            writes++;
        }
    }
}
