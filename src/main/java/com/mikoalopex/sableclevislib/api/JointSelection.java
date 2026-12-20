package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.BoundingBox3d;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * Server-thread preview of declarations captured from one Clevis service. Membership is fixed at
 * capture, filters return new previews over the same captured rows, and execution never expands the
 * set. Edits and removals only touch records whose live state still matches the captured state.
 */
public final class JointSelection {
    /**
     * Endpoint matching rule for body and anchor filters. An endpoint matches when it satisfies the
     * filter predicate.
     */
    public enum Scope {
        /** Both endpoints match. */
        INSIDE,
        /** Both endpoints match and neither endpoint is ground. */
        BOTH,
        /** At least one endpoint matches. */
        ANY,
        /** Neither endpoint is ground, both endpoints are known, and exactly one matches. */
        CROSSING,
        /** The declaration is grounded and at least one endpoint matches. */
        GROUND
    }

    /**
     * One captured declaration with the state observed at capture. Later changes are detected by
     * comparing the live reference with this captured item.
     *
     * @param key declaration key at capture
     * @param joint captured request
     * @param phase phase at capture
     * @param loaded whether both endpoints were loaded at capture
     * @param exclusions independent collision batch identifiers at capture
     */
    public record Item(
            Clevis.Key key, Joint joint, Phase phase, boolean loaded, Set<UUID> exclusions) {
        /**
         * Returns whether either endpoint is ground.
         *
         * @return {@code true} when one endpoint is ground
         */
        public boolean grounded() {
            return joint.a().isGround() || joint.b().isGround();
        }

        /**
         * Returns whether the declaration connects the two supplied body identifiers in either
         * order. A {@code null} argument denotes ground.
         *
         * @param a body UUID or {@code null} for ground
         * @param b body UUID or {@code null} for ground
         * @return {@code true} when the endpoints match in either order
         */
        public boolean between(UUID a, UUID b) {
            return Objects.equals(a, joint.a().body()) && Objects.equals(b, joint.b().body())
                    || Objects.equals(b, joint.a().body()) && Objects.equals(a, joint.b().body());
        }
    }

    /**
     * Outcome of an edit or removal pass.
     *
     * @param applied number of records whose edit or removal was submitted without error
     * @param skipped number of captured records skipped because their live state changed
     * @param failures per-record failures keyed by declaration key
     */
    public record Result(int applied, int skipped, Map<Clevis.Key, Diagnostic> failures) {}

    private record Captured(JointRef ref, Item item) {}

    private final ServerLevel level;
    private final Clevis service;
    private final List<Captured> rows;

    private JointSelection(Clevis service, ServerLevel level, List<Captured> rows) {
        this.service = service;
        this.level = level;
        this.rows = rows;
    }

    static JointSelection owned(Clevis service, ServerLevel level, ResourceLocation owner) {
        var rows =
                service.owned(Objects.requireNonNull(owner)).stream()
                        .map(
                                ref ->
                                        new Captured(
                                                ref,
                                                new Item(
                                                        ref.key(),
                                                        ref.request(),
                                                        ref.phase(),
                                                        service.loaded(ref),
                                                        ref.exclusions())))
                        .toList();
        return new JointSelection(service, level, rows);
    }

    JointSelection collisionRecords(Clevis expected, ResourceLocation owner) {
        if (service != expected)
            throw Diagnostic.invalid(
                    "foreign_scope", "Selection scope comes from another dimension");
        return new JointSelection(
                service,
                level,
                rows.stream()
                        .filter(
                                row ->
                                        row.item.key.owner().equals(owner)
                                                && !row.ref.temporary()
                                                && row.item.joint.rope() == null)
                        .toList());
    }

    /**
     * Returns the captured items in capture order. The list is immutable.
     *
     * @return immutable list of captured items
     */
    public List<Item> items() {
        return rows.stream().map(Captured::item).toList();
    }

    /**
     * Returns the number of captured items.
     *
     * @return captured item count
     */
    public int size() {
        return rows.size();
    }

    /**
     * Returns a new preview containing only captured items for which the predicate returns {@code
     * true}. The predicate is evaluated against each captured item and must not mutate the service.
     *
     * @param predicate filter over captured items, never {@code null}
     * @return new preview with matching items
     * @throws NullPointerException if predicate is {@code null}
     */
    public JointSelection where(Predicate<Item> predicate) {
        return new JointSelection(
                service, level, rows.stream().filter(row -> predicate.test(row.item)).toList());
    }

    /**
     * Returns the identifiers of non-removed bodies whose bounds intersect a world-space box. The
     * query uses the level's sub-level container, and each returned identifier is unique. The box
     * uses world coordinates in blocks.
     *
     * @param level server level holding the sub-level container, never {@code null}
     * @param box world-space query box, never {@code null}
     * @return immutable set of body UUIDs intersecting the box
     * @throws IllegalStateException if called off the server thread or when the sub-level container
     *     is not ready
     * @throws NullPointerException if level or box is {@code null}
     */
    public static Set<UUID> bodiesIn(ServerLevel level, AABB box) {
        if (!level.getServer().isSameThread())
            throw Diagnostic.state("server_thread", "Server thread required");
        var container = SubLevelContainer.getContainer(level);
        if (container == null)
            throw Diagnostic.state("world_not_ready", "Physics world is not ready yet");
        var ids = new HashSet<UUID>();
        for (var body : container.queryIntersecting(new BoundingBox3d(box))) {
            if (!body.isRemoved()) ids.add(body.getUniqueId());
        }
        return Set.copyOf(ids);
    }

