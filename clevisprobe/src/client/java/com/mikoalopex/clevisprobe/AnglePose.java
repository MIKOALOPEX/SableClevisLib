package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.RotationLayers;
import com.mikoalopex.sableclevislib.api.motion.AxisFrame;
import com.mikoalopex.sableclevislib.api.motion.RotationFrame;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;

/** The dial readout and world rings share one rotation reference. */
final class AnglePose {
    final Axis parent, child, third;
    private final RotationLayers.Reader reader;
    private final RotationLayers.ThreeAngles three;
    private final Quaterniond first = new Quaterniond(),
            measured = new Quaterniond(),
            tangent = new Quaterniond(),
            linked = new Quaterniond();
    private static final Quaterniond IDENTITY = new Quaterniond();
    private RotationFrame frame;
    private AxisFrame axes;
    private Anchor anchorA, anchorB;
    private double p, c, t;

    AnglePose(Axis parent, Axis child, Axis third) {
        this.parent = parent;
        this.child = child;
        this.third = third;
        reader = new RotationLayers.Reader(parent, child);
        three = third == null ? null : new RotationLayers.ThreeAngles(parent, child, third);
    }

    void read(Joint j, Quaterniondc a, Quaterniondc b, RailPath path, RailPath.Sample sample) {
        first.set(a);
        var q = measured.set(a).conjugate().mul(b).normalize();
        var next = j.rotationFrame();
        if (frame == null
                || !next.equals(axes)
                || !j.a().equals(anchorA)
                || !j.b().equals(anchorB)) {
            frame = new RotationFrame(j.a(), j.b(), next);
            axes = next;
            anchorA = j.a();
            anchorB = j.b();
        }
        Quaterniondc localTangent = IDENTITY, localLinked = IDENTITY;
        if (path != null && sample != null) {
            var v = sample.tangent();
            localTangent = tangent.rotationTo(1, 0, 0, v.x, v.y, v.z);
            localLinked = linked.set(path.orientation(sample.distance()));
        }
        frame.update(localTangent, localLinked, q, first);
        first.mul(frame.first());
        q = frame.relative(q);
        if (three != null) {
            three.read(q);
            p = three.first();
            c = three.middle();
            t = three.last();
        } else {
            p = reader.parentAngle(q);
            c = reader.childAngle(q);
        }
    }

    double angle(Axis axis) {
        return axis == parent ? p : axis == child ? c : t;
    }

    private static void turn(Quaterniond q, Axis axis, double radians) {
        switch (axis) {
            case RX -> q.rotateX(radians);
            case RY -> q.rotateY(radians);
            case RZ -> q.rotateZ(radians);
            default -> throw Text.invalid("sableclevistest.angle_pose.select_a_rotation_axis");
        }
    }

    Quaterniond circle(Axis axis) {
        var q = new Quaterniond(first);
        if (axis != parent) turn(q, parent, p);
        if (axis == third) turn(q, child, c);
        if (axis == Axis.RY) q.rotateZ(Math.PI / 2);
        if (axis == Axis.RZ) q.rotateY(-Math.PI / 2);
        return q;
    }
}
