package com.mikoalopex.clevisprobe;

import static com.mikoalopex.clevisprobe.WandDirectory.OWNER;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.Attraction;
import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.CollisionGroups;
import com.mikoalopex.sableclevislib.api.ConnectionGraph;
import com.mikoalopex.sableclevislib.api.FacePick;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.JointRef;
import com.mikoalopex.sableclevislib.api.JointSelection;
import com.mikoalopex.sableclevislib.api.JointStorage;
import com.mikoalopex.sableclevislib.api.Joints;
import com.mikoalopex.sableclevislib.api.Mount;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.geometry.Curves.Shape;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mojang.logging.LogUtils;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/** Coordinates wand selections and public constraint operations in one dimension. */
final class Bench {
    final WandDirectory directory;

    private record Target(Clevis service, JointSelection selection) {}

    private record Purge(long expires, List<Target> targets) {}

    private record Unread(long expires, Bench bench, Set<String> slots) {}

    private static final Map<Object, Unread> UNREAD = new HashMap<>();

    private static final Map<Object, Purge> PURGES = new HashMap<>();
    private static final Map<ServerLevel, Bench> LEVELS = new IdentityHashMap<>();
    private final Clevis service;
    boolean storeUnavailable;
    private final Map<UUID, Selection> players = new HashMap<>();

    enum Mode {
        CUSTOM("sableclevistest.bench.connect"),
        ASSEMBLE("sableclevistest.bench.weld"),
        ATTRACT("sableclevistest.bench.attract"),
        SEGMENT("sableclevistest.route_editor.straight_line", Shape.LINE),
        ARC("sableclevistest.route_editor.arc", Shape.ARC),
        CURVE("sableclevistest.bench.bezier_curve", Shape.BEZIER),
        PARABOLA("sableclevistest.bench.parabola", Shape.PARABOLA),
        S_CURVE("sableclevistest.bench.s_curve", Shape.S_CURVE),
        WAVE("sableclevistest.bench.wave", Shape.WAVE),
        HELIX("sableclevistest.bench.helix", Shape.HELIX),
        LOOP("sableclevistest.bench.ring"),
        SPRING("sableclevistest.joint_tree.spring"),
        ROPE("sableclevistest.connection_menu.rope"),
        DISTANCE("sableclevistest.joint_tree.distance");

        private final String label;
        final Shape shape;

        Mode(String label) {
            this(label, null);
        }

        Mode(String label, Shape shape) {
            this.label = label;
            this.shape = shape;
        }

        String label() {
            return Text.get(label);
        }

        boolean spatial() {
            return shape != null;
        }

        boolean twoPoints() {
            return this == SPRING || this == ROPE || this == DISTANCE;
        }

        boolean welding() {
            return this == ASSEMBLE;
        }

        boolean custom() {
            return this == CUSTOM || this == ASSEMBLE;
        }

        boolean sharedPivot() {
            return this == CUSTOM;
        }

        String prompt(boolean first) {
            if (welding()) {
                return first
                        ? Text.get("sableclevistest.bench.click_the_first_weld_point")
                        : Text.get("sableclevistest.bench.then_click_another_weld_point_the");
            }
            if (this == ATTRACT)
                return first
                        ? Text.get("sableclevistest.bench.click_the_first_attraction_point")
                        : Text.get("sableclevistest.bench.click_the_other_end_attract_releases");
            if (this == ROPE)
                return first
                        ? Text.get("sableclevistest.bench.click_the_first_anchor_a")
                        : Text.get("sableclevistest.bench.click_anchor_b_on_another_body");
            if (this == SPRING)
                return first
                        ? Text.get("sableclevistest.bench.click_anchor_a")
                        : Text.get("sableclevistest.bench.click_anchor_b_on_another_body");
            if (this == DISTANCE)
                return first
                        ? Text.get("sableclevistest.bench.click_the_first_anchor")
                        : Text.get("sableclevistest.bench.click_another_body_or_the_ground");
            if (spatial())
                return first
                        ? Text.get("sableclevistest.bench.click_the_path_start_a")
                        : Text.get("sableclevistest.bench.click_end_b_on_the_same");
            if (!first) return Text.get("sableclevistest.bench.then_pick_another_body_or_the");
            return Text.get("sableclevistest.bench.click_the_point_to_connect_first");
        }

        private static final RailPath CIRCLE = horizontalArc(4, 2 * Math.PI);