    /**
     * Filters captured declarations by body membership in {@code ids}. A body endpoint matches when
     * its UUID is in the set. A ground endpoint matches only for {@link Scope#INSIDE} and otherwise
     * does not match. Duplicate identifiers are ignored.
     *
     * @param ids selected body UUIDs, never {@code null} or containing {@code null}
     * @param scope endpoint matching rule, never {@code null}
     * @return new preview with matching captured declarations
     * @throws NullPointerException if ids or scope is {@code null}, or if ids contains {@code null}
     */
    public JointSelection bodies(Collection<UUID> ids, Scope scope) {
        var selected = Set.copyOf(ids);
        // A ground end has no body UUID. INSIDE requires all movable endpoints to be selected.
        return endpoints(
                anchor ->
                        anchor.isGround()
                                ? scope == Scope.INSIDE
                                : selected.contains(anchor.body()),
                scope);
    }

    /**
     * Filters captured declarations by the current world positions of their anchors. An anchor
     * whose body is unloaded is unknown and never matches, and ground anchors use their fixed world
     * point. The box is inclusive and uses world coordinates in blocks.
     *
     * @param box world-space query box, never {@code null}
     * @param scope endpoint matching rule, never {@code null}
     * @return new preview with matching captured declarations
     * @throws NullPointerException if box or scope is {@code null}
     */
    public JointSelection anchors(AABB box, Scope scope) {
        return endpoints(
                anchor ->
                        anchor.world(level)
                                .map(
                                        p -> {
                                            var v = p.point();
                                            return v.x >= box.minX
                                                    && v.x <= box.maxX
                                                    && v.y >= box.minY
                                                    && v.y <= box.maxY
                                                    && v.z >= box.minZ
                                                    && v.z <= box.maxZ;
                                        })
                                .orElse(null),
                scope);
    }

    private JointSelection endpoints(Function<Anchor, Boolean> hit, Scope scope) {
        return where(
                row -> {
                    Boolean a = hit.apply(row.joint.a()), b = hit.apply(row.joint.b());
                    boolean first = Boolean.TRUE.equals(a), second = Boolean.TRUE.equals(b);
                    return switch (scope) {
                        case ANY -> first || second;
                        case INSIDE -> first && second;
                        case BOTH -> !row.grounded() && first && second;
                        case CROSSING ->
                                !row.grounded() && a != null && b != null && first != second;
                        case GROUND -> row.grounded() && (first || second);
                    };
                });
    }

    /**
     * Submits an edit to each captured record whose live state still matches its captured item.
     * Matching requires the same live reference, request identity, phase, loaded state and
     * collision batches. Records that changed after capture are skipped. The edit function must be
     * pure, must return a non-null request and must not mutate the service.
     *
     * <p>Call on the server thread outside a physics step. Inside a physics step, each matching
     * edit is recorded as a failure. Per-record {@link IllegalArgumentException} and {@link
     * IllegalStateException} failures are collected in the result, while other exceptions propagate
     * and stop the pass. An off-thread or closed-service record lookup throws {@link
     * IllegalStateException}.
     *
     * @param edit pure function from the current request to a replacement request, never {@code
     *     null}
     * @return summary of applied, skipped and failed records
     * @throws NullPointerException if edit is {@code null} or returns {@code null}
     * @throws IllegalStateException if a live-state lookup runs off the server thread or on an
     *     inactive service
     */
    public Result edit(UnaryOperator<Joint> edit) {
        return apply(Objects.requireNonNull(edit));
    }

    /**
     * Removes each captured record whose live state still matches its captured item. Records that
     * changed after capture are skipped. Per-record failures are collected in the result.
     *
     * <p>Call on the server thread outside a physics step. Inside a physics step, each matching
     * removal is recorded as a failure. An off-thread or closed-service record lookup throws {@link
     * IllegalStateException}.
     *
     * @return summary of applied, skipped and failed records
     * @throws IllegalStateException if a live-state lookup runs off the server thread or on an
     *     inactive service
     */
    public Result remove() {
        return apply(null);
    }

    private Result apply(UnaryOperator<Joint> edit) {
        int done = 0, skipped = 0;
        var errors = new LinkedHashMap<Clevis.Key, Diagnostic>();
        for (var row : rows) {
            var ref = row.ref;
            var old = row.item;
            if (service.find(old.key).orElse(null) != ref
                    || ref.request() != old.joint
                    || ref.phase() != old.phase
                    || service.loaded(ref) != old.loaded
                    || !ref.exclusions().equals(old.exclusions)) {
                skipped++;
                continue;
            }
            try {
                if (edit == null) ref.remove();
                else ref.edit(edit);
                done++;
            } catch (IllegalStateException | IllegalArgumentException e) {
                errors.put(old.key, Diagnostic.from(e));
            }
        }
        return new Result(done, skipped, Map.copyOf(errors));
    }
}
