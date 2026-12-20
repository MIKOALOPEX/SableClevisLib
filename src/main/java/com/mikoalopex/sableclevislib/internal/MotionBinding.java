package com.mikoalopex.sableclevislib.internal;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.core.ConstraintSet.StepResult;
import com.mikoalopex.sableclevislib.core.NativePair;

import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;

import org.joml.Quaterniond;

import java.util.Objects;

/** Axis and path policies. Each dynamic axis is written by its assigned controller. */
final class MotionBinding extends Binding {
    private final GenericConstraintHandle angular;
    private final AxisRig rig;
    private final RotationRig rotations;
    private Joint applied;
    private GuideController controller;
    private JointDrives spin;

    MotionBinding(
            ServerSubLevelContainer container, Joint joint, NativePair pair, double initialTravel) {
        super(pair, GuideController.effective(joint), joint);
        var freedoms = joint.freedoms();
        var config = freedoms.rotates() ? AxisRig.angularConfiguration(joint) : null;
        angular = config == null ? null : pair.add(config);
        rig =
                freedoms.active()
                        ? new AxisRig(
                                joint,
                                (GenericConstraintHandle) handle,
                                angular,
                                new Quaterniond(relativeFrame(joint)),
                                () ->
                                        Double.isFinite(initialTravel)
                                                ? initialTravel
                                                : joint.path()
                                                        .project(local(joint), Double.NaN)
                                                        .distance())
                        : null;
        rotations =
                joint.layers() == null
                        ? null
                        : new RotationRig(pair, (GenericConstraintHandle) handle, joint);
        update(container, joint, initialTravel);
    }

    private Quaterniond relativeFrame() {
        return relativeFrame(source);
    }

    private Quaterniond relativeFrame(Joint j) {
        var a = j.a();
        var b = j.b();
        relative.set(a.qx(), a.qy(), a.qz(), a.qw());
        if (host != null) relative.premul(host.logicalPose().orientation());
        relative.conjugate();
        if (follower != null) relative.mul(follower.logicalPose().orientation());
        return relative.mul(b.qx(), b.qy(), b.qz(), b.qw()).normalize();
    }

    @Override
    public double continuation(Joint next) {
        if (source == null
                || next.path() == null
                || next.entering()
                || next.held()
                || !source.a().equals(next.a())
                || !source.b().equals(next.b())
                || !next.path().equals(source.path())) return Double.NaN;
        return source.held() ? source.guide().held() : position();
    }

    private boolean releaseDistanceOnly(Joint next) {
        return source != null
                && source.path() != null
                && next.path() != null
                && source.guide().releaseDistance() != next.guide().releaseDistance()
                && source.releaseDistance(next.guide().releaseDistance()).equals(next);
    }

    public boolean reusable(Joint next) {
        if (!valid()) return false;
        if (!Objects.equals(source.layers(), next.layers())) return false;
        if (rotations != null && !source.drives().keySet().equals(next.drives().keySet()))
            return false;
        if (releaseDistanceOnly(next)) return true;
        if ((source.entering() || next.entering())
                && !Objects.equals(
                        source.guide() == null ? null : source.guide().entry(),
                        next.guide() == null ? null : next.guide().entry())) return false;
        return !source.held()
                && !next.held()
                && source.kind() == next.kind()
                && source.a().equals(next.a())
                && source.b().equals(next.b())
                && source.locked().equals(next.locked())
                && Objects.equals(source.path(), next.path())
                && next.limits().keySet().containsAll(source.limits().keySet())
                && next.drives().keySet().containsAll(source.drives().keySet());
    }

    public void update(ServerSubLevelContainer container, Joint request) {
        update(container, request, Double.NaN);
    }