        static RailPath horizontalArc(double radius, double angle) {
            return new MotionPlan(PathDefinition.arc(radius, angle, true)).compile();
        }

        static Joint loop(Anchor a, Anchor b) {
            return (b.isGround() ? Joints.track(b, a, CIRCLE) : Joints.track(a, b, CIRCLE))
                    .contacts(false);
        }
    }

    static final class Selection {
        Anchor first;
        Anchor middle;
        JointRef shared;
        int watch;
        boolean ropeLines, ropeInfo, loadInfo, collisionInfo;
        int nextRopes;
        List<Integer> nearbyRopes;
        ProbeLink.LoadView lastLoad;
        ProbeLink.RopeView lastRope;
        final Map<Integer, ProbeLink.RopeView> pageCables = new HashMap<>();
        long membership = -1;
        final AreaSession area = new AreaSession();
        Set<Clevis.Key> results;
        JointSelection bodyPreview;
        long bodyExpires;
        UUID filter, cachedFilter;
        int page;
        List<Integer> visible = List.of();
        ProbeLink.View lastSent;
        ProbeLink.Ticket ticket;
        ProbeLink.Ticket pick;
        int slot;
        Mode mode = Mode.SEGMENT;
        FacePick snap = FacePick.DEFAULT;
        PlacementOptions options = PlacementOptions.DEFAULT;
        EntryChoice entry = EntryChoice.DEFAULT;

        String modeLabel() {
            return mode == Mode.ATTRACT
                    ? PlacementOptions.pullLabel(options.pull().mode())
                            + Text.get("sableclevistest.bench.attraction_suffix")
                    : mode.label();
        }

        FacePick effectiveSnap() {
            boolean exact =
                    options.centerWeld()
                            || mode == Mode.ATTRACT
                                    && options.pull().mode() == Attraction.Mode.EXACT;
            return exact && slot == 0 && pick == null && shared == null && !area.picking()
                    ? new FacePick(FacePick.Mode.FACE, snap.count())
                    : snap;
        }

        void cancel() {
            first = middle = null;
            shared = null;
            pick = null;
            entry = EntryChoice.DEFAULT;
        }
    }

    private Bench(ServerLevel level) {
        service = Clevis.in(level);
        directory = new WandDirectory(service, level::getGameTime);
        try {
            service.persist(OWNER, "wand");
        } catch (IllegalStateException e) {
            storeUnavailable = true;
            LogUtils.getLogger()
                    .error("Cannot open Clevis test joints in {}", level.dimension(), e);
        }
    }

    static Bench get(ServerLevel level) {
        return LEVELS.computeIfAbsent(level, Bench::new);
    }

