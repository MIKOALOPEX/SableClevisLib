package com.mikoalopex.clevisprobe;

import static com.mikoalopex.clevisprobe.DecimalField.format;
import static com.mikoalopex.clevisprobe.DecimalField.parse;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Point;
import com.mikoalopex.sableclevislib.api.motion.Freedoms;
import com.mikoalopex.sableclevislib.api.motion.Freedoms.Control;
import com.mikoalopex.sableclevislib.api.motion.Freedoms.Item;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan.Frame;

import net.minecraft.client.gui.GuiGraphics;

import org.joml.Vector3d;

import java.util.Arrays;
import java.util.function.Consumer;

/** Local edits only. The route owns undo, preview and submission. */
final class FreedomEditor {
    private final ProbePanel panel;
    private final Freedoms source;
    private final int index;
    private final Anchor anchor;
    private final String[] input = new String[6], labels = new String[6];
    private final double[] exact = new double[6];
    private Axis axis, driver;
    private String gain;
    private Control mode;
    private boolean limited;
    private Frame frame;
    private Freedoms.Reference reference;
    private final Item seed;
    private Freedoms preview;

    Freedoms preview() {
        if (preview == null) {
            try {
                preview = read();
            } catch (IllegalArgumentException ex) {
                preview = source;
            }
        }
        return preview;
    }

    FreedomEditor(ProbePanel panel, Freedoms source, int index, Anchor anchor) {
        this(panel, source, index, anchor, index < 0 ? null : source.items().get(index));
    }

    FreedomEditor(ProbePanel panel, Freedoms source, int index, Anchor anchor, Item initial) {
        this.panel = panel;
        this.seed = initial;
        this.source = source;
        this.index = index;
        this.anchor = anchor;
        if (index < 0) {
            orient(source.frame(), source.x(), source.y());
            reference = source.reference();
        } else {
            var item = initial;
            axis = item.axis();
            mode = item.control();
            driver = item.input();
            gain = format(item.gain() * factor());
            limited = item.limits() != null;
            double limit = item.angular() ? Math.PI / 4 : 1;
            fill(
                    units(item.target()),
                    units(limited ? item.limits().min() : -limit),
                    units(limited ? item.limits().max() : limit),
                    item.stiffness(),
                    item.damping(),
                    item.cap());
        }
    }

    private void fill(double... values) {
        for (int i = 0; i < 6; i++) {
            input[i] = format(values[i]);
            exact[i] = values[i];
        }
    }

    private boolean angular() {
        return axis.ordinal() >= Axis.RX.ordinal();
    }

    private double factor() {
        return (angular() ? 180 / Math.PI : 1)
                / (driver.ordinal() >= Axis.RX.ordinal() ? 180 / Math.PI : 1);
    }

    private double units(double v) {
        return angular() ? Math.toDegrees(v) : v;
    }

    private double value(int i) {
        return input[i].equals(format(exact[i])) ? exact[i] : parse(input[i]);
    }

    private double physical(int i) {
        return angular() ? Math.toRadians(value(i)) : value(i);
    }

    private void orient(Frame space, Point x, Point y) {
        frame = space;
        reference = Freedoms.Reference.PATH;
        fill(x.x(), x.y(), x.z(), y.x(), y.y(), y.z());
    }

    private void field(int i, String caption, boolean active) {
        labels[i] = caption;
        int n = i;
        panel.input(
                9 + 97 * (i % 3),
                111 + 34 * (i / 3),
                92,
                caption,
                input[i],
                active,
                v -> {
                    input[n] = v;
                    preview = null;
                });
    }

    private void button(int x, int width, String label, Runnable action) {
        panel.button(
                x,
                78,
                width,
                label,
                true,
                () -> {
                    action.run();
                    panel.refreshEditor();
                });
    }

    private boolean perInterval() {
        return !angular()
                || source.items().stream()
                        .anyMatch(i -> i.axis() == axis && !i.id().equals(seed.id()));
    }

