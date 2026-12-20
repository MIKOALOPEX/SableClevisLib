package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.Joints;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.RopeSpec;
import com.mikoalopex.sableclevislib.api.RopeTransfer;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import org.joml.Vector3d;

import java.util.Locale;
import java.util.UUID;

/**
 * Handles joint parameter, motion, path, sharing and collision commands. A null response requests
 * the default status reply.
 */
final class ProbeJointCommands {
    private ProbeJointCommands() {}

    static String distance(UUID id, Bench bench, String[] w) {
        double min = DecimalField.parse(w[1]), max = DecimalField.parse(w[2]);
        bench.edit(id, j -> j.withDistance(min, max));
        return null;
    }

    static String transfer(UUID id, Bench bench, String[] w) {
        double speed = DecimalField.parse(w[3]);
        if (!(speed > 0 && speed <= 16))
            throw Text.invalid(
                    "sableclevistest.probe_commands.retract_extend_speed_must_be_greater");
        var other = bench.directory.require(Integer.parseInt(w[1]));
        RopeTransfer.move(bench.require(id), other, DecimalField.parse(w[2]), speed);
        return Text.get("sableclevistest.probe_commands.the_current_rope_shortens_while_the");
    }

    static String winch(UUID id, Bench bench, String[] w) {
        var ref = bench.require(id);
        if (ref.request().rope() == null)
            throw Text.invalid("sableclevistest.probe_commands.select_a_rope_first");
        var side = RopeSpec.End.valueOf(w[1].toUpperCase(Locale.ROOT));
        ref.edit(j -> j.rope(j.rope().winch(side)));
        return Text.get("sableclevistest.probe_commands.winch_set_to")
                + side
                + Text.get("sableclevistest.dynamics_editor.end_2");
    }

    static String reel(UUID id, Bench bench, String[] w) {
        bench.edit(
                id, j -> ParameterEdit.reel(j, Double.parseDouble(w[1]), Double.parseDouble(w[2])));
        return null;
    }

    static String stopReel(UUID id, Bench bench) {
        bench.require(id).stopReel();
        return null;
    }

    static String path(ServerLevel level, UUID id, Bench bench, String[] w) {
        RailPath path = parsePath(w);
        bench.edit(id, j -> reshapePath(j, path, level));
        return null;
    }

    static String hold(UUID id, Bench bench) {
        bench.require(id).hold();
        return null;
    }

    static String resume(UUID id, Bench bench) {
        bench.edit(id, Joint::resume);
        return null;
    }

    static String autoLock(UUID id, Bench bench, String[] w) {
        if (!w[1].equals("on") && !w[1].equals("off"))
            throw Text.invalid("sableclevistest.probe_commands.use_on_or_off");
        bench.edit(id, j -> j.autoLock(w[1].equals("on")));
        return null;
    }

    static String detach(UUID id, Bench bench, String[] w) {
        double distance = DecimalField.parse(w[1]);
        bench.edit(id, j -> ParameterEdit.releaseDistance(j, distance));
        return null;
    }

    static String spin(UUID id, Bench bench, String[] w) {
        double degrees = Double.parseDouble(w[1]);
        if (!Double.isFinite(degrees) || Math.abs(degrees) > 2880)
            throw Text.invalid("sableclevistest.parameter_edit.angular_speed_range_2880_s");
        bench.edit(id, j -> spin(j, degrees));
        return null;
    }

    static String speed(UUID id, Bench bench, String[] w) {
        double rate = Double.parseDouble(w[1]);
        if (!Double.isFinite(rate) || Math.abs(rate) > 16)
            throw Text.invalid("sableclevistest.probe_commands.test_speed_range_is_16_to");
        bench.edit(id, j -> j.speed(rate, 1000, 50, 0));
        return null;
    }

    static String contacts(ServerLevel level, UUID id, Bench bench, Bench.Selection s, String[] w) {
        if (!w[1].equals("on") && !w[1].equals("off"))
            throw Text.invalid("sableclevistest.probe_commands.use_on_or_off");
        if (w.length == 3 && Integer.parseInt(w[2]) != s.slot)
            throw Text.invalid("sableclevistest.probe_commands.selection_changed");
        var status =
                Clevis.in(level)
                        .collisions(WandDirectory.OWNER)
                        .setAttached(bench.require(id), w[1].equals("off"));
        if (w[1].equals("off"))
            return Text.get("sableclevistest.probe_commands.collision_disabled")
                    + BenchReport.collisionLabel(status);
        return status.excluded()
                ? Text.get("sableclevistest.probe_commands.both_ends_still_have_collision_disabled")
                        + BenchReport.collisionLabel(status)
                : Text.get("sableclevistest.probe_commands.removed_the_collision_disable_for_this");
    }

