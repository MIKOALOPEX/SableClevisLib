package com.mikoalopex.clevisprobe;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.RX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RY;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.RZ;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TY;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TZ;

import com.mikoalopex.clevisprobe.ProbeClient.Pose;
import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.Weld;
import com.mikoalopex.sableclevislib.api.motion.AxisFrame;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.HitResult;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/** Draws area selections and placement previews, including their cached spatial preview shape. */
final class PlacementLines {
    private static Anchor cachedStart, cachedEnd;
    private static Bench.Mode cachedMode;
    private static RailPath cachedShape;

    static void reset() {
        cachedShape = null;
        cachedStart = cachedEnd = null;
    }

    static void area(ProbeLineBatch lines, AreaSession.View area) {
        var client = Minecraft.getInstance();
        Vector3d other = area.b();
        if (client.screen == null
                && (area.mode() == AreaSession.Mode.CORNER
                        || area.mode() == AreaSession.Mode.END)) {
            var hit = client.hitResult;
            if (ProbeClient.depthModifier()
                    || hit == null
                    || hit.getType() == HitResult.Type.MISS) {
                other = AreaSession.airPoint(client.player, area.depth(), lines.partial);
                lines.cube(
                        new Pose(other, new Quaterniond(), null),
                        ProbeLineBatch.PENDING,
                        Math.max(.035, .006 * area.depth()));
            } else {
                var hover = ProbeClient.hover(lines.partial);
                if (hover != null) {
                    other = hover.cursor().point();
                    lines.cube(hover.cursor(), ProbeLineBatch.PENDING, .035);
                }
            }
        }
        if (area.a() != null && other != null)
            outline(lines, area.a(), other, ProbeLineBatch.PENDING);
        if (area.marked().isEmpty()) return;
        var container = SubLevelContainer.getContainer(Minecraft.getInstance().level);
        if (container == null) return;
        for (var id : area.marked()) {
            var sub = container.getSubLevel(id);
            if (sub == null || sub.isRemoved()) continue;
            var b = sub.boundingBox();
            var min = new Vector3d(b.minX(), b.minY(), b.minZ());
            if (lines.nearby(min))
                outline(lines, min, new Vector3d(b.maxX(), b.maxY(), b.maxZ()), ProbeLineBatch.B);
        }
    }

    private static void outline(ProbeLineBatch lines, Vector3d a, Vector3d b, int tint) {
        Vector3d p = new Vector3d(), q = new Vector3d();
        for (int i = 0; i < 8; i++) {
            p.set((i & 1) == 0 ? a.x : b.x, (i & 2) == 0 ? a.y : b.y, (i & 4) == 0 ? a.z : b.z);
            if ((i & 1) == 0) lines.stroke(p, q.set(b.x, p.y, p.z), tint, .008);
            if ((i & 2) == 0) lines.stroke(p, q.set(p.x, b.y, p.z), tint, .008);
            if ((i & 4) == 0) lines.stroke(p, q.set(p.x, p.y, b.z), tint, .008);
        }
    }

    static void placement(ProbeLineBatch lines, ProbeLink.View view) {
        boolean picking = ProbeClient.selecting();
        if (!picking && view.current() != null) return;
        var hover = ProbeClient.hover(lines.partial);
        Pose cursor = hover == null ? null : hover.cursor();
        boolean bodyOnly =
                !picking && !view.sharing() && view.first() != null && view.mode().sharedPivot();
        if (cursor != null && !bodyOnly) {
            if (!lines.occluded && hover.hit().u() >= 0) lines.grid(hover, view.snap().count());
            double radius =
                    hover.hit().u() < 0
                            ? .042
                            : Math.clamp(.34 / (view.snap().count() - 1), .010, .042);
            lines.cube(cursor, ProbeLineBatch.PENDING, radius);
            if (!lines.occluded)
                lines.dot(hover, cursor.point(), radius * .23, ProbeLineBatch.PENDING);
            if (lines.axis && view.first() == null && !picking && !view.sharing())
                placementAxes(lines, view, cursor, hover, null, false, radius);
        }
        if (picking && view.current() != null && cursor != null) {
            var editor = ProbeClient.editing().route();
            var from = editor == null ? null : editor.pickStart();
            var joint = view.current().joint();
            var base =
                    ProbeClient.pose(joint.b().isGround() ? joint.b() : joint.a(), lines.partial);
            if (from != null && base != null)
                lines.stroke(
                        ProbeLineBatch.local(base, from), cursor.point(), ProbeLineBatch.PENDING);
        }
        if (view.first() == null) return;
        var a = ProbeClient.pose(view.first(), lines.partial);
        if (a == null) return;
        lines.cube(a, ProbeLineBatch.A);
        var b = view.middle() == null ? null : ProbeClient.pose(view.middle(), lines.partial);
        if (b == null) {
            if (lines.axis) {
                boolean groundBase =
                        view.mode() == Bench.Mode.ASSEMBLE
                                && cursor != null
                                && !view.first().isGround()
                                && hover.bodyAxes() == null;
                placementAxes(lines, view, groundBase ? cursor : a, hover, a, groundBase, .042);
            }
            if (cursor != null && !view.mode().sharedPivot())
                lines.stroke(a.point(), cursor.point(), ProbeLineBatch.PENDING);
            return;
        }
        lines.cube(b, ProbeLineBatch.B);
        if (view.mode().spatial()) {
            if (!view.first().equals(cachedStart)
                    || !view.middle().equals(cachedEnd)
                    || cachedMode != view.mode()) {
                cachedStart = view.first();
                cachedEnd = view.middle();
                cachedMode = view.mode();
                try {
                    cachedShape = SpatialPath.path(cachedStart, cachedEnd, cachedMode);
                } catch (IllegalArgumentException ex) {
                    cachedShape = null;
                }
            }
            if (cachedShape != null) JointLines.path(lines, a, cachedShape);
            else lines.stroke(a.point(), b.point(), ProbeLineBatch.TRACK);
        } else lines.stroke(a.point(), b.point(), ProbeLineBatch.LINK);
    }

