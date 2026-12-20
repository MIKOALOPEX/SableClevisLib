package com.mikoalopex.clevisprobe;

import com.mikoalopex.clevisprobe.ProbeClient.Hover;
import com.mikoalopex.clevisprobe.ProbeClient.Pose;
import com.mikoalopex.sableclevislib.api.AngleArc;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mojang.blaze3d.vertex.VertexConsumer;

import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;
import org.joml.Vector3d;

/** Draws one world-overlay pass into a shared vertex buffer using reusable scratch geometry. */
final class ProbeLineBatch {
    static final int PENDING = 0xFFFFC100,
            A = 0xFF55FF55,
            B = A,
            HANDLE = 0xFFFFAA00,
            LINK = 0xFFFFFFFF,
            TRACK = A,
            TRAIL = 0xFFCCCCCC,
            TARGET = TRACK;
    private static final double HALF = 1.0 / 32;

    private final Matrix4f matrix;
    private final VertexConsumer out;
    private final Vec3 eye;
    final float partial;
    // Only the render thread emits geometry. Every stroke overwrites the scratch vectors.
    private static final Vector3d SIDE = new Vector3d(),
            UP = new Vector3d(),
            DIRECTION = new Vector3d();
    private static final Vector3d[] CORNERS = new Vector3d[8];

    static {
        for (int i = 0; i < CORNERS.length; i++) CORNERS[i] = new Vector3d();
    }

    final boolean points = DisplayOptions.POINTS.get(),
            links = DisplayOptions.LINKS.get(),
            track = DisplayOptions.TRACK.get(),
            axis = DisplayOptions.AXIS.get(),
            target = DisplayOptions.TARGET.get();
    final boolean occluded;

    ProbeLineBatch(RenderLevelStageEvent event, VertexConsumer out, boolean occluded) {
        this.out = out;
        this.occluded = occluded;
        matrix = event.getPoseStack().last().pose();
        eye = event.getCamera().getPosition();
        partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
    }

    void stroke(Vector3d p, Vector3d q, int color) {
        stroke(p, q, color, color == LINK ? HALF * .5 : HALF);
    }

    void stroke(Vector3d p, Vector3d q, int color, double halfWidth) {
        if (!basis(DIRECTION.set(q).sub(p), SIDE, UP)) return;
        SIDE.mul(halfWidth / HALF);
        UP.mul(halfWidth / HALF);
        double cap = Math.min(.009, halfWidth);
        if (occluded) color = (color & 0xFFFFFF) | 0x59000000;
        for (int i = 0; i < 8; i++) {
            int k = i & 3;
            CORNERS[i]
                    .set(i < 4 ? p : q)
                    .sub(eye.x, eye.y, eye.z)
                    .fma(i < 4 ? -cap : cap, DIRECTION)
                    .fma(k == 1 || k == 2 ? 1 : -1, SIDE)
                    .fma(k < 2 ? -1 : 1, UP);
        }
        // Reject back faces before emitting vertices. Corners are camera-relative.
        int visible = visibleFaces(CORNERS, SIDE, UP, DIRECTION);
        if ((visible & 1) != 0) face(0, 1, 5, 4, color);
        if ((visible & 2) != 0) face(1, 2, 6, 5, color);
        if ((visible & 4) != 0) face(2, 3, 7, 6, color);
        if ((visible & 8) != 0) face(3, 0, 4, 7, color);
        if ((visible & 16) != 0) face(3, 2, 1, 0, color);
        if ((visible & 32) != 0) face(4, 5, 6, 7, color);
    }

    void cube(Pose p, int color) {
        cube(p, color, .042);
    }

    void cube(Pose p, int color, double r) {
        if (!nearby(p.point())) return;
        double width = r * .16;
        for (int i = -1; i <= 1; i += 2)
            for (int j = -1; j <= 1; j += 2) {
                stroke(p.offset(-r, i * r, j * r), p.offset(r, i * r, j * r), color, width);
                stroke(p.offset(i * r, -r, j * r), p.offset(i * r, r, j * r), color, width);
                stroke(p.offset(i * r, j * r, -r), p.offset(i * r, j * r, r), color, width);
            }
    }

    void rotation(
            Pose circle,
            double radius,
            int color,
            int sign,
            Joint.Range range,
            AngleArc draft,
            boolean selected) {
        stroke(circle.offset(-.86, 0, 0), circle.offset(.86, 0, 0), color);
        if (draft == null && range == null) {
            arc(circle, radius, 0, 2 * Math.PI, color, .015);
            return;
        }
        double start = draft != null ? draft.start() : range.min();
        double sweep =
                draft != null ? draft.width() : Math.min(2 * Math.PI, range.max() - range.min());
        // Split the circumference so there are no coincident yellow and axis-colour strokes.
        arc(
                circle,
                radius,
                sign * start,
                sign * (start + sweep),
                draft != null || selected ? AxisColors.SELECTED : color,
                .022);
        arc(circle, radius, sign * (start + sweep), sign * (start + 2 * Math.PI), color, .012);
    }