    void build(Consumer<Item> extra) {
        preview = null;
        Arrays.fill(labels, null);
        if (index < 0) {
            String[] spaces = {
                Text.get("sableclevistest.freedom_editor.after_linking"),
                Text.get("sableclevistest.freedom_editor.base_anchor"),
                Text.get("sableclevistest.freedom_editor.along_tangent"),
                Text.get("sableclevistest.freedom_editor.body_a"),
                Text.get("sableclevistest.freedom_editor.body_b")
            };
            int at =
                    reference == Freedoms.Reference.PATH
                            ? frame.ordinal()
                            : reference == Freedoms.Reference.BODY_A ? 3 : 4;
            panel.button(
                    8,
                    78,
                    94,
                    spaces[at] + " ▼",
                    true,
                    () ->
                            panel.dropdown(
                                    Text.get(
                                            "sableclevistest.freedom_editor.rotation_reference_frame"),
                                    spaces,
                                    i -> {
                                        reference =
                                                i < 3
                                                        ? Freedoms.Reference.PATH
                                                        : i == 3
                                                                ? Freedoms.Reference.BODY_A
                                                                : Freedoms.Reference.BODY_B;
                                        frame = i < 3 ? Frame.values()[i] : Frame.HOST;
                                        panel.refreshEditor();
                                    }));
            button(
                    105,
                    94,
                    Text.get("sableclevistest.freedom_editor.x_axis_points_straight_up"),
                    () -> {
                        var pose = ProbeClient.pose(anchor, 1);
                        if (pose != null)
                            orient(
                                    Frame.HOST,
                                    new Point(pose.frame().transformInverse(new Vector3d(0, 1, 0))),
                                    new Point(
                                            pose.frame().transformInverse(new Vector3d(0, 0, 1))));
                    });
            button(
                    202,
                    94,
                    Text.get("sableclevistest.freedom_editor.reset_reference_axis"),
                    () -> orient(Frame.HOST, Freedoms.NONE.x(), Freedoms.NONE.y()));
            for (int i = 0; i < 6; i++)
                field(
                        i,
                        (i < 3
                                        ? Text.get(
                                                "sableclevistest.freedom_editor.x_axis_direction")
                                        : Text.get(
                                                "sableclevistest.freedom_editor.y_axis_reference"))
                                + "XYZ".charAt(i % 3),
                        true);
        } else {
            var choices =
                    Arrays.stream(Axis.values())
                            .filter(a -> a != Axis.TX && (a.ordinal() >= 3) == angular())
                            .toList();
            panel.button(
                    8,
                    78,
                    94,
                    ProbeAxes.label(axis) + " ▼",
                    true,
                    () ->
                            panel.dropdown(
                                    Text.get(
                                            "sableclevistest.freedom_editor.choose_motion_direction"),
                                    choices.stream().map(ProbeAxes::label).toArray(String[]::new),
                                    i -> {
                                        axis = choices.get(i);
                                        panel.refreshEditor();
                                    }));
            String[] controls = {
                Text.get("sableclevistest.creation_motion.free"),
                Text.get("sableclevistest.freedom_editor.position"),
                Text.get("sableclevistest.freedom_editor.speed"),
                Text.get("sableclevistest.freedom_editor.follow")
            };
            panel.button(
                    105,
                    78,
                    94,
                    controls[mode.ordinal()] + " ▼",
                    true,
                    () ->
                            panel.dropdown(
                                    Text.get("sableclevistest.freedom_editor.drive_mode"),
                                    controls,
                                    i -> {
                                        mode = Control.values()[i];
                                        panel.refreshEditor();
                                    }));
            if (perInterval())
                button(
                        202,
                        94,
                        limited
                                ? Text.get("sableclevistest.freedom_editor.limit_on")
                                : Text.get("sableclevistest.freedom_editor.limit_off"),
                        () -> limited = !limited);
            else if (limited)
                panel.button(
                        202,
                        78,
                        94,
                        Text.get("sableclevistest.freedom_editor.add_another_drive_range"),
                        axis == seed.axis(),
                        () -> extra.accept(Item.free(axis).limits(seed.limits())));
            String unit = angular() ? "°" : Text.get("sableclevistest.freedom_editor.blocks");
            field(
                    0,
                    mode == Control.FOLLOW
                            ? Text.get("sableclevistest.freedom_editor.offset") + unit
                            : mode == Control.SPEED
                                    ? Text.get("sableclevistest.freedom_editor.speed_2")
                                            + unit
                                            + Text.get("sableclevistest.freedom_editor.s")
                                    : Text.get("sableclevistest.freedom_editor.target") + unit,
                    mode != Control.FREE);
            if (perInterval()) {
                field(1, Text.get("sableclevistest.freedom_editor.min") + unit, limited);
                field(2, Text.get("sableclevistest.freedom_editor.max") + unit, limited);
            }
            field(3, Text.get("sableclevistest.dynamics_editor.stiffness"), mode != Control.FREE);
            field(4, Text.get("sableclevistest.connection_menu.damping"), mode != Control.FREE);
            field(
                    5,
                    Text.get("sableclevistest.freedom_editor.max_0_means_no_limit"),
                    mode != Control.FREE);
        }
        boolean follow = index >= 0 && mode == Control.FOLLOW;
        if (follow) {
            panel.button(
                    8,
                    180,
                    76,
                    ProbeAxes.pathLabel(driver) + " ▼",
                    true,
                    () ->
                            panel.dropdown(
                                    Text.get(
                                            "sableclevistest.freedom_editor.which_motion_to_follow"),
                                    Arrays.stream(Axis.values())
                                            .map(ProbeAxes::pathLabel)
                                            .toArray(String[]::new),
                                    i -> {
                                        driver = Axis.values()[i];
                                        panel.refreshEditor();
                                    }));
            panel.input(
                    88,
                    181,
                    76,
                    Text.get("sableclevistest.freedom_editor.ratio"),
                    gain,
                    true,
                    v -> {
                        gain = v;
                        preview = null;
                    });
        }
    }

