package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.AngleArc;
import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.CollisionGroups;
import com.mikoalopex.sableclevislib.api.ConnectionGraph;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.JointRef;
import com.mikoalopex.sableclevislib.api.Mount;
import com.mikoalopex.sableclevislib.api.motion.Freedoms.Control;
import com.mikoalopex.sableclevislib.api.motion.RotationFrame;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;

import net.minecraft.server.level.ServerLevel;

import org.joml.Quaterniond;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

/** Formats server-side status, directory, and connection text for a bench session. */
final class BenchReport {
    private BenchReport() {}

    static String status(Bench bench, ServerLevel level, UUID user) {
        if (bench.storeUnavailable)
            return Text.get(
                    "sableclevistest.bench.test_constraint_storage_unavailable_writes_stopped");
        var s = bench.player(user);
        var ref = bench.selected(user);
        String header = header(s, ref);
        if (ref == null) return header + unselected(s);
        if (!ref.temporary() && ref.request().rope() == null)
            header +=
                    Text.get("sableclevistest.bench.no_collision_between_these_ends")
                            + collisionLabel(bench.collisionStatus(ref));
        if (ref.independentCollision()) return header + independent(ref);
        var joint = ref.request();
        var a = joint.a().world(level).orElse(null);
        var b = joint.b().world(level).orElse(null);
        if (joint.kind() == Joint.Kind.DISTANCE) return header + distanceReport(ref, joint, a, b);
        return header + jointReport(ref, joint, a, b);
    }

    private static String header(Bench.Selection s, JointRef ref) {
        String identity = ref == null ? "" : " · ID " + ref.key().slot();
        return (ref == null
                        ? Text.get("sableclevistest.bench.none_selected")
                        : "#" + s.slot + identity)
                + Text.get("sableclevistest.bench.next")
                + s.modeLabel()
                + (s.first == null ? "" : Text.get("sableclevistest.bench.a_selected"));
    }

    private static String unselected(Bench.Selection s) {
        return (s.mode.custom() ? " · " + ProbeAxes.describe(s.options.axes()) : "")
                + " · "
                + PlacementOptions.label(s.effectiveSnap())
                + " · "
                + s.mode.prompt(s.first == null);
    }

    private static String independent(JointRef ref) {
        return Text.get("sableclevistest.bench.independent_no_collision")
                + state(ref.phase())
                + Text.get("sableclevistest.bench.body")
                + ref.firstBody()
                + " / "
                + ref.secondBody()
                + Text.get("sableclevistest.bench.batches_2")
                + CollisionGroups.batches(ref).stream().limit(8).toList();
    }

    private static String distanceReport(JointRef ref, Joint joint, Anchor.Pose a, Anchor.Pose b) {
        var range = joint.distanceRange();
        String now = Text.get("sableclevistest.angle_editor.waiting_for_load");
        if (a != null && b != null) {
            double length = a.point().distance(b.point());
            now =
                    String.format(
                            Locale.ROOT,
                            Text.get("sableclevistest.bench.current_4f_blocks_exceeds_range_by"),
                            length,
                            range.violation(length));
        }
        return Text.get("sableclevistest.bench.distance")
                + state(ref.phase())
                + " "
                + Text.error(ref.diagnostic())
                + "\n"
                + now
                + Text.get("sableclevistest.bench.allowed")
                + DecimalField.format(range.min())
                + Text.get("sableclevistest.bench.to")
                + DecimalField.format(range.max())
                + Text.get("sableclevistest.general.blocks")
                + Text.get("sableclevistest.bench.no_collision_here")
                + (joint.contacts()
                        ? Text.get("sableclevistest.joint_tree.off")
                        : Text.get("sableclevistest.bench.on"))
                + "\n"
                + ProbeAxes.hint(joint)
                + Text.get("sableclevistest.bench.anchor_a")
                + describe(joint.a())
                + " B="
                + describe(joint.b());
    }

