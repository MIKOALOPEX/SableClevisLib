package com.mikoalopex.sableclevislib.internal;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.motion.LateralFrame;
import com.mikoalopex.sableclevislib.core.ConstraintSet.StepResult;
import com.mikoalopex.sableclevislib.core.NativePair;

import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;
import dev.ryanhcode.sable.api.physics.constraint.PhysicsConstraintHandle;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.Objects;

/** Axis and path policies. Each dynamic axis is written by its assigned controller. */
final class MotionBinding extends Binding {
    private final GenericConstraintHandle angular;
    private final JointBasis basis;
    private final LateralFrame lateral;
    private final HeldFrame heldFrame;
    private final Quaterniond worldA = new Quaterniond(), measured = new Quaterniond();

    /** A stopped follower keeps its distance but its transverse axes may still move. */
    private final class HeldFrame {
        private final Quaterniond tangent,
                attitude,
                last = new Quaterniond(),
                current = new Quaterniond(),
                scratch = new Quaterniond();
        private final Vector3d pivot, end;
        private final RailPath.Cursor sample;
        private boolean initialized;
        long writes;

        HeldFrame(Joint j) {
            sample = j.path().at(j.guide().held(), new RailPath.Cursor());
            tangent = GuideController.basis(new Vector3d(sample.tangent()));
            attitude = j.path().orientation(sample.distance()).conjugate();
            pivot = j.a().frame().transform(new Vector3d(sample.point())).add(j.a().point());
            end = j.b().point();
        }

        void install(Joint j) {
            if (initialized && !lateral.dynamic()) return;
            lateral.orient(sample, tangent, current);
            if (initialized && Math.abs(last.dot(current)) > 1 - 1e-13) return;
            var h = (GenericConstraintHandle) handle;
            var a = j.a();
            var b = j.b();
            h.setFrame1(pivot, scratch.set(a.qx(), a.qy(), a.qz(), a.qw()).mul(current));
            h.setFrame2(
                    end, scratch.set(b.qx(), b.qy(), b.qz(), b.qw()).mul(attitude).mul(current));
            last.set(current);
            initialized = true;
            writes += 2;
        }
    }

    private final AxisRig rig;
    private final RotationRig rotations;
    private Joint applied;
    private GuideController controller;
    private JointDrives rates;

    private void rate(Joint.Axis key, boolean enabled) {
        if (rates == null) {
            if (!enabled) return;
            rates = new JointDrives();
        }
        rates.set(key, enabled);
        if (!rates.linear() && !rates.angular()) rates = null;
    }

    @Override
    void applyOverride(Joint.Axis key) {
        var command = command(key);
        boolean velocity = command == null ? drive(key).angularRate() != 0 : command.velocity();
        if (key == Joint.Axis.TX && controller != null) {
            controller.overrideChanged(velocity);
            return;
        }
        if (rotations != null && source.layers().uses(key)) {
            measure(source);
            rotations.step(this, measured, worldA, controller, gains, 0);
            return;
        }
        rate(key, velocity);
        if (!velocity) super.applyOverride(key);
    }

