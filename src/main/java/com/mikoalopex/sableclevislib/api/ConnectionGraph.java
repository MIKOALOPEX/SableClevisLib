package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable snapshot of an explicitly selected set of Clevis declarations in one level. No native
 * handles or live references are retained. Capture on the server thread and capture again after
 * edits or a state change. This is connectivity of declarations, not a solver island or a promise
 * of transmitted force.
 */
public final class ConnectionGraph {
    /**
     * One captured declaration. The endpoints and their body identifiers come from {@code joint}.
     *
     * @param key declaration key
     * @param joint captured request
     * @param phase phase at capture time
     */
    public record Edge(Clevis.Key key, Joint joint, Phase phase) {
        /**
         * Creates an edge and validates its components.
         *
         * @param key declaration key, never {@code null}
         * @param joint captured request, never {@code null}
         * @param phase captured phase, never {@code null}
         * @throws NullPointerException if any component is {@code null}
         */
        public Edge {
            Objects.requireNonNull(key);
            Objects.requireNonNull(joint);
            Objects.requireNonNull(phase);
        }

        /**
         * Returns the body identifier of the first endpoint.
         *
         * @return first body UUID, or {@code null} for a ground endpoint
         */
        public UUID first() {
            return joint.a().body();
        }

        /**
         * Returns the body identifier of the second endpoint.
         *
         * @return second body UUID, or {@code null} for a ground endpoint
         */
        public UUID second() {
            return joint.b().body();
        }

        /**
         * Returns whether this declaration participates in component traversal. Only active
         * declarations join. A free or generic declaration joins only when it locks at least one
         * axis or defines at least one limit or drive. Other kinds join while active. A contact
         * setting alone does not join a free or generic pair.
         *
         * @return {@code true} when the edge connects its endpoints for traversal
         */
        public boolean joins() {
            if (phase != Phase.ACTIVE) return false;
            return switch (joint.kind()) {
                case FREE, GENERIC ->
                        !joint.locked().isEmpty()
                                || !joint.limits().isEmpty()
                                || !joint.drives().isEmpty();
                default -> true;
            };
        }
    }

    /**
     * Immutable connected component produced by {@link ConnectionGraph#component(UUID)}. The body
     * set excludes ground, the edge list holds only participating declarations, and {@code
     * grounded} is true when traversal reached a ground endpoint. A body with no participating
     * edges forms a singleton component.
     *
     * @param bodies non-ground body UUIDs in the component
     * @param edges participating declarations discovered by traversal
     * @param grounded whether any traversed declaration reaches ground
     */
    public record Component(Set<UUID> bodies, List<Edge> edges, boolean grounded) {
        /**
         * Creates an immutable component snapshot. The body set and edge list are copied.
         *
         * @param bodies non-ground body UUIDs, never {@code null} or containing {@code null}
         * @param edges participating declarations, never {@code null} or containing {@code null}
         * @param grounded whether traversal reached ground
         * @throws NullPointerException if bodies or edges is {@code null}, or if either contains a
         *     {@code null} element
         */
        public Component {
            bodies = Set.copyOf(bodies);
            edges = List.copyOf(edges);
        }
    }

    private final Map<UUID, List<Edge>> incident = new HashMap<>();

    /**
     * Captures edges for the supplied references. The caller chooses which owners or slots are
     * visible. Call on the server thread. Each reference contributes its key, current request and
     * phase. Removed references are validated but are omitted from indexed queries.
     *
     * @param refs references to capture, with unique keys in one dimension
     * @return a new connection graph
     * @throws IllegalArgumentException if two references have the same key or the references span
     *     more than one dimension
     * @throws NullPointerException if refs or any reference is {@code null}
     */
    public static ConnectionGraph capture(Collection<JointRef> refs) {
        var edges = new ArrayList<Edge>(refs.size());
        for (var ref : refs) edges.add(new Edge(ref.key(), ref.request(), ref.phase()));
        return new ConnectionGraph(edges);
    }

