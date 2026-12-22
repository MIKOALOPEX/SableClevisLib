package com.mikoalopex.sableclevislib.internal;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.TX;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.JointMotion;
import com.mikoalopex.sableclevislib.api.JointOptions;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.motion.LateralFrame;
import com.mikoalopex.sableclevislib.api.motion.PathTracker;
import com.mikoalopex.sableclevislib.core.ConstraintSet.StepResult;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import dev.ryanhcode.sable.api.physics.constraint.ConstraintJointAxis;
import dev.ryanhcode.sable.api.physics.constraint.GenericConstraintHandle;

import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.EnumSet;
import java.util.function.Predicate;

/** Per-follower state only. No substep creates or destroys a constraint. */
final class GuideController {
    private static final ConstraintJointAxis X = ConstraintJointAxis.LINEAR_X;
    private double previous = Double.NaN, command = Double.NaN, settled;
    private double lastFrame = Double.NaN, lastTarget = Double.NaN;
    private long frameChanges, motorChanges;
    private final Predicate<Vector3d> validOrigin;
    private PathTracker tracker;
    private final LateralFrame lateral;
    private final Quaterniond transverse = new Quaterniond(), candidate = new Quaterniond();

    Quaterniond travelFrame() {
        return lateral == null ? tangent : transverse;
    }

    private boolean orientLateral(boolean moved) {
        if (lateral == null) return false;
        if (!moved && !lateral.dynamic()) return false;
        lateral.orient(sample, tangent, candidate);
        if (!moved && Math.abs(candidate.dot(transverse)) > 1 - 1e-13) return false;
        transverse.set(candidate);
        return true;
    }

    private RailPath.Cursor sample;
    private final Quaterniond tangent = new Quaterniond(),
            targetFrame = new Quaterniond(),
            attitude = new Quaterniond();
    private final Quaterniond first = new Quaterniond(),
            second = new Quaterniond(),
            inverse = new Quaterniond();
    private final Vector3d origin = new Vector3d(), anchor = new Vector3d();
    private boolean initialized;
    private final Vector3d offset = new Vector3d();
    private boolean joining;

    private void beginJoin(Joint joint, Vector3d local) {
        var settings = joint.path().settings();
        if (settings.rejoinRate() == 0 || tracker.deviation() < 1e-7) return;
        offset.set(local).sub(sample.point());
        travelFrame().transformInverse(offset);
        for (var item : settings.freedoms().items()) {
            if (item.enabled() && !item.angular()) offset.setComponent(item.axis().ordinal(), 0);
        }
        travelFrame().transform(offset);
        joining = offset.lengthSquared() > 1e-14;
    }

    private void advanceJoin(Joint joint, Vector3d local, double dt) {
        double remaining = offset.length();
        // Do not pull an externally repositioned follower back toward its old offset.
        if (tracker.deviation() < remaining) {
            joining = false;
            offset.zero();
            beginJoin(joint, local);
            remaining = offset.length();
        }
        double step = dt * joint.path().settings().rejoinRate();
        if (!joining || step >= remaining) {
            offset.zero();
            joining = false;
        } else offset.mul(1 - step / remaining);
    }

    private boolean converging, changed;
    private long transitions;

    void resumeAt(double s) {
        previous = s;
    }

    void startAt(Quaterniond relative) {
        attitude.set(relative);
        initialized = true;
    }

    Quaterniond tangent() {
        return tangent;
    }

    Quaterniond attitude() {
        return attitude;
    }

    boolean changed() {
        return changed;
    }

    long transitions() {
        return transitions;
    }

    private void orient(RailPath path, double dt) {
        var target = path.orientation(sample, targetFrame);
        double rate = path.settings().slewRate();
        converging = false;
        if (initialized
                && rate > 0
                && (!path.attitudes().isEmpty() || Math.abs(attitude.w) < 1 - 1e-12)) {
            double dot = Math.abs(attitude.dot(target));
            double max = rate * dt;
            if (dot < 1 - 1e-12 && max < Math.PI && dot < Math.cos(.5 * max)) {
                attitude.slerp(target, max / (2 * Math.acos(dot))).normalize();
                converging = true;
                transitions++;
                return;
            }
        }
        initialized = true;
        attitude.set(target);
    }

    GuideController(Predicate<Vector3d> validOrigin, LateralFrame lateral) {
        this.lateral = lateral;
        this.validOrigin = validOrigin;
    }

