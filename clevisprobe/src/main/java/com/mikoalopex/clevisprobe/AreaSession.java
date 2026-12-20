package com.mikoalopex.clevisprobe;

import static com.mikoalopex.clevisprobe.WandDirectory.OWNER;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.CollisionGroups;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.JointSelection;
import com.mikoalopex.sableclevislib.api.JointSelection.Scope;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

import org.joml.Vector3d;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** Temporary input and a single, expiring preview. No player identity is persisted. */
final class AreaSession {
    enum Target {
        SINGLE,
        JOINT,
        INDEPENDENT,
        DELETE
    }

    enum Mode {
        IDLE,
        CORNER,
        END,
        MULTI
    }

    record View(
            Mode mode,
            Vector3d a,
            Vector3d b,
            List<UUID> marked,
            int bodies,
            int depth,
            boolean loaded,
            boolean anchors,
            String scope,
            String kind,
            String state,
            String preview,
            long token,
            Target previewTarget,
            boolean undo) {}

    private static final int MAX_PAIRS = 256, STEP = 24;
    private Mode mode = Mode.IDLE;
    private Vector3d a, b;
    private Set<UUID> bodies = Set.of();
    private Scope scope = Scope.INSIDE;
    private int depth = 4;
    private boolean anchors, loaded;
    private Joint.Kind kind;
    private Phase state;
    private long serial = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE / 2);

    private record Preview(
            Target target,
            JointSelection deletion,
            CollisionGroups.Change change,
            CollisionGroups.Plan plan,
            long expires,
            long token,
            String template,
            String action,
            Object... arguments) {
        String label() {
            if (action != null)
                return Text.get(template)
                        .formatted(Text.get(action), arguments[0], arguments[1], arguments[2]);
            return Text.get(template).formatted(arguments);
        }
    }

    private Preview pending;
    private CollisionGroups.Plan running;
    private UUID last;
    private View view;
    private boolean chinese;

    View view() {
        if (view == null || chinese != Text.chineseRecipient()) {
            chinese = Text.chineseRecipient();
            String target =
                    loaded
                            ? Text.get("sableclevistest.area_session.loaded_in_this_dimension")
                            : (anchors
                                            ? Text.get("sableclevistest.area_session.anchor")
                                            : Text.get("sableclevistest.area_session.body"))
                                    + " · "
                                    + switch (scope) {
                                        case INSIDE ->
                                                Text.get(
                                                        "sableclevistest.area_session.in_range_incl_ground");
                                        case BOTH ->
                                                Text.get(
                                                        "sableclevistest.area_session.bodies_only");
                                        case ANY ->
                                                Text.get("sableclevistest.area_session.either_end");
                                        case CROSSING ->
                                                Text.get(
                                                        "sableclevistest.area_session.cross_boundary");
                                        case GROUND ->
                                                Text.get("sableclevistest.area_session.ground");
                                    };
            view =
                    new View(
                            mode,
                            a,
                            b,
                            bodies.stream().limit(64).toList(),
                            bodies.size(),
                            depth,
                            loaded,
                            anchors,
                            target,
                            kind == null
                                    ? Text.get("sableclevistest.area_session.all_types")
                                    : kindName(kind),
                            state == null
                                    ? Text.get("sableclevistest.area_session.all_states")
                                    : BenchReport.state(state),
                            running != null
                                    ? Text.get(
                                                    "sableclevistest.area_session.no_collision_in_progress_remaining")
                                            + running.remaining()
                                            + Text.get("sableclevistest.area_session.pairs")
                                    : pending == null ? "" : pending.label(),
                            pending == null ? 0 : pending.token,
                            pending == null ? null : pending.target,
                            last != null);
        }
        return view;
    }

    private static String kindName(Joint.Kind kind) {
        return switch (kind) {
            case FREE -> Text.get("sableclevistest.creation_motion.free");
            case FIXED -> Text.get("sableclevistest.area_session.fixed");
            case ROTARY -> Text.get("sableclevistest.area_session.rotary");
            case GENERIC -> Text.get("sableclevistest.area_session.generic");
            case ROPE -> Text.get("sableclevistest.connection_menu.rope");
            case SPRING -> Text.get("sableclevistest.joint_tree.spring");
            case DISTANCE -> Text.get("sableclevistest.area_session.distance");
        };
    }

    boolean corner() {
        return mode == Mode.CORNER || mode == Mode.END;
    }

    static Vector3d airPoint(Player p, int distance, float partial) {
        var v = p.getEyePosition(partial).add(p.getViewVector(partial).scale(distance));
        return new Vector3d(v.x, v.y, v.z);
    }

    String air(ServerPlayer player) {
        if (!corner())
            throw Text.invalid("sableclevistest.area_session.start_a_box_selection_first");
        return corner(player.serverLevel(), airPoint(player, depth, 1));
    }

    boolean picking() {
        return mode != Mode.IDLE;
    }

    void stopPicking() {
        mode = Mode.IDLE;
        view = null;
    }

    void invalidate() {
        pending = null;
        view = null;
    }

    void stop() {
        running = null;
        invalidate();
        stopPicking();
    }

    private void reset() {
        stopPicking();
        invalidate();
        bodies = Set.of();
        a = b = null;
        scope = Scope.INSIDE;
        anchors = loaded = false;
        kind = null;
        state = null;
    }

    String pick(ServerLevel level, Anchor anchor) {
        invalidate();
        if (mode == Mode.MULTI) {
            if (anchor.isGround())
                throw Text.invalid(
                        "sableclevistest.area_session.click_bodies_sneak_right_click_to");
            var next = new LinkedHashSet<>(bodies);
            if (!next.remove(anchor.body())) next.add(anchor.body());
            bodies = Collections.unmodifiableSet(next);
            return Text.get("sableclevistest.area_session.selected")
                    + bodies.size()
                    + Text.get("sableclevistest.area_session.bodies_click_again_to_deselect_sneak");
        }
        var point =
                anchor.world(level)
                        .orElseThrow(
                                () -> Text.invalid("sableclevistest.area_session.body_not_loaded"))
                        .point();
        return corner(level, point);
    }

    private String corner(ServerLevel level, Vector3d point) {
        invalidate();
        if (mode == Mode.CORNER) {
            a = point;
            mode = Mode.END;
            return Text.get("sableclevistest.area_session.click_the_opposite_corner_of_the");
        }
        b = point;
        bodies = JointSelection.bodiesIn(level, box());
        stopPicking();
        return Text.get("sableclevistest.area_session.in_box")
                + bodies.size()
                + Text.get("sableclevistest.area_session.bodies_tab_to_return_to_batch");
    }

    private AABB box() {
        if (a == null || b == null)
            throw Text.invalid("sableclevistest.area_session.select_two_corners_first");
        return new AABB(a.x, a.y, a.z, b.x, b.y, b.z).inflate(1d / 32);
    }

    private JointSelection query(ServerLevel level) {
        var result = Clevis.in(level).select(OWNER);
        if (loaded) result = result.where(JointSelection.Item::loaded);
        else if (anchors) result = result.anchors(box(), scope);
        else {
            if (bodies.isEmpty())
                throw Text.invalid(
                        "sableclevistest.area_session.box_select_or_multi_select_bodies");
            result = result.bodies(bodies, scope);
        }
        return result.where(
                i ->
                        (kind == null || i.joint().kind() == kind)
                                && (state == null || i.phase() == state));
    }

    private static <T> T cycle(T value, T[] values) {
        if (value == null) return values[0];
        int n = Arrays.asList(values).indexOf(value) + 1;
        return n == values.length ? null : values[n];
    }

    String command(ServerPlayer p, Bench bench, Bench.Selection s, String[] w) {
        var level = p.serverLevel();
        var groups = Clevis.in(level).collisions(OWNER);
        if (running != null)
            throw Text.invalid("sableclevistest.area_session.wait_for_the_current_no_collision");
        if (w.length < 2) throw Text.invalid("sableclevistest.area_session.wrong_parameter_count");
        String action = w[1];
        if (w.length == 3 && (action.equals("disable") || action.equals("restore"))) {
            if (w[2].equals("joint")) action = action.equals("disable") ? "off" : "on";
            else if (!w[2].equals("independent"))
                throw Text.invalid(
                        "sableclevistest.area_session.no_collision_source_must_be_joint");
            w = Arrays.copyOf(w, 2);
        }
        if (action.equals("discard")) {
            invalidate();
            return Text.get("sableclevistest.area_session.preview_canceled");
        }
        if (action.equals("confirm")) {
            if (w.length > 3
                    || pending == null
                    || level.getGameTime() > pending.expires
                    || w.length == 3 && Long.parseLong(w[2]) != pending.token)
                throw Text.invalid(
                        "sableclevistest.area_session.the_preview_changed_preview_again");
            requireAdmin(p);
            var task = pending;
            invalidate();
            if (task.target == Target.SINGLE) {
                var current = bench.selected(p.getUUID());
                if (current == null
                        || !current.key().equals(task.change.records().items().getFirst().key()))
                    throw Text.invalid(
                            "sableclevistest.area_session.the_current_selection_changed_preview_again");
            }
            if (task.plan != null) {
                running = task.plan;
                last = running.batch();
                return advance();
            }
            var result = task.change != null ? task.change.apply() : task.deletion.remove();
            return Text.get("sableclevistest.area_session.submitted")
                    + result.applied()
                    + Text.get("sableclevistest.area_session.skipped")
                    + result.skipped()
                    + Text.get("sableclevistest.area_session.failed")
                    + result.failures().size();
        }
        if (action.equals("air") && w.length == 2) return air(p);
        if (action.equals("shift") && w.length == 3) {
            if (!corner())
                throw Text.invalid("sableclevistest.area_session.start_a_box_selection_first");
            depth = Math.clamp(depth + Math.clamp(Integer.parseInt(w[2]), -64, 64), 1, 64);
            view = null;
            return Text.get("sableclevistest.area_session.air_picking")
                    + depth
                    + Text.get("sableclevistest.general.blocks");
        }
        if (action.equals("depth") && w.length == 3) {
            int value =
                    switch (w[2]) {
                        case "farther" -> Math.min(64, depth + 1);
                        case "nearer" -> Math.max(1, depth - 1);
                        default -> Integer.parseInt(w[2]);
                    };
            if (value < 1 || value > 64)
                throw Text.invalid("sableclevistest.area_session.air_distance_must_be_1_to");
            depth = value;
            view = null;
            return Text.get("sableclevistest.area_session.air_picking")
                    + depth
                    + Text.get("sableclevistest.general.blocks");
        }
        if (w.length > 2
                && !(w.length == 3
                        && Set.of("scope", "kind", "state", "undo", "release").contains(action)))
            throw Text.invalid("sableclevistest.area_session.wrong_parameter_count");
        invalidate();
        if (!action.equals("clear")) stopPicking();
        switch (action) {
            case "box", "multi" -> {
                reset();
                bench.clearResults(s);
                s.cancel();
                mode = action.equals("box") ? Mode.CORNER : Mode.MULTI;
                return mode == Mode.CORNER
                        ? Text.get("sableclevistest.area_session.right_click_to_pick_the_first")
                        : Text.get("sableclevistest.area_session.right_click_bodies_one_by_one");
            }
            case "clear" -> {
                reset();
                bench.clearResults(s);
                return Text.get("sableclevistest.area_session.area_and_filters_cleared");
            }
            case "loaded" -> {
                reset();
                bench.clearResults(s);
                loaded = true;
                return Text.get(
                        "sableclevistest.area_session.this_dimension_wand_constraints_with_both");
            }
            case "scope" -> {
                loaded = false;
                scope =
                        w.length == 3
                                ? Scope.valueOf(w[2].toUpperCase(Locale.ROOT))
                                : Scope.values()[(scope.ordinal() + 1) % Scope.values().length];
            }
            case "anchors" -> {
                if (!anchors) box();
                loaded = false;
                anchors = !anchors;
            }
            case "kind" ->
                    kind =
                            w.length < 3
                                    ? cycle(kind, Joint.Kind.values())
                                    : w[2].equals("all")
                                            ? null
                                            : Joint.Kind.valueOf(w[2].toUpperCase(Locale.ROOT));
            case "state" ->
                    state =
                            w.length < 3
                                    ? cycle(
                                            state,
                                            new Phase[] {
                                                Phase.ACTIVE,
                                                Phase.WAITING,
                                                Phase.FAILED,
                                                Phase.QUEUED
                                            })
                                    : w[2].equals("all")
                                            ? null
                                            : Phase.valueOf(w[2].toUpperCase(Locale.ROOT));
            case "query", "relations" -> {
                var found = query(level);
                if (action.equals("relations")) {
                    found = groups.requests(found);
                    bench.results(s, found);
                    int joints = found.where(i -> i.exclusions().isEmpty()).size();
                    return Text.get("sableclevistest.area_session.matched")
                            + found.size()
                            + Text.get("sableclevistest.area_session.with_constraint")
                            + joints
                            + Text.get("sableclevistest.area_session.independent")
                            + (found.size() - joints)
                            + Text.get("sableclevistest.area_session.pairs");
                }
                bench.results(s, found);
                long cross = crossing(found);
                long ground = found.where(JointSelection.Item::grounded).size();
                return Text.get("sableclevistest.area_session.matched")
                        + found.size()
                        + Text.get("sableclevistest.area_session.crossing_body_boundaries")
                        + cross
                        + Text.get("sableclevistest.area_session.grounded")
                        + ground
                        + Text.get("sableclevistest.area_session.view_list");
            }
            case "release" -> {
                requireAdmin(p);
                if (w.length != 3 || Integer.parseInt(w[2]) != s.slot)
                    throw Text.invalid(
                            "sableclevistest.area_session.select_an_independent_no_collision_entry");
                var ref = bench.require(p.getUUID());
                var change =
                        groups.change(
                                Clevis.in(level)
                                        .select(OWNER)
                                        .where(i -> i.key().equals(ref.key())),
                                CollisionGroups.Source.INDEPENDENT,
                                false);
                if (change.records().size() != 1)
                    throw Text.invalid(
                            "sableclevistest.area_session.this_is_not_an_independent_no");
                pending =
                        new Preview(
                                Target.SINGLE,
                                null,
                                change,
                                null,
                                level.getGameTime() + 600,
                                ++serial,
                                "sableclevistest.area_session.preview_single",
                                null,
                                s.slot,
                                CollisionGroups.batches(ref).size());
            }
            case "undo" -> {
                requireAdmin(p);
                var batch = w.length == 3 ? UUID.fromString(w[2]) : last;
                if (batch == null)
                    throw Text.invalid(
                            "sableclevistest.area_session.no_no_collision_batches_to_undo");
                int n = groups.release(batch);
                if (batch.equals(last)) last = null;
                return Text.get("sableclevistest.area_session.undid")
                        + n
                        + Text.get(
                                "sableclevistest.area_session.pair_requests_other_batches_remain");
            }
            case "disable" -> {
                requireAdmin(p);
                if (loaded
                        || anchors
                        || kind != null
                        || state != null
                        || (scope != Scope.INSIDE && scope != Scope.BOTH))
                    throw Text.invalid(
                            "sableclevistest.area_session.no_collision_is_only_created_pairwise");
                var plan = groups.plan(bodies, MAX_PAIRS);
                pending =
                        new Preview(
                                Target.INDEPENDENT,
                                null,
                                null,
                                plan,
                                level.getGameTime() + 600,
                                ++serial,
                                "sableclevistest.area_session.preview_pairs",
                                null,
                                bodies.size(),
                                plan.remaining());
            }
            case "delete", "restore", "on", "off" -> {
                requireAdmin(p);
                var found = query(level);
                Target target = Target.DELETE;
                CollisionGroups.Change change = null;
                String verb = "sableclevistest.joint_tree.delete";
                if (!action.equals("delete")) {
                    boolean independent = action.equals("restore");
                    target = independent ? Target.INDEPENDENT : Target.JOINT;
                    change =
                            groups.change(
                                    found,
                                    independent
                                            ? CollisionGroups.Source.INDEPENDENT
                                            : CollisionGroups.Source.JOINT,
                                    action.equals("off"));
                    found = change.records();
                    verb =
                            independent
                                    ? "sableclevistest.area_session.remove_independent_no_collision_all_batches"
                                    : action.equals("on")
                                            ? "sableclevistest.area_session.remove_constraint_no_collision"
                                            : "sableclevistest.area_session.set_constraint_no_collision";
                }
                if (found.size() == 0)
                    throw Text.invalid("sableclevistest.area_session.no_matching_records");
                bench.results(s, found);
                long ground = found.where(JointSelection.Item::grounded).size();
                pending =
                        new Preview(
                                target,
                                change == null ? found : null,
                                change,
                                null,
                                level.getGameTime() + 600,
                                ++serial,
                                "sableclevistest.area_session.preview_selection",
                                verb,
                                found.size(),
                                crossing(found),
                                ground);
            }
            default -> throw Text.invalid("sableclevistest.area_session.unknown_batch_operation");
        }
        return pending == null
                ? view().scope() + " · " + view().kind() + " · " + view().state()
                : pending.label() + " · /clevis area confirm";
    }

    private int crossing(JointSelection found) {
        if (loaded) return 0;
        return (anchors
                        ? found.anchors(box(), Scope.CROSSING)
                        : found.bodies(bodies, Scope.CROSSING))
                .size();
    }

    private static void requireAdmin(ServerPlayer p) {
        if (!p.hasPermissions(2))
            throw Text.invalid(
                    "sableclevistest.area_session.batch_changes_require_permission_level_2");
    }

    String advance() {
        view = null;
        var task = running;
        running = null;
        if (task.advance(STEP) > 0) {
            running = task;
            return Text.get("sableclevistest.area_session.processing_in_batches");
        }
        return Text.get("sableclevistest.area_session.no_collision_added")
                + task.created()
                + Text.get("sableclevistest.area_session.pairs_reused")
                + task.shared()
                + Text.get("sableclevistest.area_session.skipped_2")
                + task.skipped();
    }

    void tick(ServerPlayer player) {
        if (pending != null
                && (!player.hasPermissions(2)
                        || player.serverLevel().getGameTime() > pending.expires)) invalidate();
        if (running == null) return;
        try (var language = Text.forPlayer(player)) {

            if (!player.hasPermissions(2)) {
                stop();
                return;
            }
            try {
                String result = advance();
                if (running == null) ProbeLink.feedback(player, result);
            } catch (IllegalArgumentException | IllegalStateException ex) {
                ProbeLink.feedback(player, Text.error(ex));
            }
        }
    }
}
