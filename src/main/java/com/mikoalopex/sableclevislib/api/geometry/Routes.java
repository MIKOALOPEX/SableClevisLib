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

/**
 * Immutable routing state for a path. {@code exits} holds dormant branch continuations keyed by the
 * stable UUID of the incoming segment. {@code skipped} holds the UUIDs of segments disabled from
 * the active path. The constructor copies both collections without validating them against a path.
 * Call {@link #validate(PathDefinition)} before relying on the routes.
 *
 * @param exits branch exits in selection order
 * @param skipped UUIDs of disabled segments
 */
public record Routes(List<Exit> exits, Set<UUID> skipped) {
    /** Routes with no exits and no skipped segments. */
    public static final Routes EMPTY = new Routes(List.of(), Set.of());

    /**
     * One dormant branch continuation. When selected, {@code tail} replaces every segment after the
     * segment identified by {@code at}. The constructor copies the tail and does not check UUIDs
     * against a path.
     *
     * @param at UUID of the incoming segment immediately before the continuation
     * @param tail non-empty continuation spans
     */
    public record Exit(UUID at, List<Segment> tail) {
        /**
         * Creates an exit and copies its tail.
         *
         * @param at UUID of the incoming segment immediately before the continuation
         * @param tail non-empty continuation spans
         * @throws NullPointerException if {@code at}, {@code tail}, or a tail element is null
         * @throws IllegalArgumentException if {@code tail} is empty
         */
        public Exit {
            Objects.requireNonNull(at);
            tail = List.copyOf(tail);
            if (tail.isEmpty())
                throw Diagnostic.invalid("empty_branch", "A branch cannot be empty");
        }
    }

    /**
     * Creates routing state and copies both collections without validating them against a path.
     *
     * @param exits branch exits in selection order
     * @param skipped UUIDs of disabled segments
     * @throws NullPointerException if {@code exits}, {@code skipped}, or a collection element is
     *     null
     */
    public Routes {
        exits = List.copyOf(exits);
        skipped = Set.copyOf(skipped);
    }

    /**
     * Checks these routes against a path. Empty routes return without inspecting {@code path}.
     *
     * @param path path to validate against, may be null only when these routes are empty
     * @throws NullPointerException if {@code path} is null when these routes are not empty
     * @throws IllegalArgumentException if segment UUIDs repeat across the path and exit tails, the
     *     combined segment count exceeds 4096, a skipped UUID does not exist, an exit attachment
     *     target is missing or skipped, or exit dependencies form a cycle
     */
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

    /**
     * Returns routes with one segment enabled or disabled. The UUID is not checked against a path.
     *
     * @param id segment UUID, may be null only when {@code skip} is false
     * @param skip true to add the UUID to {@code skipped}, false to remove it
     * @return new routes with the updated skip set
     * @throws NullPointerException if {@code skip} is true and {@code id} is null
     */
    public Routes skip(UUID id, boolean skip) {
        var copy = new HashSet<>(skipped);
        if (skip) copy.add(id);
        else copy.remove(id);
        return new Routes(exits, copy);
    }

    /**
     * Returns routes with one exit appended. The UUID is not checked against a path.
     *
     * @param at UUID of the incoming segment immediately before the continuation
     * @param tail non-empty continuation spans
     * @return new routes with the exit appended after existing exits
     * @throws NullPointerException if {@code at}, {@code tail}, or a tail element is null
     * @throws IllegalArgumentException if {@code tail} is empty
     */
    public Routes fork(UUID at, List<Segment> tail) {
        var copy = new ArrayList<>(exits);
        copy.add(new Exit(at, tail));
        return new Routes(copy, skipped);
    }

    /**
     * Removes one exit and re-enables every segment in its tail.
     *
     * @param index zero-based exit index
     * @return new routes without that exit and with its tail UUIDs removed from {@code skipped}
     * @throws IndexOutOfBoundsException if {@code index} is outside the exit range
     */
    public Routes remove(int index) {
        var copy = new ArrayList<>(exits);
        var disabled = new HashSet<>(skipped);
        for (var s : copy.remove(index).tail) disabled.remove(s.id());
        return new Routes(copy, disabled);
    }

    /**
     * Filters disabled spans out of a path. Exits are not applied.
     *
     * @param path path to filter, may be null only when {@code skipped} is empty
     * @return the same instance when {@code skipped} is empty, otherwise a new path with remaining
     *     spans in their original order and the same start and closure flag
     * @throws NullPointerException if {@code path} is null when {@code skipped} is not empty
     * @throws IllegalArgumentException if no span remains or the remaining spans do not preserve a
     *     closed loop
     */
    public PathDefinition active(PathDefinition path) {
        if (skipped.isEmpty()) return path;
        var list = path.segments().stream().filter(s -> !skipped.contains(s.id())).toList();
        if (list.isEmpty())
            throw Diagnostic.invalid("no_enabled_segment", "Enable at least one path segment");
        return new PathDefinition(path.start(), list, path.closed());
    }
}
