package com.mikoalopex.clevisprobe;

import static com.mikoalopex.sableclevislib.api.Joint.Axis.RX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TX;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TY;
import static com.mikoalopex.sableclevislib.api.Joint.Axis.TZ;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.JointActions;
import com.mikoalopex.sableclevislib.api.LoadPolicy;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

/** A single axis edit, checked against the server's last displayed joint. */
record ParameterEdit(long revision, Mode mode, Joint.Axis axis, boolean limited, double[] values)
        implements DraftMessage.Step {
    enum Mode {
        PASSIVE,
        POSITION,
        SPEED,
        LOCK,
        RELEASE_DISTANCE,
        LOAD,
        SPRING,
        REEL,
        DISTANCE
    }

    static final StreamCodec<RegistryFriendlyByteBuf, ParameterEdit> CODEC =
            StreamCodec.of(
                    (buf, edit) -> {
                        buf.writeLong(edit.revision);
                        buf.writeEnum(edit.mode);
                        buf.writeEnum(edit.axis);
                        buf.writeBoolean(edit.limited);
                        for (double d : edit.values) buf.writeDouble(d);
                    },
                    buf -> {
                        long revision = buf.readLong();
                        Mode mode = buf.readEnum(Mode.class);
                        var axis = buf.readEnum(Joint.Axis.class);
                        boolean limited = buf.readBoolean();
                        double[] values = new double[6];
                        for (int i = 0; i < values.length; i++) values[i] = buf.readDouble();
                        return new ParameterEdit(revision, mode, axis, limited, values);
                    });

    static boolean canTravel(Joint j) {
        return j.kind() == Joint.Kind.GENERIC
                && j.canDrive(TX)
                && j.locked().contains(TY)
                && j.locked().contains(TZ);
    }

    static boolean editable(Joint j, Joint.Axis axis) {
        if (j.layers() != null && axis.ordinal() >= 3) return j.layers().uses(axis);
        return j.rope() == null
                && !j.radial()
                && (j.path() == null || axis == TX || axis == RX && j.canDrive(axis));
    }

    static Joint motion(Joint joint, Joint.Axis axis, boolean open) {
        require(!joint.held(), "sableclevistest.parameter_edit.resume_motion_first");
        if (joint.path() != null) {
            require(axis == RX, "sableclevistest.parameter_edit.the_path_manages_its_own_travel");
            return joint.twist(open);
        }
        require(editable(joint, axis), "sableclevistest.parameter_edit.this_motion_is_unavailable");
        var actions = JointActions.from(joint);
        return (open ? actions.add(axis) : actions.remove(axis)).applyTo(joint);
    }

    private static void require(boolean valid, String key) {
        if (!valid) throw new Text.Feedback(Text.get(key));
    }

    static Joint releaseDistance(Joint current, double blocks) {
        require(current.path() != null, "sableclevistest.parameter_edit.select_a_path_first");
        require(
                Double.isFinite(blocks) && blocks >= 0,
                "sableclevistest.parameter_edit.release_distance_must_be_a_finite");
        return current.releaseDistance(blocks);
    }

    static Joint reel(Joint j, double length, double speed) {
        require(j.rope() != null, "sableclevistest.draft_message.select_a_rope");
        require(
                speed > 0 && speed <= 16,
                "sableclevistest.parameter_edit.test_tool_retract_speed_must_be");
        return j.reel(length, speed);
    }

    public Joint apply(Joint current) {
        require(
                values.length == 6,
                "sableclevistest.parameter_edit.parameter_count_does_not_match");
        for (double v : values)
            require(Double.isFinite(v), "sableclevistest.parameter_edit.enter_a_finite_number");
        if (mode == Mode.DISTANCE) return current.withDistance(values[0], values[1]);
        require(
                current.kind() != Joint.Kind.DISTANCE,
                "sableclevistest.parameter_edit.adjust_the_spacing_between_the_two");
        if (mode == Mode.LOAD) {
            require(
                    current.kind() != Joint.Kind.FIXED && current.rope() == null,
                    "sableclevistest.parameter_edit.this_constraint_has_no_adjustable_gain");
            return current.load(new LoadPolicy(values[0] / 100, values[1], values[2]));
        }
        if (mode == Mode.REEL) return reel(current, values[0], values[1]);
        if (mode == Mode.SPRING) {
            require(
                    current.kind() == Joint.Kind.SPRING,
                    "sableclevistest.parameter_edit.select_a_spring");
            return current.drive(TX, new Joint.Drive(values[0], values[1], values[2], values[3]));
        }
        require(
                current.kind() != Joint.Kind.SPRING && current.rope() == null,
                "sableclevistest.parameter_edit.select_the_corresponding_motion_setting");
        if (mode == Mode.RELEASE_DISTANCE) {
            require(
                    axis == TX,
                    "sableclevistest.parameter_edit.release_distance_applies_to_the_whole");
            return releaseDistance(current, values[0]);
        }
        require(!current.held(), "sableclevistest.parameter_edit.resume_motion_first");
        require(
                editable(current, axis),
                "sableclevistest.parameter_edit.this_motion_is_unavailable");
        boolean configurable =
                (current.path() == null || axis == RX)
                        && (current.layers() == null || !current.layers().uses(axis));
        require(
                configurable || (!limited && mode != Mode.LOCK),
                "sableclevistest.parameter_edit.the_path_manages_its_own_travel");
        Joint next = current;
        if (configurable) {
            if (mode == Mode.LOCK) return motion(current, axis, false);
            if (!current.canDrive(axis) || limited && current.kind() != Joint.Kind.GENERIC)
                next = motion(current, axis, true);
            if (limited) {
                require(
                        values[4] <= values[5],
                        "sableclevistest.parameter_edit.lower_limit_cannot_exceed_upper_limit");
                next = next.limit(axis, values[4], values[5]);
            } else if (next.limits().containsKey(axis)) next = next.unlimited(axis);
        }
        if (mode == Mode.PASSIVE) return next.release(axis);
        double target = values[0], stiffness = values[1], damping = values[2], cap = values[3];
        require(
                stiffness >= 0
                        && damping >= 0
                        && cap >= 0
                        && Double.isFinite(stiffness + damping + cap),
                "sableclevistest.parameter_edit.stiffness_damping_and_upper_limit_must");
        if (mode == Mode.SPEED) {
            if (axis == RX) {
                require(
                        Math.abs(target) <= 16 * Math.PI,
                        "sableclevistest.parameter_edit.angular_speed_range_2880_s");
                if (target == 0) return next.release(axis);
                require(
                        stiffness > 0,
                        "sableclevistest.parameter_edit.stiffness_in_angular_speed_mode_must");
                return next.drive(axis, Joint.Drive.spin(target, stiffness, damping, cap));
            }
            require(
                    axis == TX && canTravel(next),
                    "sableclevistest.parameter_edit.movement_speed_can_only_be_set");
            require(
                    Math.abs(target) <= 16,
                    "sableclevistest.parameter_edit.speed_range_is_16_to_16");
            require(
                    stiffness > 0 || target == 0,
                    "sableclevistest.parameter_edit.stiffness_in_speed_mode_must_be");
            return next.speed(target, stiffness, damping, cap);
        }
        require(
                !limited || target >= values[4] && target <= values[5],
                "sableclevistest.parameter_edit.position_target_exceeds_the_limit");
        require(
                axis != TX
                        || next.path() == null
                        || next.path().closed()
                        || target >= 0 && target <= next.path().length(),
                "sableclevistest.parameter_edit.position_target_exceeds_track_length");
        return next.drive(axis, new Joint.Drive(target, stiffness, damping, cap));
    }
}