    Freedoms read() {
        if (index < 0)
            return source.orient(
                            frame,
                            new Point(value(0), value(1), value(2)),
                            new Point(value(3), value(4), value(5)))
                    .reference(reference);
        var old = seed;
        var range = limited ? new Joint.Range(physical(1), physical(2)) : null;
        var item =
                new Item(
                        old.id(),
                        axis,
                        mode,
                        mode == Control.FREE ? old.target() : physical(0),
                        range,
                        mode == Control.FREE ? old.stiffness() : value(3),
                        mode == Control.FREE ? old.damping() : value(4),
                        mode == Control.FREE ? old.cap() : value(5),
                        old.enabled(),
                        driver,
                        mode == Control.FOLLOW ? parse(gain) / factor() : old.gain());
        return index == source.items().size() ? source.add(item) : source.replace(index, item);
    }

    void draw(GuiGraphics g) {
        for (int i = 0; i < 6; i++)
            if (labels[i] != null)
                panel.caption(g, labels[i], 10 + 97 * (i % 3), 100 + 34 * (i / 3), 0xFFDDDDDD);
        if (index >= 0 && !perInterval())
            panel.caption(
                    g,
                    Text.get("sableclevistest.freedom_editor.limits_are_in_angles_segments"),
                    108,
                    115,
                    0xFFDDDDDD);
    }

    String hint() {
        if (index < 0)
            return Text.get("sableclevistest.freedom_editor.a_follows_the_base_b_follows");
        if (mode == Control.FOLLOW)
            return Text.get("sableclevistest.freedom_editor.enter_ratio_to_the_right_of");
        return angular()
                ? Text.get("sableclevistest.freedom_editor.rotates_around_the_slider_s_connection")
                : Text.get("sableclevistest.freedom_editor.y_and_z_axes_are_both");
    }
}