    /**
     * Creates a graph from detached edge data. All edges must share one dimension and have unique
     * keys. Edges in the removed phase are validated but omitted from indexed queries.
     *
     * @param edges edges to index, never {@code null}
     * @throws IllegalArgumentException if a key is duplicated or the edges span more than one
     *     dimension
     * @throws NullPointerException if edges or any edge is {@code null}
     */
    public ConnectionGraph(Collection<Edge> edges) {
        var keys = new HashSet<Clevis.Key>();
        String dimension = null;
        for (var edge : edges) {
            if (!keys.add(edge.key()))
                throw Diagnostic.invalid("duplicate_key", "Duplicate key %s", edge.key());
            if (dimension == null) dimension = edge.joint().a().dimension();
            if (!dimension.equals(edge.joint().a().dimension()))
                throw Diagnostic.invalid("mixed_dimensions", "Mixed dimensions");
            if (edge.phase() == Phase.REMOVED) continue;
            index(edge.first(), edge);
            index(edge.second(), edge);
        }
        incident.replaceAll((id, list) -> List.copyOf(list));
    }

    private void index(UUID id, Edge edge) {
        if (id != null) incident.computeIfAbsent(id, ignored -> new ArrayList<>()).add(edge);
    }

    /**
     * Returns every non-removed declaration that touches the supplied body, including waiting,
     * failed, non-joining and contact-only declarations. A body with no captured declarations
     * returns an empty list.
     *
     * @param body body UUID, never {@code null}
     * @return unmodifiable list of touching edges
     * @throws IllegalArgumentException if body is {@code null}
     */
    public List<Edge> touching(UUID body) {
        return incident.getOrDefault(
                Diagnostic.require(body, "body_required", "Expected a body"), List.of());
    }

    /**
     * Returns every non-removed declaration between two endpoints, in either endpoint order. One
     * {@code null} endpoint denotes ground. The result is independent of endpoint order.
     *
     * @param a first body UUID, or {@code null} for ground
     * @param b second body UUID, or {@code null} for ground
     * @return unmodifiable list of matching edges
     * @throws IllegalArgumentException if both endpoints are equal, including when both are {@code
     *     null}
     */
    public List<Edge> between(UUID a, UUID b) {
        if (Objects.equals(a, b))
            throw Diagnostic.invalid("identical_endpoints", "Expected distinct endpoints");
        return touching(a == null ? b : a).stream()
                .filter(
                        e ->
                                (Objects.equals(e.first(), a) && Objects.equals(e.second(), b))
                                        || (Objects.equals(e.first(), b)
                                                && Objects.equals(e.second(), a)))
                .toList();
    }

    /**
     * Traverses active declarations that join according to {@link Edge#joins()}. The returned
     * component contains the starting body even when no edge participates, excludes ground from its
     * body set, and records whether traversal reached ground. Multiple declarations between the
     * same two bodies remain distinct edges.
     *
     * @param start starting body UUID, never {@code null}
     * @return the connected component containing start
     * @throws IllegalArgumentException if start is {@code null}
     */
    public Component component(UUID start) {
        var bodies = new HashSet<UUID>();
        var edges = new ArrayList<Edge>();
        var visited = new HashSet<Clevis.Key>();
        var queue = new ArrayDeque<UUID>();
        queue.add(Diagnostic.require(start, "ground_start", "Ground cannot be a starting body"));
        bodies.add(start);
        boolean grounded = false;
        while (!queue.isEmpty()) {
            var body = queue.removeFirst();
            for (var edge : touching(body)) {
                if (!edge.joins() || !visited.add(edge.key())) continue;
                edges.add(edge);
                var other = body.equals(edge.first()) ? edge.second() : edge.first();
                if (other == null) grounded = true;
                else if (bodies.add(other)) queue.addLast(other);
            }
        }
        return new Component(bodies, edges, grounded);
    }
}
