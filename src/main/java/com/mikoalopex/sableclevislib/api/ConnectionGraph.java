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
 * handles or live references are retained. Capture again after edits or a state change. This is
 * connectivity of declarations, not a solver island or a promise of transmitted force.
 */
public final class ConnectionGraph {
    public record Edge(Clevis.Key key, Joint joint, Phase phase) {
        public Edge {
            Objects.requireNonNull(key);
            Objects.requireNonNull(joint);
            Objects.requireNonNull(phase);
        }

        public UUID first() {
            return joint.a().body();
        }

        public UUID second() {
            return joint.b().body();
        }

        /** A free pair with only a contact setting must not join two mechanisms. */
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

    /** Ground terminates traversal. A body with no participating edges is a singleton. */
    public record Component(Set<UUID> bodies, List<Edge> edges, boolean grounded) {
        public Component {
            bodies = Set.copyOf(bodies);
            edges = List.copyOf(edges);
        }
    }

    private final Map<UUID, List<Edge>> incident = new HashMap<>();

    /** Capture on the server thread. The caller chooses which owners or slots are visible. */
    public static ConnectionGraph capture(Collection<JointRef> refs) {
        var edges = new ArrayList<Edge>(refs.size());
        for (var ref : refs) edges.add(new Edge(ref.key(), ref.request(), ref.phase()));
        return new ConnectionGraph(edges);
    }

    /** Accepts detached data as well. Keys must be unique, and endpoints must share a dimension. */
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

    /** All non-removed declarations on a body, including waiting, failed and contact-only pairs. */
    public List<Edge> touching(UUID body) {
        return incident.getOrDefault(
                Diagnostic.require(body, "body_required", "Expected a body"), List.of());
    }

    /** Order independent. One null endpoint denotes ground. */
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
     * Traverse active movement constraints only. Multiple slots between two bodies stay distinct.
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