    void arc(Pose p, double r, double lo, double hi, int color, double width) {
        if (Math.abs(hi - lo) < 1e-9) return;
        int n = (int) Math.ceil(Math.abs(hi - lo) * 48 / (2 * Math.PI));
        var prev = radialPoint(p, r, lo);
        for (int i = 1; i <= n; i++) {
            var next = radialPoint(p, r, lo + (hi - lo) * i / n);
            stroke(prev, next, color, width);
            prev = next;
        }
    }

    void radial(Pose p, double angle, int color) {
        stroke(radialPoint(p, .58, angle), radialPoint(p, .95, angle), color);
    }

    void dot(Hover hover, Vector3d point, double r, int color) {
        var center =
                CORNERS[4]
                        .set(.002, 0, 0)
                        .rotate(hover.cursor().frame())
                        .add(point)
                        .sub(eye.x, eye.y, eye.z);
        for (int k = 0; k < 4; k++)
            CORNERS[k]
                    .set(center)
                    .fma(k == 1 || k == 2 ? r : -r, hover.du())
                    .fma(k < 2 ? -r : r, hover.dv());
        // Choose the camera-facing winding for the culled quad.
        if (hover.du().cross(hover.dv(), DIRECTION).dot(center) < 0) face(0, 1, 2, 3, color);
        else face(3, 2, 1, 0, color);
    }

    void grid(Hover hover, int count) {
        int u = hover.hit().u(), v = hover.hit().v(), last = count - 1;
        var origin = gridOrigin(hover, last);
        var point = new Vector3d();
        int samples = Math.min(32, last);
        double r = Math.min(.009, .17 / samples);
        for (int x = 0; x <= samples; x++)
            for (int y = 0; y <= samples; y++) {
                int i = gridIndex(x, last), j = gridIndex(y, last);
                if (i == u && j == v) continue;
                point.set(origin)
                        .fma(i / (double) last, hover.du())
                        .fma(j / (double) last, hover.dv());
                dot(hover, point, r, LINK);
            }
    }

    boolean nearby(Vector3d p) {
        return p.distanceSquared(eye.x, eye.y, eye.z) < 256 * 256;
    }

    static Vector3d local(Pose a, Vector3d v) {
        return a.offset(v.x, v.y, v.z);
    }

    private static int gridIndex(int sample, int last) {
        return (int) Math.round((double) sample * last / Math.min(32, last));
    }

    private static Vector3d gridOrigin(Hover hover, int last) {
        return new Vector3d(hover.cursor().point())
                .fma(-hover.hit().u() / (double) last, hover.du())
                .fma(-hover.hit().v() / (double) last, hover.dv());
    }

    private Vector3d radialPoint(Pose p, double r, double t) {
        return p.offset(0, r * Math.cos(t), r * Math.sin(t));
    }

    // Square cross section in world units. Subtract the camera in double precision.
    private static boolean basis(Vector3d d, Vector3d side, Vector3d up) {
        if (!d.isFinite() || d.lengthSquared() < 1e-12) return false;
        d.normalize();
        if (Math.abs(d.y) < .95) side.set(-d.z, 0, d.x);
        else side.set(0, d.z, -d.y);
        side.normalize(HALF);
        d.cross(side, up);
        return true;
    }

    private static int visibleFaces(
            Vector3d[] corners, Vector3d side, Vector3d up, Vector3d direction) {
        return (corners[0].dot(up) > 0 ? 1 : 0)
                | (corners[1].dot(side) < 0 ? 2 : 0)
                | (corners[2].dot(up) < 0 ? 4 : 0)
                | (corners[3].dot(side) > 0 ? 8 : 0)
                | (corners[0].dot(direction) > 0 ? 16 : 0)
                | (corners[4].dot(direction) < 0 ? 32 : 0);
    }

    private void face(int a, int b, int c, int d, int color) {
        vertex(CORNERS[a], color);
        vertex(CORNERS[b], color);
        vertex(CORNERS[c], color);
        vertex(CORNERS[d], color);
    }

    private void vertex(Vector3d p, int color) {
        out.addVertex(matrix, (float) p.x, (float) p.y, (float) p.z).setColor(color);
    }
}