    MotionBinding(
            ServerSubLevelContainer container, Joint joint, NativePair pair, double initialTravel) {
        super(pair, GuideController.effective(joint), joint);
        var freedoms = joint.freedoms();
        var config =
                JointBasis.separate(joint)
                        ? JointBasis.angular(joint)
                        : freedoms.rotates() ? AxisRig.angularConfiguration(joint) : null;
        angular = config == null ? null : pair.add(config);
        basis =
                JointBasis.custom(joint)
                        ? new JointBasis(joint, (GenericConstraintHandle) handle, angular)
                        : null;
        lateral = LateralFrame.forJoint(joint);
        heldFrame = lateral != null && joint.held() ? new HeldFrame(joint) : null;
        measure(joint);
        if (basis != null) basis.update(worldA, measured);
        if (heldFrame != null) heldFrame.install(joint);
        rig =
                freedoms.active()
                        ? new AxisRig(
                                joint,
                                (GenericConstraintHandle) handle,
                                angular,
                                measured,
                                worldA,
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
                        : new RotationRig(
                                pair,
                                angular == null ? (GenericConstraintHandle) handle : angular,
                                joint);
        if (rig != null && joint.held())
            rig.update(null, null, measured, worldA, heldFrame == null ? null : heldFrame.current);
        update(container, joint, initialTravel);
    }

    private void measure(Joint j) {
        var a = j.a();
        var b = j.b();
        worldA.set(a.qx(), a.qy(), a.qz(), a.qw());
        if (host != null) worldA.premul(host.logicalPose().orientation());
        measured.set(worldA).conjugate();
        if (follower != null) measured.mul(follower.logicalPose().orientation());
        measured.mul(b.qx(), b.qy(), b.qz(), b.qw()).normalize();
        if (lateral != null) lateral.pose(worldA, measured);
    }

    @Override
    PhysicsConstraintHandle motorHandle(Joint.Axis key) {
        return angular != null && key.ordinal() >= 3 ? angular : handle;
    }

    @Override
    public double continuation(Joint next) {
        if (source == null
                || next.path() == null
                || next.entering()
                || next.held()
                || !source.a().equals(next.a())
                || !source.b().equals(next.b())
                || !next.path().sameCenterline(source.path())) return Double.NaN;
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
        if (!source.movementFrame().equals(next.movementFrame())
                || !source.rotationFrame().equals(next.rotationFrame())) return false;
        if ((basis != null) != JointBasis.custom(next)) return false;
        if (basis != null
                && (!source.drives().keySet().equals(next.drives().keySet())
                        || !source.limits().keySet().equals(next.limits().keySet()))) return false;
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
        boolean overridden = resetOverrides();
        if (overridden) {
            rates = null;
            if (controller != null) controller.resetCommand();
        }
        if (!overridden && releaseDistanceOnly(request)) {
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
        rate(Joint.Axis.RX, rotations == null && motor != null && motor.angularRate() != 0);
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
                            },
                            lateral);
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
            applyLimits((GenericConstraintHandle) handle, angular, next, applied);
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
            controller.startAt(measured);
        }
        if (rotations != null || controlled()) step(container, 0);
        if (gains != MotorGains.RAW || previousGains != MotorGains.RAW) {
            refreshGains(true);
            if (controller != null || rates != null || rotations != null) step(container, 0);
        } else applyMotors(wasControlled || overridden ? null : previous);
        pair.wake();
    }

    private void applyMotors(Joint previous) {
        applied.drives()
                .forEach(
                        (key, declared) -> {
                            if (rotations != null && applied.layers().uses(key)) return;
                            var override = command(key);
                            var drive = override == null ? declared : override.drive;
                            if (rates != null && rates.has(key)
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
                        rotations,
                        basis)
                && !initial) return;
        applyMotors(null);
        if (rig != null) rig.retune(gains);
        if (controller != null) controller.retune(gains.get(Joint.Axis.TX));
    }

    private boolean monitorHold() {
        return source.held() && source.path() != null && source.guide().releaseDistance() > 0;
    }

    public boolean controlled() {
        return basis != null && basis.dynamic()
                || heldFrame != null && lateral.dynamic()
                || rates != null
                || rotations != null && rotations.dynamic(this)
                || gains != MotorGains.RAW
                || controller != null
                || monitorHold()
                || rig != null && (rig.driven() || rig.dynamicFrame());
    }

    public StepResult step(ServerSubLevelContainer container, double dt) {
        if (rotations != null
                || rates != null && rates.angular()
                || basis != null && basis.dynamic()
                || lateral != null && lateral.dynamic()
                || rig != null && (rig.dynamicFrame() || rig.angularSpeed())) measure(source);
        if (basis != null && basis.dynamic()) basis.update(worldA, measured);
        if (heldFrame != null) heldFrame.install(source);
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
        var local =
                controller == null && (rates == null || !rates.linear()) ? null : local(applied);
        if (basis != null && local != null) basis.project(local);
        if (rates != null && rates.linear()) rates.move(this, local, dt);
        StepResult result =
                controller == null
                        ? StepResult.CONTINUE
                        : controller.step(
                                applied,
                                (GenericConstraintHandle) handle,
                                dt,
                                local,
                                command(Joint.Axis.TX));
        if (result == StepResult.RELEASE) return result;
        if (rig != null) {
            if (rig.dynamicFrame()
                    || controller != null && controller.changed()
                    || heldFrame != null && lateral.dynamic())
                rig.update(
                        controller == null ? null : controller.tangent(),
                        controller == null ? null : controller.attitude(),
                        measured,
                        worldA,
                        controller != null
                                ? controller.travelFrame()
                                : heldFrame == null ? null : heldFrame.current);
            if (rig.driven()) {
                if (local == null && rig.linearSpeed()) local = local(source);
                rig.drive(measured, dt, local, source.held() ? source.guide().held() : position());
            }
        }
        if (rotations != null) rotations.step(this, measured, worldA, controller, gains, dt);
        if (rates != null && rates.angular()) {
            if (source.path() != null && controller != null)
                measured.mul(relative.set(controller.attitude()).conjugate());
            if (source.path() != null && controller == null) measure(applied);
            rates.spin(
                    this,
                    measured,
                    basis != null
                            ? basis.angular()
                            : controller != null && source.path() != null
                                    ? controller.tangent()
                                    : null,
                    dt);
        }
        return result;
    }

    public double position() {
        return controller == null ? Double.NaN : controller.position();
    }

    public long frames() {
        return (basis == null ? 0 : basis.writes)
                + (heldFrame == null ? 0 : heldFrame.writes)
                + (controller == null ? 0 : controller.frameChanges())
                + (rig == null ? 0 : rig.frames())
                + (rotations == null ? 0 : rotations.frames);
    }

    public long transitions() {
        return controller == null ? 0 : controller.transitions();
    }

    public long motors() {
        return staticWrites
                + (controller == null ? 0 : controller.motorChanges())
                + (rig == null ? 0 : rig.writes())
                + (rotations == null ? 0 : rotations.writes);
    }
}