    private static String jointReport(JointRef ref, Joint joint, Anchor.Pose a, Anchor.Pose b) {
        var pose = new StringBuilder();
        var travel = a != null && b != null && joint.guide() != null ? ref.travel() : null;
        if (a != null && b != null) appendRelativePose(pose, joint, a, b, travel);
        if (joint.guide() != null) appendGuide(pose, joint, travel);
        if (joint.layers() != null) appendLayers(pose, joint);
        if (joint.rope() != null) appendRope(pose, ref, joint);
        if (joint.kind() == Joint.Kind.SPRING && a != null && b != null) appendSpring(pose, ref);
        if (joint.load().enabled()) appendLoad(pose, ref, joint);
        var locks = lockedAxes(joint);
        var out = new StringBuilder();
        out.append('\n')
                .append(kind(joint))
                .append(' ')
                .append(state(ref.phase()))
                .append(' ')
                .append(Text.error(ref.diagnostic()))
                .append(pose)
                .append('\n')
                .append(ProbeAxes.hint(joint))
                .append(Text.get("sableclevistest.bench.solution_a"))
                .append(describe(joint.a()))
                .append(" B=")
                .append(describe(joint.b()));
        if (joint.mount() != null) {
            out.append('\n')
                    .append(mountLabel(joint.mount()))
                    .append(Text.get("sableclevistest.bench.original_a"))
                    .append(describe(joint.mount().first()))
                    .append(" B=")
                    .append(describe(joint.mount().second()));
        }
        out.append(Text.get("sableclevistest.bench.no_collision_here_2"))
                .append(
                        joint.contacts()
                                ? Text.get("sableclevistest.joint_tree.off")
                                : Text.get("sableclevistest.bench.on"))
                .append(Text.get("sableclevistest.bench.locked_axes"))
                .append(
                        locks.isEmpty()
                                ? Text.get("sableclevistest.general.none")
                                : ProbeAxes.describe(locks))
                .append(Text.get("sableclevistest.bench.limits"))
                .append(limits(joint))
                .append(Text.get("sableclevistest.bench.drives"))
                .append(drives(joint));
        return out.toString();
    }

    private static void appendRelativePose(
            StringBuilder out, Joint joint, Anchor.Pose a, Anchor.Pose b, Clevis.Travel travel) {
        var delta = joint.movementCoordinates(a, b);
        var relative = new Quaterniond(a.frame()).conjugate().mul(b.frame());
        if (!joint.radial() && joint.rope() == null) {
            var frame = new RotationFrame(joint.a(), joint.b(), joint.rotationFrame());
            Quaterniond tangent = null, attitude = null;
            if (joint.path() != null) {
                double s = joint.held() ? joint.guide().held() : travel.position();
                var t = joint.path().at(s).tangent();
                tangent = new Quaterniond().rotationTo(1, 0, 0, t.x, t.y, t.z);
                attitude = joint.path().orientation(s);
            }
            frame.update(tangent, attitude, relative, a.frame());
            relative = frame.relative(relative);
        }
        double angle = Math.toDegrees(2 * Math.atan2(relative.x, relative.w));
        out.append(
                String.format(
                        Locale.ROOT,
                        Text.get("sableclevistest.bench.na_local_offset_4f_4f_4f"),
                        delta.x,
                        delta.y,
                        delta.z,
                        Math.IEEEremainder(angle, 360)));
    }

    private static void appendGuide(StringBuilder out, Joint joint, Clevis.Travel t) {
        var guide = joint.guide();
        if (joint.entering())
            out.append(Text.get("sableclevistest.bench.attaching_at"))
                    .append(guide.entry())
                    .append(Text.get("sableclevistest.general.blocks"));
        out.append('\n')
                .append(
                        joint.path() == null
                                ? Text.get("sableclevistest.bench.straight_track")
                                : String.format(
                                        Locale.ROOT,
                                        Text.get("sableclevistest.bench.track_length_3f_blocks_s"),
                                        joint.path().length(),
                                        joint.path().closed()
                                                ? Text.get("sableclevistest.bench.closed")
                                                : ""))
                .append(Text.get("sableclevistest.bench.position_hold"))
                .append(joint.held() ? guide.held() : Text.get("sableclevistest.joint_tree.off"))
                .append(Text.get("sableclevistest.bench.auto_lock"))
                .append(
                        guide.autoLock()
                                ? Text.get("sableclevistest.bench.on")
                                : Text.get("sableclevistest.joint_tree.off"))
                .append(Text.get("sableclevistest.bench.set_speed"))
                .append(guide.rate());
        if (joint.path() != null && joint.path().plan() != null) appendPlan(out, joint);
        if (joint.path() != null)
            out.append(Text.get("sableclevistest.bench.release_on_derail"))
                    .append(
                            guide.releaseDistance() == 0
                                    ? Text.get("sableclevistest.bench.never")
                                    : Text.get("sableclevistest.probe_editor.beyond")
                                            + guide.releaseDistance()
                                            + Text.get("sableclevistest.general.blocks"));
        if (t != null) {
            out.append(
                    String.format(
                            Locale.ROOT,
                            Text.get("sableclevistest.bench.travel_4f_deviation_5f"),
                            t.position(),
                            t.deviation()));
        }
    }