    static Joint effective(Joint joint) {
        if (!joint.held()) return joint;
        double s = joint.guide().held();
        var offset = joint.path() == null ? new Vector3d(s, 0, 0) : joint.path().at(s).point();
        var a = joint.a();
        var p = a.frame().transform(offset).add(a.point());
        var q = joint.path() == null ? new Quaterniond() : basis(joint.path().at(s).tangent());
        var ar = a.frame().mul(q);
        var shifted = new Anchor(a.dimension(), a.body(), p.x, p.y, p.z, ar.x, ar.y, ar.z, ar.w);
        var b = joint.b();
        var br =
                b.frame()
                        .mul(
                                joint.path() == null
                                        ? new Quaterniond()
                                        : joint.path().orientation(s).invert())
                        .mul(q);
        var end = new Anchor(b.dimension(), b.body(), b.x(), b.y(), b.z(), br.x, br.y, br.z, br.w);
        var locks = EnumSet.copyOf(joint.locked());
        locks.add(TX);
        var plain =
                new Joint(
                        joint.kind(),
                        shifted,
                        end,
                        new JointMotion(
                                joint.locked(),
                                joint.limits(),
                                joint.drives(),
                                null,
                                joint.layers()),
                        new JointOptions(joint.contacts(), joint.load(), null, null));
        return plain.release(TX).unlimited(TX).locks(locks);
    }

    static Quaterniond basis(Vector3d tangent) {
        return new Quaterniond().rotationTo(new Vector3d(1, 0, 0), tangent);
    }

    double position() {
        return previous;
    }

    long frameChanges() {
        return frameChanges;
    }

    long motorChanges() {
        return motorChanges;
    }

    private double gain = 1;

    void retune(double scale) {
        if (scale != gain) lastTarget = Double.NaN;
        gain = scale;
    }

    private boolean overridingSpeed;

    void overrideChanged(boolean velocity) {
        if (!velocity || !overridingSpeed) command = Double.NaN;
        overridingSpeed = velocity;
        lastTarget = Double.NaN;
        settled = 0;
    }

    void resetCommand() {
        overridingSpeed = false;
        command = lastTarget = Double.NaN;
        settled = 0;
    }

    private static double bound(Joint joint, double value) {
        if (joint.path() != null) return joint.path().normalize(value);
        var range = joint.limits().get(TX);
        return range == null ? value : Math.clamp(value, range.min(), range.max());
    }

    private static double delta(RailPath path, double goal, double measured) {
        return path == null ? goal - measured : path.delta(goal, measured);
    }

    // A local search can miss the nearest span after fast travel. Confirm before releasing.
    static boolean beyondLimit(Joint.Guide guide, Vector3d local, double hint, double localError) {
        double limit = guide.releaseDistance();
        if (limit == 0 || localError <= limit) return false;
        double error =
                Double.isNaN(hint) ? localError : guide.path().project(local, Double.NaN).error();
        return error > limit;
    }

    /**
     * Move the attachment frame from the actual pivot to the selected route coordinate. The
     * temporary longitudinal limit disappears with this binding on completion.
     */
    private StepResult enter(
            Joint joint, GenericConstraintHandle handle, double dt, Vector3d local) {
        var path = joint.path();
        double s = joint.guide().entry();
        boolean initial = Double.isNaN(lastFrame);
        if (initial) {
            sample = path.at(s, new RailPath.Cursor());
            var dir = sample.tangent();
            tangent.rotationTo(1, 0, 0, dir.x(), dir.y(), dir.z());
            offset.set(local).sub(sample.point());
            handle.setLimit(X, 0, 0);
            previous = lastFrame = s;
        }
        if (joint.guide().releaseDistance() > 0
                && path.project(local, Double.NaN).error() > joint.guide().releaseDistance())
            return StepResult.RELEASE;
        double length = offset.length(), rate = path.settings().rejoinRate();
        if (rate == 0 || length <= rate * dt) offset.zero();
        else if (length > 0) offset.mul(1 - rate * dt / length);
        boolean turned = orientLateral(initial);
        if (initial || length > 0 || converging || turned) {
            orient(path, dt);
            var a = joint.a();
            var b = joint.b();
            origin.set(sample.point()).add(offset);
            first.set(a.qx(), a.qy(), a.qz(), a.qw()).transform(origin).add(a.x(), a.y(), a.z());
            if (!validOrigin.test(origin))
                throw Diagnostic.invalid(
                        "entry_bounds", "Entry point is outside the host's coordinate range");
            handle.setFrame1(origin, first.mul(travelFrame()));
            second.set(b.qx(), b.qy(), b.qz(), b.qw())
                    .mul(inverse.set(attitude).conjugate())
                    .mul(travelFrame());
            handle.setFrame2(anchor.set(b.x(), b.y(), b.z()), second);
            changed = true;
            frameChanges++;
            transitions++;
        }
        if (offset.lengthSquared() > 0 || converging || dt <= 0) return StepResult.CONTINUE;
        inverse.set(travelFrame()).transformInverse(origin.set(local).sub(sample.point()));
        for (var item : joint.freedoms().items())
            if (item.enabled() && !item.angular()) origin.setComponent(item.axis().ordinal(), 0);
        return origin.lengthSquared() <= 0.0025 ? StepResult.APPLY : StepResult.CONTINUE;
    }