    static String retry(UUID id, Bench bench) {
        bench.require(id).retry();
        return null;
    }

    static String editAxisCommand(
            UUID id, Bench bench, Bench.Selection s, String action, String[] w) {
        var axis = Joint.Axis.valueOf(w[1].toUpperCase(Locale.ROOT));
        ProbeAxes.validate(bench.require(id).request(), s.slot, action, axis);
        bench.edit(id, j -> editAxis(j, action, axis, w));
        return null;
    }

    private static RailPath parsePath(String[] w) {
        return switch (w[1]) {
            case "line" -> RailPath.line(Double.parseDouble(w[2]));
            case "arc" ->
                    Bench.Mode.horizontalArc(
                            Double.parseDouble(w[2]), Math.toRadians(Double.parseDouble(w[3])));
            default -> RailPath.bezier(point(w, 2), point(w, 5), point(w, 8));
        };
    }

    private static Joint reshapePath(Joint j, RailPath path, ServerLevel level) {
        if (j.path() != null) return j.reshape(path.withFreedoms(j.freedoms()));
        if (j.layers() != null) {
            if (Joints.editableSlider(j)) {
                var converted = Joints.asTrack(j);
                return converted.reshape(path.withFreedoms(converted.freedoms()));
            }
            throw Text.invalid(
                    "sableclevistest.probe_commands.conversion_resets_the_rotation_reference_axis");
        }
        var host = j.b().isGround() ? j.b() : j.a();
        var moving = j.b().isGround() ? j.a() : j.b();
        var a =
                host.world(level)
                        .orElseThrow(
                                () -> Text.state("sableclevistest.probe_commands.base_unloaded"));
        var b =
                moving.world(level)
                        .orElseThrow(
                                () -> Text.state("sableclevistest.probe_commands.slider_unloaded"));
        var pivot = new Anchor.Pose(b.point(), a.frame());
        var base = host.atWorld(level, pivot);
        var follower = moving.atWorld(level, pivot);
        var rotation = j.rotationChoice();
        if (j.b().isGround()) rotation = rotation.swappedBodies();
        return Joints.track(base, follower, path)
                .withRotationFrame(rotation)
                .contacts(j.contacts())
                .load(j.load());
    }

    static String showTrace(ServerPlayer p, ServerLevel level, UUID id, Bench bench) {
        var j = bench.require(id).request();
        var path = j.path();
        if (path == null)
            throw Text.invalid(
                    "sableclevistest.probe_commands.the_selected_constraint_has_no_path");
        var a =
                j.a().world(level)
                        .orElseThrow(
                                () -> Text.state("sableclevistest.probe_commands.base_unloaded"));
        for (int i = 0; i <= 48; i++) {
            var point = a.frame().transform(path.at(path.length() * i / 48).point()).add(a.point());
            level.sendParticles(
                    p, ParticleTypes.END_ROD, false, point.x, point.y, point.z, 1, 0, 0, 0, 0);
        }
        return Text.get("sableclevistest.probe_commands.current_path_snapshot_shown_to_you");
    }

    private static Joint spin(Joint j, double degrees) {
        if (!j.canDrive(Joint.Axis.RX))
            throw Text.invalid("sableclevistest.probe_commands.first_allow_rotation_around_the_x");
        if (degrees == 0) return j.release(Joint.Axis.RX);
        var d = j.drives().getOrDefault(Joint.Axis.RX, new Joint.Drive(0, 1000, 50, 0));
        return j.drive(
                Joint.Axis.RX,
                Joint.Drive.spin(Math.toRadians(degrees), d.stiffness(), d.damping(), d.cap()));
    }

    private static Joint editAxis(Joint j, String action, Joint.Axis axis, String[] w) {
        return switch (action) {
            case "drive" ->
                    j.drive(
                            axis,
                            new Joint.Drive(
                                    Double.parseDouble(w[2]),
                                    Double.parseDouble(w[3]),
                                    Double.parseDouble(w[4]),
                                    w.length == 6 ? Double.parseDouble(w[5]) : 0));
            case "release" -> j.release(axis);
            case "limit" ->
                    (j.kind() == Joint.Kind.GENERIC ? j : ParameterEdit.motion(j, axis, true))
                            .limit(axis, Double.parseDouble(w[2]), Double.parseDouble(w[3]));
            case "unlimit" -> j.unlimited(axis);
            default -> ParameterEdit.motion(j, axis, action.equals("unlock"));
        };
    }

    private static Vector3d point(String[] w, int i) {
        return new Vector3d(
                Double.parseDouble(w[i]),
                Double.parseDouble(w[i + 1]),
                Double.parseDouble(w[i + 2]));
    }
}