    private void update(ServerSubLevelContainer container, Joint request, double initialTravel) {
        if (request.equals(source)) return;
        if (releaseDistanceOnly(request)) {
            // Preserve the motor reference, load scaling and sleep state on a policy-only edit.
            source = request;
            if (!source.held()) applied = applied.releaseDistance(source.guide().releaseDistance());
            return;
        }
        Joint next = GuideController.effective(request);
        var previousGains = gains;
        gains = MotorGains.forJoint(request);
        nextSample = 0.25;
        var motor = next.drives().get(Joint.Axis.RX);
        if (rotations != null || motor == null || motor.angularRate() == 0) spin = null;
        else if (spin == null
                || applied == null
                || !motor.equals(applied.drives().get(Joint.Axis.RX))) spin = new JointDrives();
        boolean wasControlled = controller != null;
        if (next.guide() == null
                || (next.path() == null && !next.drives().containsKey(Joint.Axis.TX)))
            controller = null;
        else if (controller == null)
            controller =
                    new GuideController(
                            point -> {
                                if (source.a().isGround()) return !container.inBounds(point);
                                return host != null && host.getPlot().contains(point);
                            });
        else if (source == null
                || !Objects.equals(source.guide(), request.guide())
                || !source.drives().equals(request.drives())) controller.resetCommand();
        if (applied == null || next.contacts() != applied.contacts()) {
            handle.setContactsEnabled(next.contacts());
            if (angular != null) angular.setContactsEnabled(next.contacts());
            if (rotations != null) rotations.contacts(next.contacts());
        }
        if (!next.limits().isEmpty()
                && (applied == null || !next.limits().equals(applied.limits())))
            applyLimits((GenericConstraintHandle) handle, next, applied);
        Joint previous = applied;
        applied = next;
        boolean initial = source == null;
        source = request;
        if (initial && controller != null && Double.isFinite(initialTravel))
            controller.resumeAt(initialTravel);
        if (initial
                && controller != null
                && request.path() != null
                && rotations == null
                && request.locked().contains(Joint.Axis.RX)
                && !request.freedoms().rotates()) {
            controller.startAt(new Quaterniond(relativeFrame()));
        }
        if (rotations != null || controlled()) step(container, 0);
        if (gains != MotorGains.RAW || previousGains != MotorGains.RAW) {
            refreshGains(true);
            if (controller != null || spin != null || rotations != null) step(container, 0);
        } else applyMotors(wasControlled ? null : previous);
        pair.wake();
    }

    private void applyMotors(Joint previous) {
        applied.drives()
                .forEach(
                        (key, drive) -> {
                            if (rotations != null && applied.layers().uses(key)) return;
                            if (drive.angularRate() != 0
                                    || (controller != null && key == Joint.Axis.TX)) return;
                            if (previous != null && drive.equals(previous.drives().get(key)))
                                return;
                            motor(key, drive);
                        });
    }

    private void refreshGains(boolean initial) {
        if (!gains.sample(
                        source,
                        host,
                        follower,
                        controller == null ? null : controller.tangent(),
                        rig,
                        rotations)
                && !initial) return;
        applyMotors(null);
        if (rig != null) rig.retune(gains);
        if (controller != null) controller.retune(gains.get(Joint.Axis.TX));
        if (spin != null) spin.retune(gains.get(Joint.Axis.RX));
    }

    private boolean monitorHold() {
        return source.held() && source.path() != null && source.guide().releaseDistance() > 0;
    }

    public boolean controlled() {
        return rotations != null && rotations.dynamic(source)
                || gains != MotorGains.RAW
                || controller != null
                || spin != null
                || monitorHold()
                || rig != null && (rig.driven() || rig.followsB());
    }

    public StepResult step(ServerSubLevelContainer container, double dt) {
        if (gains != MotorGains.RAW && (nextSample -= dt) <= 0) {
            nextSample = 0.25;
            refreshGains(false);
        }
        if (monitorHold()) {
            // The native locked joint has no guide. Measure against the original path.
            var local = local(source);
            double held = source.guide().held();
            double error = local.distance(source.path().at(held).point());
            if (GuideController.beyondLimit(source.guide(), local, held, error))
                return StepResult.RELEASE;
        }
        var local = controller == null ? null : local(applied);
        StepResult result =
                controller == null
                        ? StepResult.CONTINUE
                        : controller.step(applied, (GenericConstraintHandle) handle, dt, local);
        if (result == StepResult.RELEASE) return result;
        if (rig != null) {
            if (rig.followsB() || controller != null && controller.changed())
                rig.update(
                        controller == null ? null : controller.tangent(),
                        controller == null ? null : controller.attitude(),
                        rig.followsB() ? relativeFrame() : null);
            if (rig.driven()) {
                if (local == null && rig.linearSpeed()) local = local(source);
                rig.drive(
                        rig.angularSpeed() ? relativeFrame() : null,
                        dt,
                        local,
                        source.held() ? source.guide().held() : position());
            }
        }
        if (rotations != null) rotations.step(source, relativeFrame(), controller, gains, dt);
        if (spin != null) spin.spin(applied, handle, container, position(), dt);
        return result;
    }

    public double position() {
        return controller == null ? Double.NaN : controller.position();
    }

    public long frames() {
        return (controller == null ? 0 : controller.frameChanges())
                + (rig == null ? 0 : rig.frames())
                + (rotations == null ? 0 : rotations.frames);
    }

    public long transitions() {
        return controller == null ? 0 : controller.transitions();
    }

    public long motors() {
        return staticWrites
                + (controller == null ? 0 : controller.motorChanges())
                + (spin == null ? 0 : spin.writes())
                + (rig == null ? 0 : rig.writes())
                + (rotations == null ? 0 : rotations.writes);
    }
}