    StepResult step(
            Joint joint,
            GenericConstraintHandle handle,
            double dt,
            Vector3d local,
            Binding.Command override) {
        changed = false;
        if (joint.entering()) return enter(joint, handle, dt, local);
        var guide = joint.guide();
        var path = guide.path();
        double s = local.x;
        if (path != null) {
            if (tracker == null) tracker = new PathTracker(path, lateral);
            sample = tracker.update(local, previous);
            s = sample.distance();
            if (beyondLimit(guide, local, s, tracker.deviation())) return StepResult.RELEASE;
            boolean moved =
                    joining || Double.isNaN(lastFrame) || Math.abs(path.delta(s, lastFrame)) > 1e-6;
            if (moved) {
                var dir = sample.tangent();
                tangent.rotationTo(1, 0, 0, dir.x(), dir.y(), dir.z());
            }
            boolean turned = orientLateral(moved);
            if (moved || converging || turned) {
                var a = joint.a();
                var b = joint.b();
                if (Double.isNaN(lastFrame)) beginJoin(joint, local);
                if (joining) advanceJoin(joint, local, dt);
                orient(path, dt);
                origin.set(sample.point()).add(offset);
                first.set(a.qx(), a.qy(), a.qz(), a.qw())
                        .transform(origin)
                        .add(a.x(), a.y(), a.z());
                if (!validOrigin.test(origin))
                    throw Diagnostic.invalid(
                            "host_bounds", "Path origin outside host coordinate space");
                // B follows the compiled attitude while X stays aligned to the travel tangent.
                if (moved || turned) {
                    handle.setFrame1(origin, first.mul(travelFrame()));
                    if (!path.closed()) handle.setLimit(X, -s, path.length() - s);
                }
                second.set(b.qx(), b.qy(), b.qz(), b.qw())
                        .mul(inverse.set(attitude).conjugate())
                        .mul(travelFrame());
                handle.setFrame2(anchor.set(b.x(), b.y(), b.z()), second);
                changed = true;
                lastFrame = s;
                frameChanges++;
            }
        }
        var motor = override == null ? joint.drives().get(TX) : override.drive;
        double rate = override == null ? guide.rate() : override.rate;
        double speed =
                dt > 0 && Double.isFinite(previous)
                        ? delta(path, s, previous) / dt
                        : Double.POSITIVE_INFINITY;
        previous = s;
        if (motor == null) return StepResult.CONTINUE;
        boolean approachingStop = true;
        if (override == null ? rate != 0 : override.velocity()) {
            if (!Double.isFinite(command)) command = s;
            double lead = delta(path, command, s) + rate * dt;
            // Limit accumulated error when a follower is blocked by an external load.
            command = bound(joint, s + Math.clamp(lead, -1, 1));
            approachingStop =
                    (path == null || !path.closed())
                            && bound(joint, command + Math.signum(rate)) == command;
        } else {
            command = bound(joint, motor.target());
        }
        double error = delta(path, command, s);
        double target = path == null ? command : error;
        if (target != lastTarget) {
            handle.setMotor(
                    X,
                    target,
                    MotorGains.scale(motor.stiffness(), gain),
                    MotorGains.scale(motor.damping(), gain),
                    motor.cap() > 0,
                    motor.cap());
            lastTarget = target;
            motorChanges++;
        }
        if (!joining
                && !converging
                && override == null
                && guide.autoLock()
                && approachingStop
                && motor.stiffness() > 0
                && Math.abs(error) <= 0.02
                && Math.abs(speed) <= 0.05) settled += dt;
        else settled = 0;
        return settled >= 0.2 ? StepResult.APPLY : StepResult.CONTINUE;
    }
}