    private static void appendPlan(StringBuilder out, Joint joint) {
        var plan = joint.path().plan();
        out.append(Text.get("sableclevistest.bench.segments"))
                .append(plan.path().segments().size())
                .append(Text.get("sableclevistest.bench.alternate_exits"))
                .append(plan.routes().exits().size())
                .append(Text.get("sableclevistest.bench.linkage"))
                .append(plan.layers().stream().filter(l -> l.enabled()).count() - 1);
        for (var item : plan.freedoms().items())
            if (item.enabled())
                out.append(" · ")
                        .append(ProbeAxes.pathLabel(item.axis()))
                        .append(' ')
                        .append(controlLabel(item.control()))
                        .append(
                                item.limits() != null
                                        ? Text.get("sableclevistest.bench.with_limit")
                                        : "");
    }

    private static String controlLabel(Control control) {
        return switch (control) {
            case FREE -> Text.get("sableclevistest.creation_motion.free");
            case POSITION -> Text.get("sableclevistest.bench.target");
            case SPEED -> Text.get("sableclevistest.freedom_editor.speed");
            case FOLLOW -> Text.get("sableclevistest.bench.follow");
        };
    }

    private static void appendLayers(StringBuilder out, Joint joint) {
        var layers = joint.layers();
        int n = 0;
        for (var band : layers.bands()) {
            out.append(Text.get("sableclevistest.bench.no"))
                    .append(++n)
                    .append(Text.get("sableclevistest.bench.segment"))
                    .append(angles(layers.parent(), band.when()));
            if (band.allow() != null) appendAllowance(out, layers.child(), band.allow());
            if (band.nested() == null) continue;
            for (var part : band.nested().bands()) {
                out.append("\n    ").append(angles(layers.child(), part.when()));
                if (part.allow() != null) appendAllowance(out, layers.third(), part.allow());
                if (part.nested() == null) continue;
                for (var tip : part.nested().bands())
                    out.append("\n        ").append(angles(layers.third(), tip.when()));
            }
        }
    }

    private static void appendAllowance(StringBuilder out, Joint.Axis axis, AngleArc arc) {
        out.append(Text.get("sableclevistest.bench.enables")).append(angles(axis, arc));
    }

    private static void appendRope(StringBuilder out, JointRef ref, Joint joint) {
        out.append(
                String.format(
                        Locale.ROOT,
                        Text.get("sableclevistest.bench.n_d_physical_rope_segments_length"),
                        (int) Math.ceil(ref.ropeLength()),
                        ref.ropeLength(),
                        joint.rope().target(),
                        joint.rope().speed()));
    }

    private static void appendSpring(StringBuilder out, JointRef ref) {
        out.append(
                String.format(
                        Locale.ROOT,
                        Text.get("sableclevistest.bench.ncurrent_spring_length_3f_blocks"),
                        ref.travel().position()));
    }

    private static void appendLoad(StringBuilder out, JointRef ref, Joint joint) {
        out.append(Text.get("sableclevistest.bench.load_adaptation"))
                .append(joint.load().strength() * 100)
                .append("%");
        if (!joint.load().allAxes())
            out.append(" · ").append(ProbeAxes.describe(joint.load().axes()));
        for (var axis : Joint.Axis.values())
            if (ref.gain(axis) != 1)
                out.append(String.format(Locale.ROOT, " · %s ×%.4g", axis, ref.gain(axis)));
    }

    private static EnumSet<Joint.Axis> lockedAxes(Joint joint) {
        var locks = EnumSet.noneOf(Joint.Axis.class);
        locks.addAll(joint.locked());
        for (var item : joint.freedoms().items()) if (item.enabled()) locks.remove(item.axis());
        if (joint.held()) locks.add(Joint.Axis.TX);
        return locks;
    }

