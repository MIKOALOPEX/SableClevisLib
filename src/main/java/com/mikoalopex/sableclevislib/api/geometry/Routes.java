package com.mikoalopex.sableclevislib.api.geometry;

import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Segment;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** Dormant continuations keyed by the incoming segment's stable endpoint. */
public record Routes(List<Exit> exits, Set<UUID> skipped) {
    public static final Routes EMPTY = new Routes(List.of(), Set.of());

    public record Exit(UUID at, List<Segment> tail) {
        public Exit {
            Objects.requireNonNull(at);
            tail = List.copyOf(tail);
            if (tail.isEmpty())
                throw Diagnostic.invalid("empty_branch", "A branch cannot be empty");
        }
    }

    public Routes {
        exits = List.copyOf(exits);
        skipped = Set.copyOf(skipped);
    }

    public void validate(PathDefinition path) {
        if (exits.isEmpty() && skipped.isEmpty()) return;
        var owner = new HashMap<UUID, Integer>();
        for (var segment : path.segments()) owner.put(segment.id(), -1);
        for (int i = 0; i < exits.size(); i++) {
            for (var s : exits.get(i).tail)
                if (owner.put(s.id(), i) != null || owner.size() > 4096)
                    throw Diagnostic.invalid(
                            "segment_ids", "Segment IDs conflict or there are too many segments");
        }
        if (!owner.keySet().containsAll(skipped))
            throw Diagnostic.invalid("disabled_segment_missing", "A disabled segment is missing");
        var visited = new int[exits.size()];
        for (int i = 0; i < exits.size(); i++) {
            int j = i;
            while (j >= 0) {
                if (visited[j] == i + 1)
                    throw Diagnostic.invalid("branch_cycle", "Branch references form a loop");
                if (visited[j] != 0) break;
                visited[j] = i + 1;
                UUID node = exits.get(j).at;
                Integer next = owner.get(node);
                if (next == null || skipped.contains(node))
                    throw Diagnostic.invalid(
                            "branch_dependencies", "Resolve branches on the node first");
                j = next;
            }
        }
    }

    public Routes skip(UUID id, boolean skip) {
        var copy = new HashSet<>(skipped);
        if (skip) copy.add(id);
        else copy.remove(id);
        return new Routes(exits, copy);
    }

    public Routes fork(UUID at, List<Segment> tail) {
        var copy = new ArrayList<>(exits);
        copy.add(new Exit(at, tail));
        return new Routes(copy, skipped);
    }

    public Routes remove(int index) {
        var copy = new ArrayList<>(exits);
        var disabled = new HashSet<>(skipped);
        for (var s : copy.remove(index).tail) disabled.remove(s.id());
        return new Routes(copy, disabled);
    }

    public PathDefinition active(PathDefinition path) {
        if (skipped.isEmpty()) return path;
        var list = path.segments().stream().filter(s -> !skipped.contains(s.id())).toList();
        if (list.isEmpty())
            throw Diagnostic.invalid("no_enabled_segment", "Enable at least one path segment");
        return new PathDefinition(path.start(), list, path.closed());
    }
}
