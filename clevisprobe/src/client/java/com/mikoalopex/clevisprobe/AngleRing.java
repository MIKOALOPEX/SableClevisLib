package com.mikoalopex.clevisprobe;

import com.lowdragmc.lowdraglib2.gui.texture.SDFRectTexture;
import com.lowdragmc.lowdraglib2.gui.util.DrawerHelper;
import com.mikoalopex.sableclevislib.api.AngleArc;
import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.gui.GuiGraphics;

import org.joml.Vector2f;

import java.util.ArrayList;
import java.util.List;

/** One blank dial. Geometry is local to its centre and rebuilt only when the draft changes. */
final class AngleRing {
    static final int X = 86, Y = 132, RADIUS = 62;
    private static final int WHITE = 0xFFFFFFFF;
    private List<Vector2f> highlight = List.of();
    private final List<Vector2f> endpoints = new ArrayList<>();
    private final List<Vector2f> stops = new ArrayList<>();
    private final SDFRectTexture dot =
            SDFRectTexture.of(WHITE).setStroke(1).setBorderColor(0xFF202020);
    private final SDFRectTexture circle = SDFRectTexture.of(0).setRadius(RADIUS + 1).setStroke(2);
    private int selected;
    private List<AngleArc> ranges = List.of();

    static double radians(double x, double y) {
        return Math.atan2(x - X, Y - y);
    }

    private static Vector2f point(double angle) {
        return new Vector2f(
                (float) (RADIUS * Math.sin(angle)), (float) (-RADIUS * Math.cos(angle)));
    }

    private static List<Vector2f> curve(AngleArc arc) {
        int count = Math.max(1, (int) Math.ceil(arc.width() * RADIUS / 1.5));
        var path = new ArrayList<Vector2f>(count + 1);
        for (int i = 0; i <= count; i++) path.add(point(arc.start() + arc.width() * i / count));
        return path;
    }

    void update(List<AngleArc> ranges, int selected) {
        this.selected = selected;
        this.ranges = ranges;
        var current = ranges.get(selected);
        highlight = current.equals(AngleArc.FULL) ? List.of() : curve(current);
        endpoints.clear();
        stops.clear();
        for (var arc : ranges) {
            stop(arc.start());
            stop(arc.end());
        }
    }

    private void stop(double angle) {
        var p = point(angle);
        endpoints.add(p);
        for (var existing : stops) if (existing.distanceSquared(p) < 0.01) return;
        stops.add(p);
    }

    /** Prefer the selected interval at shared stops. Coincident endpoints are resolved on drag. */
    int handle(double x, double y) {
        float best = 9 * 9;
        int hit = -1;
        for (int i = 0; i < ranges.size(); i++) {
            for (int side = 0; side < 2; side++) {
                float d =
                        endpoints
                                .get(i * 2 + side)
                                .distanceSquared((float) (x - X), (float) (y - Y));
                if (d < best - 0.001f || hit >= 0 && i == selected && d <= best + 0.001f) {
                    best = d;
                    hit = i * 2 + side;
                }
            }
        }
        return hit;
    }

    int segment(double x, double y) {
        if (Math.abs(Math.hypot(x - X, y - Y) - RADIUS) > 9) return -1;
        double angle = radians(x, y);
        for (int n = 1; n <= ranges.size(); n++) {
            int i = (selected + n) % ranges.size();
            if (ranges.get(i).contains(angle)) return i;
        }
        return -1;
    }

    private static void stroke(GuiGraphics g, List<Vector2f> path, int color, float halfWidth) {
        DrawerHelper.drawLines(g, path, color, color, halfWidth);
    }

    void draw(ProbePanel panel, GuiGraphics g, double mx, double my, Axis axis) {
        g.flush();
        g.pose().pushPose();
        g.pose().translate(panel.screenX(X), panel.screenY(Y), 0);
        try {
            int r = RADIUS + 1;
            int color = AxisColors.of(axis);
            boolean full = ranges.get(selected).equals(AngleArc.FULL);
            circle.setBorderColor(full ? AxisColors.SELECTED : color)
                    .draw(g, 0, 0, -r, -r, 2 * r, 2 * r, 0);
            if (!full) {
                stroke(g, highlight, AxisColors.SELECTED, 1.5f);
            }
            g.flush();
            for (var p : stops) {
                float radius = p.distanceSquared((float) (mx - X), (float) (my - Y)) < 81 ? 5 : 4;
                dot.setRadius(radius)
                        .draw(g, 0, 0, p.x - radius, p.y - radius, 2 * radius, 2 * radius, 0);
            }
        } finally {
            g.pose().popPose();
            RenderSystem.enableDepthTest();
        }
    }
}
