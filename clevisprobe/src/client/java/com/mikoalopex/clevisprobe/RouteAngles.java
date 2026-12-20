package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.JointActions;
import com.mikoalopex.sableclevislib.api.RotationLayers;
import com.mikoalopex.sableclevislib.api.motion.Freedoms;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan;

import java.util.ArrayList;

/**
 * An undoable route edit. Keep independent actions when changing their limits or switching modes.
 */
record RouteAngles(MotionPlan plan, RotationLayers group) {
    RouteAngles {
        if (group != null && plan.freedoms().rotates())
            throw Text.invalid(
                    "sableclevistest.route_angles.segmented_linking_is_active_remove_the");
    }

    JointActions actions() {
        if (group != null) return JointActions.NONE.layered(group);
        var actions = JointActions.NONE;
        for (var item : plan.freedoms().items())
            if (item.enabled() && item.angular()) {
                if (actions.axes().contains(item.axis())) continue;
                actions = actions.rotation(item.axis(), item.limits(), null);
            }
        return actions;
    }

    RouteAngles change(AngleChange change) {
        var axes = plan.freedoms();
        if (change.single() != null) {
            var axis = change.single();
            var items = axes.items();
            if (items.stream().filter(i -> i.enabled() && i.axis() == axis).count() > 1)
                throw Text.invalid(
                        "sableclevistest.route_angles.this_axis_has_multiple_independent_drive");
            for (int i = 0; i < items.size(); i++) {
                var item = items.get(i);
                if (item.enabled() && item.axis() == axis)
                    return new RouteAngles(
                            plan.withFreedoms(axes.replace(i, item.limits(change.range()))), null);
            }
            return new RouteAngles(
                    plan.withFreedoms(axes.add(Freedoms.Item.free(axis).limits(change.range()))),
                    null);
        }
        if (change.group() == null || !axes.rotates()) return new RouteAngles(plan, change.group());
        var kept = new ArrayList<Freedoms.Item>();
        for (var item : axes.items()) {
            if (item.enabled() && item.angular()) {
                if (item.control() != Freedoms.Control.FREE)
                    throw Text.invalid(
                            "sableclevistest.route_angles.disable_the_independent_rotation_drive_before");
                kept.add(item.enabled(false));
            } else kept.add(item);
        }
        return new RouteAngles(
                plan.withFreedoms(
                        new Freedoms(
                                kept,
                                axes.frame(),
                                axes.x(),
                                axes.y(),
                                axes.reference(),
                                axes.mergeIdentical())),
                change.group());
    }
}