    private static String angles(Joint.Axis axis, AngleArc arc) {
        return ProbeAxes.label(axis)
                + " "
                + DecimalField.format(Math.toDegrees(arc.start()))
                + "° → "
                + DecimalField.format(Math.toDegrees(arc.end()))
                + "°"
                + (arc.wraps() ? Text.get("sableclevistest.bench.crosses_180") : "");
    }

    private static String limits(Joint joint) {
        if (joint.limits().isEmpty()) return Text.get("sableclevistest.general.none");
        var summary = new StringJoiner(Text.get("sableclevistest.general.list_separator"));
        String template = Text.get("sableclevistest.bench.range_summary");
        for (var entry : joint.limits().entrySet()) {
            var range = entry.getValue();
            summary.add(
                    template.formatted(ProbeAxes.label(entry.getKey()), range.min(), range.max()));
        }
        return summary.toString();
    }

    private static String drives(Joint joint) {
        if (joint.drives().isEmpty()) return Text.get("sableclevistest.general.none");
        var summary = new StringJoiner("\n");
        String template = Text.get("sableclevistest.bench.drive_summary");
        for (var entry : joint.drives().entrySet()) {
            var axis = entry.getKey();
            var drive = entry.getValue();
            var cap = drive.cap() == 0 ? Text.get("sableclevistest.bench.uncapped") : drive.cap();
            String load =
                    joint.load().appliesTo(axis)
                            ? Text.get("sableclevistest.bench.on")
                            : Text.get("sableclevistest.joint_tree.off");
            summary.add(
                    template.formatted(
                            ProbeAxes.label(axis),
                            drive.target(),
                            drive.stiffness(),
                            drive.damping(),
                            cap,
                            load,
                            drive.angularRate()));
        }
        return summary.toString();
    }

    private static String mountLabel(Mount mount) {
        return switch (mount.method()) {
            case SHARED_PIVOT -> Text.get("sableclevistest.bench.connect");
            case POINT_WELD -> Text.get("sableclevistest.bench.weld_keep_orientation");
            case FACE_WELD -> Text.get("sableclevistest.bench.weld_face_to_face");
        };
    }

    private static String describe(Anchor anchor) {
        String owner =
                anchor.isGround()
                        ? Text.get("sableclevistest.bench.ground") + anchor.dimension()
                        : Text.get("sableclevistest.bench.model") + anchor.body();
        return String.format(
                Locale.ROOT, "%s (%.4f, %.4f, %.4f)", owner, anchor.x(), anchor.y(), anchor.z());
    }

    static String kind(JointRef ref) {
        if (ref.temporary())
            return PlacementOptions.pullLabel(ref.attraction().orElseThrow().mode())
                    + Text.get("sableclevistest.bench.attraction_suffix");
        return !ref.independentCollision()
                ? kind(ref.request())
                : Text.get("sableclevistest.probe_client.pair_exclusion");
    }

    static String kind(Joint joint) {
        if (joint.path() != null)
            return joint.path().closed()
                    ? Text.get("sableclevistest.bench.closed_path")
                    : Text.get("sableclevistest.route_editor.path");
        if (joint.rope() != null) return Text.get("sableclevistest.connection_menu.rope");
        if (joint.kind() == Joint.Kind.SPRING) return Text.get("sableclevistest.joint_tree.spring");
        if (joint.kind() == Joint.Kind.DISTANCE)
            return Text.get("sableclevistest.joint_tree.distance");
        String method =
                joint.mount() == null
                        ? Text.get("sableclevistest.bench.joint")
                        : joint.mount().method() == Mount.Method.SHARED_PIVOT
                                ? Text.get("sableclevistest.bench.connect")
                                : Text.get("sableclevistest.bench.weld");
        int count =
                switch (joint.kind()) {
                    case FIXED -> 0;
                    case ROTARY -> 1;
                    case FREE -> 6;
                    case GENERIC -> 6 - joint.locked().size();
                    default -> throw new IllegalStateException("Unexpected joint kind");
                };
        return method
                + (joint.layers() != null
                        ? " · "
                                + joint.layers().bands().size()
                                + Text.get("sableclevistest.bench.rotation_segments")
                        : count == 0
                                ? Text.get("sableclevistest.bench.fixed")
                                : " · " + count + Text.get("sableclevistest.bench.actions"));
    }

    static String recordState(Phase state) {
        return state == Phase.FAILED
                ? Text.get("sableclevistest.bench.failed_clears_in_10s")
                : state(state);
    }

