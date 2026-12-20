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

/** A server-thread preview. Membership is fixed at capture; execution never expands it. */
public final class JointSelection {
    public enum Scope {
        INSIDE,
        BOTH,
        ANY,
        CROSSING,
        GROUND
    }

    public record Item(
            Clevis.Key key, Joint joint, Phase phase, boolean loaded, Set<UUID> exclusions) {
        public boolean grounded() {
            return joint.a().isGround() || joint.b().isGround();
        }

        public boolean between(UUID a, UUID b) {
            return Objects.equals(a, joint.a().body()) && Objects.equals(b, joint.b().body())
                    || Objects.equals(b, joint.a().body()) && Objects.equals(a, joint.b().body());
        }
    }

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

    public List<Item> items() {
        return rows.stream().map(Captured::item).toList();
    }

    public int size() {
        return rows.size();
    }

    public JointSelection where(Predicate<Item> predicate) {
        return new JointSelection(
                service, level, rows.stream().filter(row -> predicate.test(row.item)).toList());
    }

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

    /** A missing anchor is unknown, never an outside point or an implicit ground end. */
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

    /** Offers only the original entries that still match. Supply a pure edit function. */
    public Result edit(UnaryOperator<Joint> edit) {
        return apply(Objects.requireNonNull(edit));
    }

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
