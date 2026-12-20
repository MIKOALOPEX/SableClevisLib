package com.mikoalopex.sableclevislib.internal;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.TX;

import com.mikoalopex.sableclevislib.api.Attraction;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.core.ConstraintSet.StepResult;
import com.mikoalopex.sableclevislib.core.NativePair;

import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;

/** Follow the line between the attachments. One limit or one position motor owns linear X. */
final class RadialBinding extends Binding {
    private final RadialFrame frame;
    private final FaceAlignment faces;
    private final boolean pull;
    private final GenericConstraintHandle linear;

    RadialBinding(
            ServerSubLevelContainer container, Joint joint, NativePair pair, Attraction pull) {
        super(pair, joint, joint);
        linear = (GenericConstraintHandle) handle;
        frame = new RadialFrame(joint.a());
        this.pull = pull != null;
        faces =
                pull != null && pull.mode() != Attraction.Mode.POINT
                        ? new FaceAlignment(pair, joint, pull)
                        : null;
        update(container, joint);
    }

    // Allow the points to cross when there is no minimum separation.
    static double lower(Joint.Range range) {
        return range.min() == 0 ? -range.max() : range.min();
    }

    @Override
    public boolean reusable(Joint next) {
        return source.kind() == next.kind()
                && source.a().equals(next.a())
                && source.b().equals(next.b())
                && valid();
    }

    @Override
    public void update(ServerSubLevelContainer container, Joint next) {
        if (next.equals(source)) return;
        Joint previous = source;
        source = next;
        if (previous == null || next.contacts() != previous.contacts())
            handle.setContactsEnabled(next.contacts());
        frame.update(linear, local(next));
        if (next.kind() == Joint.Kind.DISTANCE) {
            applyLimits(linear, next, previous);
            pair.wake();
            return;
        }
        var oldGains = gains;
        gains = MotorGains.forJoint(next);
        nextSample = 0.25;
        var drive = next.drives().get(TX);
        // A pull must damp sideways motion as well, otherwise the endpoints can orbit indefinitely.
        if (pull
                && (previous == null
                        || drive.target() == 0 && previous.drives().get(TX).target() != 0)) {
            var transverse =
                    new Joint.Drive(
                            0,
                            drive.target() == 0 ? drive.stiffness() : 0,
                            drive.damping(),
                            drive.cap());
            motor(Joint.Axis.TY, transverse);
            motor(Joint.Axis.TZ, transverse);
        }
        if (gains != MotorGains.RAW || oldGains != MotorGains.RAW) {
            gains.sample(next, host, follower, null, null);
            motor(TX, drive);
        } else if (previous == null || !drive.equals(previous.drives().get(TX))) motor(TX, drive);
        pair.wake();
    }

    @Override
    public StepResult step(ServerSubLevelContainer container, double dt) {
        if (faces != null) faces.step(dt);
        if (!pull || source.drives().get(TX).target() > 0) frame.update(linear, local(source));
        if (gains != MotorGains.RAW && (nextSample -= dt) <= 0) {
            nextSample = 0.25;
            if (gains.sample(source, host, follower, null, null))
                motor(TX, source.drives().get(TX));
        }
        return StepResult.CONTINUE;
    }

    @Override
    public boolean controlled() {
        return true;
    }

    @Override
    public double position() {
        return Double.NaN;
    }

    @Override
    public long frames() {
        return frame.writes() + (faces == null ? 0 : faces.writes());
    }

    @Override
    public long motors() {
        return staticWrites;
    }
}