    private static void placementAxes(
            ProbeLineBatch lines,
            ProbeLink.View view,
            Pose pivot,
            ProbeClient.Hover hover,
            Pose first,
            boolean groundBase,
            double radius) {
        if (!view.mode().custom() || view.axes().isEmpty()) return;
        var axes = view.axes();
        boolean linear = axes.contains(TX) || axes.contains(TY) || axes.contains(TZ);
        boolean angular = axes.contains(RX) || axes.contains(RY) || axes.contains(RZ);
        Quaterniond picked =
                first == null || view.first().isGround()
                        ? null
                        : new Quaterniond(first.frame()).mul(view.first().frame().conjugate());
        Quaterniondc hovered = hover == null ? null : hover.bodyAxes();
        var a = groundBase ? null : first == null ? hovered : picked;
        Quaterniondc b = groundBase ? picked : first == null ? null : hovered;
        if (b != null && hover != null && view.faceTwist() != null) {
            var basePick = groundBase ? hover.hit().frame() : view.first().frame();
            var endPick = groundBase ? view.first().frame() : hover.hit().frame();
            b =
                    Weld.faceFrame(basePick, endPick, view.faceTwist())
                            .conjugate()
                            .premul(pivot.frame());
        }
        var movement = view.movement() == null ? AxisFrame.ANCHOR : view.movement();
        var rotation = view.rotation() == null ? AxisFrame.AUTO : view.rotation();
        if (linear)
            drawAxes(
                    lines,
                    pivot,
                    placementFrame(movement, pivot, a, b, first != null && hover != null),
                    radius,
                    axes.contains(TX),
                    axes.contains(TY),
                    axes.contains(TZ));
        if (angular)
            drawAxes(
                    lines,
                    pivot,
                    placementFrame(rotation, pivot, a, b, first != null && hover != null),
                    radius,
                    axes.contains(RX),
                    axes.contains(RY),
                    axes.contains(RZ));
    }

    private static Quaterniond placementFrame(
            AxisFrame frame, Pose pivot, Quaterniondc a, Quaterniondc b, boolean both) {
        var basis = frame.basis();
        return switch (frame.space()) {
            case ANCHOR -> basis.premul(pivot.frame());
            case WORLD -> basis;
            case AUTO -> a != null ? basis.premul(a) : b == null ? null : basis.premul(b);
            case BODY_A -> a == null ? basis : basis.premul(a);
            case BODY_B -> b == null ? (both ? basis : null) : basis.premul(b);
            default -> null;
        };
    }

    private static void drawAxes(
            ProbeLineBatch lines,
            Pose pivot,
            Quaterniond frame,
            double radius,
            boolean x,
            boolean y,
            boolean z) {
        if (frame == null) return;
        if (x) pickAxis(lines, new Pose(pivot.point(), frame, null), radius, AxisColors.X);
        if (y)
            pickAxis(
                    lines,
                    new Pose(pivot.point(), new Quaterniond(frame).rotateZ(Math.PI / 2), null),
                    radius,
                    AxisColors.Y);
        if (z)
            pickAxis(
                    lines,
                    new Pose(pivot.point(), new Quaterniond(frame).rotateY(-Math.PI / 2), null),
                    radius,
                    AxisColors.Z);
    }

    private static void pickAxis(ProbeLineBatch lines, Pose p, double radius, int color) {
        double gap = radius * 1.6;
        lines.stroke(p.offset(-.86, 0, 0), p.offset(-gap, 0, 0), color, .008);
        lines.stroke(p.offset(gap, 0, 0), p.offset(.86, 0, 0), color, .008);
    }

    private PlacementLines() {}
}
