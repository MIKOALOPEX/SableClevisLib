package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Point;
import com.mikoalopex.sableclevislib.api.motion.AxisFrame;
import com.mikoalopex.sableclevislib.api.motion.AxisFrame.Space;

import net.minecraft.client.gui.GuiGraphics;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Shared reference frame selector with optional custom X and Y axes. */
final class FrameControl {
    private static final List<Space> BASE =
            List.of(Space.ANCHOR, Space.BODY_A, Space.BODY_B, Space.WORLD);
    private static final List<Space> PATH =
            List.of(
                    Space.ANCHOR,
                    Space.BODY_A,
                    Space.BODY_B,
                    Space.WORLD,
                    Space.TANGENT,
                    Space.LINKED);
    private final String[] text = new String[6];
    private final double[] exact = new double[6];
    private Consumer<AxisFrame> apply = value -> {};
    private boolean path, autoAllowed, open;
    private boolean edited;
    private AxisFrame cached;
    private Space space = Space.ANCHOR;

    void begin(AxisFrame value, boolean path, boolean autoAllowed, Consumer<AxisFrame> apply) {
        this.path = path;
        this.autoAllowed = autoAllowed;
        this.apply = apply;
        space = value.space();
        open = value.custom() && space != Space.AUTO;
        fill(value.x(), value.y());
        cached = value;
    }

    private void fill(Point x, Point y) {
        exact[0] = x.x();
        exact[1] = x.y();
        exact[2] = x.z();
        exact[3] = y.x();
        exact[4] = y.y();
        exact[5] = y.z();
        for (int i = 0; i < 6; i++) text[i] = DecimalField.format(exact[i]);
        edited = false;
        cached = null;
    }

    private double value(int i) {
        return text[i].equals(DecimalField.format(exact[i]))
                ? exact[i]
                : DecimalField.parse(text[i]);
    }

    private Point point(int i) {
        double x = value(i), y = value(i + 1), z = value(i + 2);
        try {
            return new Point(x, y, z);
        } catch (IllegalArgumentException e) {
            throw Text.invalid("sableclevistest.frames.invalid_axes");
        }
    }

    AxisFrame read() {
        if (cached != null) return cached;
        if (!open) return AxisFrame.of(space);
        Point x = point(0), y = point(3);
        if (x.vector().lengthSquared() < 1e-14 || y.vector().lengthSquared() < 1e-14)
            throw Text.invalid("sableclevistest.frames.zero_axes");
        if (x.vector().normalize().cross(y.vector().normalize()).lengthSquared() < 1e-12)
            throw Text.invalid("sableclevistest.frames.parallel_axes");
        try {
            cached = new AxisFrame(space, x, y);
            return cached;
        } catch (IllegalArgumentException e) {
            throw Text.invalid("sableclevistest.frames.invalid_axes");
        }
    }

    int height() {
        return open ? 88 : 20;
    }

    boolean edited() {
        return edited;
    }

    String hint() {
        if (space == Space.AUTO) return Text.get("sableclevistest.frames.hint_auto");
        return Text.get(
                open ? "sableclevistest.frames.hint_custom" : "sableclevistest.frames.hint");
    }

    static String label(AxisFrame frame) {
        return spaceLabel(frame.space())
                + (frame.custom() ? Text.get("sableclevistest.frames.custom_marker") : "");
    }

    private static String spaceLabel(Space space) {
        return Text.get(
                switch (space) {
                    case ANCHOR -> "sableclevistest.frames.anchor";
                    case AUTO -> "sableclevistest.frames.auto";
                    case BODY_A -> "sableclevistest.frames.body_a";
                    case BODY_B -> "sableclevistest.frames.body_b";
                    case WORLD -> "sableclevistest.frames.world";
                    case TANGENT -> "sableclevistest.frames.tangent";
                    case LINKED -> "sableclevistest.frames.linked";
                });
    }

    private List<Space> spaces() {
        var result = new ArrayList<>(path ? PATH : BASE);
        if (autoAllowed && !open) result.add(Space.AUTO);
        return result;
    }

    private String fieldLabel(int i) {
        return Text.get(i < 3 ? "sableclevistest.frames.x_axis" : "sableclevistest.frames.y_axis")
                + "XYZ".charAt(i % 3);
    }

    void build(ProbePanel panel, int y) {
        panel.button(
                18,
                y,
                130,
                Text.get("sableclevistest.frames.reference_frame")
                        + " · "
                        + spaceLabel(space)
                        + " ▼",
                true,
                () -> chooseSpace(panel));
        panel.button(
                150,
                y,
                78,
                (open ? "§a" : "") + Text.get("sableclevistest.frames.custom"),
                true,
                () -> toggle(panel));
        panel.button(230, y, 66, Text.get("sableclevistest.frames.reset_axes"), true, this::reset);
        if (!open) return;
        for (int i = 0; i < 6; i++) {
            int n = i;
            panel.input(
                    9 + 97 * (i % 3),
                    y + 33 + 34 * (i / 3),
                    92,
                    fieldLabel(i),
                    text[i],
                    true,
                    v -> {
                        text[n] = v;
                        cached = null;
                        edited = true;
                    });
        }
    }

    void draw(ProbePanel panel, GuiGraphics g, int y) {
        if (!open) return;
        for (int i = 0; i < 6; i++)
            panel.caption(g, fieldLabel(i), 10 + 97 * (i % 3), y + 22 + 34 * (i / 3), 0xFFDDDDDD);
    }

    private void chooseSpace(ProbePanel panel) {
        var choices = spaces();
        panel.dropdown(
                Text.get("sableclevistest.frames.choose_frame"),
                choices.stream().map(FrameControl::spaceLabel).toArray(String[]::new),
                i -> {
                    var next = choices.get(i);
                    try {
                        if (next == space) {
                            panel.refreshEditor();
                            return;
                        }
                        AxisFrame value;
                        if (!open) value = AxisFrame.of(next);
                        else {
                            var current = read();
                            value = new AxisFrame(next, current.x(), current.y());
                        }
                        apply.accept(value);
                    } catch (IllegalArgumentException e) {
                        panel.refreshEditor();
                        panel.feedback(Text.error(e));
                    }
                });
    }

    private void toggle(ProbePanel panel) {
        if (!open) {
            if (space == Space.AUTO) {
                chooseSpace(panel);
                return;
            }
            open = true;
            cached = null;
            panel.refreshEditor();
            return;
        }
        var value = AxisFrame.of(space);
        open = false;
        fill(value.x(), value.y());
        apply.accept(value);
    }

    private void reset() {
        var value = autoAllowed ? AxisFrame.AUTO : path ? AxisFrame.TANGENT : AxisFrame.ANCHOR;
        open = false;
        fill(value.x(), value.y());
        apply.accept(value);
    }
}