    static String state(Phase state) {
        return switch (state) {
            case ACTIVE -> Text.get("sableclevistest.bench.running");
            case QUEUED -> Text.get("sableclevistest.bench.creating");
            case REMOVED -> Text.get("sableclevistest.bench.removed");
            case FAILED -> Text.get("sableclevistest.bench.failed");
            case WAITING -> Text.get("sableclevistest.angle_editor.waiting_for_load");
        };
    }

    static String describeLinks(
            ConnectionGraph graph, ConnectionGraph.Edge current, ToIntFunction<Clevis.Key> number) {
        var a = current.first();
        var b = current.second();
        var same = graph.between(a, b);
        String header =
                "#"
                        + number.applyAsInt(current.key())
                        + " · "
                        + state(current.phase())
                        + " · "
                        + (a == null || b == null
                                ? Text.get(
                                        "sableclevistest.bench.constraints_on_the_same_body_ground")
                                : Text.get(
                                        "sableclevistest.bench.constraints_on_the_same_body_pair"))
                        + numbers(same, number);
        if (!current.joins()) {
            return header
                    + "\n"
                    + (current.phase() == Phase.ACTIVE
                            ? Text.get("sableclevistest.bench.free_to_move_and_rotate_with")
                            : Text.get("sableclevistest.bench.this_constraint_is_not_active_yet"));
        }
        var group = graph.component(a == null ? b : a);
        return header
                + Text.get("sableclevistest.bench.group_summary")
                        .formatted(
                                group.bodies().size(),
                                group.grounded()
                                        ? Text.get("sableclevistest.bench.grounded")
                                        : Text.get("sableclevistest.bench.not_grounded"),
                                numbers(group.edges(), number));
    }

    private static String numbers(
            List<ConnectionGraph.Edge> edges, ToIntFunction<Clevis.Key> number) {
        return edges.stream()
                .mapToInt(e -> number.applyAsInt(e.key()))
                .sorted()
                .mapToObj(Integer::toString)
                .collect(Collectors.joining(Text.get("sableclevistest.general.list_separator")));
    }

    static String list(Bench bench, UUID user) {
        var s = bench.player(user);
        var visible = bench.directory.visible(s);
        String title;
        if (s.results != null) title = Text.get("sableclevistest.bench.filtered_results");
        else if (s.filter == null)
            title = Text.get("sableclevistest.constraint_list.this_dimension");
        else title = Text.get("sableclevistest.bench.selected_body");
        var out =
                new StringBuilder(title)
                        .append(" · ")
                        .append(visible.size())
                        .append(Text.get("sableclevistest.probe_panel.items"));
        for (int n : bench.directory.page(s)) {
            var ref = bench.directory.require(n);
            out.append("\n#")
                    .append(n)
                    .append(" ")
                    .append(kind(ref))
                    .append(" · ")
                    .append(state(ref.phase()));
        }
        if (visible.size() > WandDirectory.ROWS)
            out.append(Text.get("sableclevistest.bench.no"))
                    .append(s.page + 1)
                    .append(Text.get("sableclevistest.bench.page_clevis_page_number"));
        return out.toString();
    }

    static String environment(Bench bench, ServerLevel level, UUID user) {
        var s = bench.player(user);
        return "Clevis "
                + ProbeMod.version("sableclevislib")
                + " · Sable "
                + ProbeMod.version("sable")
                + " · NeoForge "
                + ProbeMod.version("neoforge")
                + "\nLDLib2 "
                + ProbeMod.version("ldlib2")
                + Text.get("sableclevistest.bench.debug_tools_enabled")
                + "\n"
                + (level.getServer().isDedicatedServer()
                        ? Text.get("sableclevistest.bench.dedicated_server")
                        : Text.get("sableclevistest.bench.integrated_server"))
                + " · "
                + level.dimension().location()
                + Text.get("sableclevistest.bench.current_list")
                + bench.directory.visible(s).size()
                + Text.get("sableclevistest.bench.public_constraints")
                + (bench.storeUnavailable
                        ? Text.get("sableclevistest.bench.storage_unavailable")
                        : Text.get("sableclevistest.bench.storage_open"));
    }

    static String collisionLabel(CollisionGroups.Status status) {
        return Text.get("sableclevistest.bench.with_constraint")
                + status.joints()
                + Text.get("sableclevistest.area_session.independent")
                + status.batches()
                + Text.get("sableclevistest.bench.batches");
    }
}