    static void unload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) {
            LEVELS.remove(level);
            PURGES.clear();
            UNREAD.clear();
        }
    }

    static void stop(ServerStoppingEvent event) {
        LEVELS.clear();
        PURGES.clear();
        UNREAD.clear();
    }

    static void forget(UUID user) {
        LEVELS.values().forEach(bench -> bench.players.remove(user));
        PURGES.remove(user);
        UNREAD.remove(user);
        Sampling.cancel(user);
    }

    Selection watching(UUID user) {
        return players.get(user);
    }

    Selection player(UUID id) {
        return players.computeIfAbsent(id, user -> new Selection());
    }

    void clearResults(Selection s) {
        s.bodyPreview = null;
        s.filter = null;
        s.results = null;
        s.membership = -1;
        s.page = 0;
    }

    void results(Selection s, JointSelection found) {
        clearResults(s);
        s.results =
                found.items().stream()
                        .map(JointSelection.Item::key)
                        .collect(Collectors.toUnmodifiableSet());
        directory.choose(s, 0);
    }

    String locate(UUID user, UUID uuid) {
        var ref =
                service.find(OWNER, uuid)
                        .orElseThrow(
                                () ->
                                        Text.invalid(
                                                "sableclevistest.bench.no_such_wand_constraint_in_this"));
        var s = player(user);
        clearResults(s);
        directory.choose(s, directory.number(ref.key()));
        return Text.get("sableclevistest.bench.found") + s.slot + " · " + BenchReport.kind(ref);
    }

    String browse(UUID user, UUID body) {
        var s = player(user);
        clearResults(s);
        s.filter = body;
        s.page = 0;
        var list = directory.visible(s);
        directory.choose(s, list.isEmpty() ? 0 : list.getFirst());
        return list(user);
    }

    private void created(Selection s, JointRef ref) {
        clearResults(s);
        directory.choose(s, directory.number(ref.key()));
    }

    String share(UUID user, int slot, EntryChoice choice) {
        var s = player(user);

        var ref = directory.require(slot);
        if (ref.request().path() == null && !Joints.editableSlider(ref.request()))
            throw Text.invalid("sableclevistest.bench.select_a_constraint_with_a_path");
        choice.apply(Joints.asTrack(ref.request()));
        directory.choose(s, 0);
        s.shared = ref;
        s.entry = choice;
        return Text.get("sableclevistest.bench.right_click_a_locator_on_another")
                + choice.kind().label();
    }

    private Joint follower(ServerLevel level, JointRef source, Anchor end) {
        var joint = Joints.asTrack(source.request());
        if (source.phase() != Phase.ACTIVE || end.isGround() || end.body().equals(joint.b().body()))
            throw Text.invalid("sableclevistest.bench.use_another_movable_body_and_an");
        return Joints.attach(level, joint.a(), end, joint.path())
                .contacts(joint.contacts())
                .load(joint.load())
                .withLayers(joint.layers());
    }

    String select(ServerLevel level, UUID user, Anchor end) {
        if (storeUnavailable)
            throw Text.state(
                    "sableclevistest.bench.test_constraint_storage_unavailable_writes_stopped");
        Selection s = player(user);
        if (s.pick != null) return editPoint(level, user, s, end);
        if (s.slot != 0)
            throw Text.invalid("sableclevistest.bench.a_constraint_is_selected_click_new");
        if (s.shared != null) {
            created(
                    s,
                    service.create(
                            WandDirectory.newKey(), s.entry.apply(follower(level, s.shared, end))));
            return Text.get("sableclevistest.bench.created")
                    + s.slot
                    + Text.get("sableclevistest.bench.separate_slider");
        }
        if (s.first == null) {
            s.first = end;
            if (s.mode.welding())
                return end.isGround()
                        ? Text.get("sableclevistest.bench.then_click_a_weld_point_on")
                        : Text.get("sableclevistest.bench.click_another_weld_point_if_you");
            return s.modeLabel() + " · " + s.mode.prompt(false);
        }
        if (s.mode.spatial()) return route(level, s, end);
        Anchor a = s.first;
        if (a.isGround() && end.isGround())
            throw Text.invalid("sableclevistest.bench.cannot_connect_ground_to_ground_pick");
        if (Objects.equals(a.body(), end.body()))
            throw Text.invalid("sableclevistest.bench.pick_another_body_or_the_ground");
        if (s.mode == Mode.ATTRACT) {
            created(s, service.attract(WandDirectory.newKey(), a, end, s.options.pull()));
            return "#"
                    + s.slot
                    + " · "
                    + s.modeLabel()
                    + Text.get("sableclevistest.bench.releases_automatically_on_timeout_or_beyond");
        }
        if (s.mode == Mode.ASSEMBLE) {
            created(
                    s,
                    service.weld(
                            WandDirectory.newKey(), a, end, s.options.weld(), s.options.actions()));
            return "#"
                    + s.slot
                    + Text.get("sableclevistest.bench.weld_started")
                    + ProbeAxes.describe(s.options.axes());
        }
        if (s.mode.twoPoints()) return attachPoints(level, s, end);
        var key = WandDirectory.newKey();
        var ref =
                s.mode.sharedPivot()
                        ? service.connect(key, a, end, s.options.actions())
                        : service.create(
                                key,
                                s.entry.apply(
                                        Mode.loop(a, Mount.shared(a, end).alignedSecond(level))));
        created(s, ref);
        var joint = ref.request();
        return "#"
                + s.slot
                + " · "
                + s.modeLabel()
                + Text.get("sableclevistest.bench.submitted_use_clevis_status_to_check")
                + ProbeAxes.hint(joint);
    }

    private static Anchor.Pose worldPose(ServerLevel level, Anchor anchor, String missing) {
        return anchor.world(level).orElseThrow(() -> Text.state(missing));
    }

    private String editPoint(ServerLevel level, UUID user, Selection s, Anchor end) {
        var ticket = s.pick;
        s.pick = null;
        if (!ticket.matches(selected(user)))
            throw Text.invalid("sableclevistest.bench.the_joint_changed_pick_it_again");
        var target = ticket.request();
        var base = target.b().isGround() ? target.b() : target.a();
        var host = worldPose(level, base, "sableclevistest.bench.host_not_loaded");
        var picked = worldPose(level, end, "sableclevistest.bench.point_not_loaded");
        var local = host.frame().transformInverse(picked.point().sub(host.point()));
        var p = level.getServer().getPlayerList().getPlayer(user);
        if (p != null) RouteMessage.point(p, ticket.revision(), local);
        return Text.get("sableclevistest.bench.coordinates_picked_press_tab_to_return");
    }

    private String route(ServerLevel level, Selection s, Anchor end) {
        Anchor a = s.first;
        Joint route;
        if (s.middle != null)
            route = Joints.attach(level, a, end, SpatialPath.path(a, s.middle, s.mode));
        else if (Objects.equals(a.body(), end.body())) {
            if (a.point().distanceSquared(end.point()) < 1e-8)
                throw Text.invalid("sableclevistest.bench.end_cannot_be_the_same_point");
            s.middle = end;
            return Text.get("sableclevistest.bench.path_set_right_click_a_locator")
                    + s.entry.kind().label();
        } else {
            if (a.isGround()) throw Text.invalid("sableclevistest.bench.pick_the_end_point_on_the");
            var start = worldPose(level, a, "sableclevistest.bench.slider_not_loaded");
            var origin = end.atWorld(level, start);
            route = Joints.attach(level, origin, a, SpatialPath.path(origin, end, s.mode));
        }
        created(s, service.create(WandDirectory.newKey(), s.entry.apply(route.contacts(false))));
        return "#"
                + s.slot
                + Text.get("sableclevistest.bench.path_submitted_press_tab_single_management");
    }

    private String attachPoints(ServerLevel level, Selection s, Anchor end) {
        Joint joint;
        if (s.mode == Mode.ROPE) {
            var cable = Joints.ropeWithSlack(level, s.first, end, s.options.slack());
            joint = cable.rope(cable.rope().winch(s.options.winch()));
        } else {
            var start = worldPose(level, s.first, "sableclevistest.bench.a_not_loaded");
            var finish = worldPose(level, end, "sableclevistest.bench.b_not_loaded");
            double length = start.point().distance(finish.point());
            if (length < 1e-5)
                throw Text.invalid("sableclevistest.bench.pick_two_anchors_at_different_positions");
            joint =
                    s.mode == Mode.DISTANCE
                            ? Joints.distance(s.first, end, length)
                            : Joints.spring(s.first, end, length, 1000, 50);
        }
        created(s, service.create(WandDirectory.newKey(), joint));
        if (joint.rope() != null)
            return "#"
                    + s.slot
                    + " · "
                    + joint.rope().segments()
                    + Text.get("sableclevistest.bench.physical_rope_segments_use_reel_rope");
        if (joint.kind() == Joint.Kind.DISTANCE)
            return "#"
                    + s.slot
                    + Text.get("sableclevistest.bench.keep_distance")
                    + DecimalField.format(joint.distanceRange().min())
                    + Text.get("sableclevistest.bench.blocks_adjustable_in_single_management");
        return "#"
                + s.slot
                + Text.get("sableclevistest.bench.attached_adjust_settings_in_single_management");
    }

    JointRef require(UUID user) {
        var ref = selected(user);
        if (ref == null) throw Text.invalid("sableclevistest.bench.select_a_constraint_first");
        return ref;
    }

    JointRef selected(UUID user) {
        return directory.get(player(user).slot);
    }

    void edit(UUID user, UnaryOperator<Joint> op) {
        require(user).edit(op);
    }

    void remove(UUID user) {
        var ref = require(user);
        ref.remove();
        directory.choose(player(user), 0);
    }

    String clearBody(Selection s, long time, boolean confirm) {
        if (s.filter == null)
            throw Text.invalid("sableclevistest.bench.use_clevis_inspect_to_select_a");
        if (!confirm) {
            s.bodyPreview =
                    service.select(OWNER).bodies(Set.of(s.filter), JointSelection.Scope.ANY);
            s.bodyExpires = time + 600;
            return Text.get("sableclevistest.bench.the_selected_body_has")
                    + s.bodyPreview.size()
                    + Text.get(
                            "sableclevistest.bench.wand_constraints_use_clevis_clearbody_confirm");
        }
        if (s.bodyPreview == null || time > s.bodyExpires)
            throw Text.invalid("sableclevistest.bench.preview_first_with_clevis_clearbody");
        var preview = s.bodyPreview;
        s.bodyPreview = null;
        var result = preview.remove();
        directory.choose(s, 0);
        return Text.get("sableclevistest.bench.cleared")
                + result.applied()
                + Text.get("sableclevistest.area_session.skipped")
                + result.skipped()
                + Text.get("sableclevistest.area_session.failed")
                + result.failures().size();
    }

    static void expire(long now) {
        if (!UNREAD.isEmpty()) UNREAD.values().removeIf(p -> now > p.expires);
        if (!PURGES.isEmpty()) PURGES.values().removeIf(p -> now > p.expires);
    }

    private static Object actor(CommandSourceStack source) {
        return source.getEntity() == null
                ? List.of(source.getTextName(), source.getLevel().dimension(), source.getPosition())
                : source.getEntity().getUUID();
    }

    static String unread(CommandSourceStack source, boolean confirm) {
        var bench = get(source.getLevel());
        var actor = actor(source);
        var now = source.getServer().getTickCount();
        var preview = UNREAD.remove(actor);
        var slots = JointStorage.unread(bench.service, OWNER);
        if (!confirm) {
            if (slots.isEmpty()) return Text.get("sableclevistest.bench.unread_empty");
            UNREAD.put(actor, new Unread(now + 600, bench, slots));
            return Text.get("sableclevistest.bench.unread_preview")
                    .formatted(source.getLevel().dimension().location(), slots.size());
        }
        if (preview == null
                || preview.bench != bench
                || now > preview.expires
                || !preview.slots.equals(slots))
            throw Text.state("sableclevistest.bench.unread_expired");
        var backup = JointStorage.discardUnread(bench.service, OWNER, preview.slots);
        return Text.get("sableclevistest.bench.unread_done").formatted(slots.size(), backup);
    }

    static String purge(CommandSourceStack source, boolean confirm) {
        var actor = actor(source);
        var server = source.getServer();
        if (!confirm) {
            var targets = new ArrayList<Target>();
            for (var level : server.getAllLevels()) {
                var bench = get(level);
                if (bench.storeUnavailable)
                    throw new Text.StateFeedback(
                            Text.get("sableclevistest.bench.storage_unavailable_stopped_clearing")
                                    + level.dimension().location());
                targets.add(new Target(bench.service, bench.service.select(OWNER)));
            }
            PURGES.put(actor, new Purge(server.getTickCount() + 600, targets));
            int count = targets.stream().mapToInt(t -> t.selection.size()).sum();
            return Text.get("sableclevistest.bench.server_wide")
                    + count
                    + Text.get(
                            "sableclevistest.bench.wand_constraints_including_records_awaiting_load");
        }
        var preview = PURGES.remove(actor);
        if (preview == null || server.getTickCount() > preview.expires)
            throw Text.state("sableclevistest.bench.preview_first_with_clevis_purge");
        // Finish every dimension's backup before removing the first declaration.
        for (var target : preview.targets)
            if (target.selection.size() > 0) JointStorage.backup(target.service, OWNER);
        for (var level : server.getAllLevels())
            get(level).players.values().forEach(s -> s.area.stop());
        int done = 0, skipped = 0, failed = 0;
        for (var target : preview.targets) {
            var result = target.selection.remove();
            done += result.applied();
            skipped += result.skipped();
            failed += result.failures().size();
        }
        return Text.get("sableclevistest.bench.server_wide_cleanup")
                + done
                + Text.get("sableclevistest.area_session.skipped")
                + skipped
                + Text.get("sableclevistest.area_session.failed")
                + failed;
    }

    String links(UUID user) {
        var selected = require(user);
        var current =
                new ConnectionGraph.Edge(selected.key(), selected.request(), selected.phase());
        return BenchReport.describeLinks(
                ConnectionGraph.capture(service.owned(OWNER)), current, directory::number);
    }

    String list(UUID user) {
        return BenchReport.list(this, user);
    }

    String environment(ServerLevel level, UUID user) {
        return BenchReport.environment(this, level, user);
    }

    CollisionGroups.Status collisionStatus(JointRef ref) {
        return service.collisions(OWNER).status(ref);
    }

    String status(ServerLevel level, UUID user) {
        return BenchReport.status(this, level, user);
    }
}
