package com.mikoalopex.sableclevislib.api.geometry;

import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.DoubleFunction;

/**
 * Immutable path definition in the host anchor frame. Coordinates use blocks. The path starts at
 * {@code start} and visits each segment in order. The start of a segment is {@code start} for the
 * first segment and the previous segment's end for every later segment, so adjacent spans share a
 * node. Instances copy the segment list and are safe to share for concurrent reads. Arc geometry is
 * validated when evaluated or compiled, not at construction.
 *
 * @param start path start in the authoring frame
 * @param segments 1 through 4096 spans with unique UUIDs
 * @param closed true when the last span must end within 1e-7 blocks of the start
 */
public record PathDefinition(Point start, List<Segment> segments, boolean closed) {
    /**
     * Immutable point in the authoring frame. Coordinates use blocks.
     *
     * @param x x coordinate in blocks
     * @param y y coordinate in blocks
     * @param z z coordinate in blocks
     */
    public record Point(double x, double y, double z) {
        /** The origin point. */
        public static final Point ZERO = new Point(0, 0, 0);

        /**
         * Creates a point from authoring coordinates.
         *
         * @param x x coordinate in blocks
         * @param y y coordinate in blocks
         * @param z z coordinate in blocks
         * @throws IllegalArgumentException if any coordinate is non-finite or its magnitude exceeds
         *     1e6 blocks
         */
        public Point {
            if (!Double.isFinite(x + y + z)
                    || Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) > 1e6)
                throw Diagnostic.invalid("coordinate", "Invalid coordinate");
        }

        /**
         * Creates a point from a vector.
         *
         * @param v vector whose x, y, and z components are the point coordinates in blocks
         * @throws NullPointerException if {@code v} is null
         * @throws IllegalArgumentException if any coordinate is non-finite or its magnitude exceeds
         *     1e6 blocks
         */
        public Point(Vector3dc v) {
            this(v.x(), v.y(), v.z());
        }

        /**
         * Returns a mutable vector with the same coordinates.
         *
         * @return a new vector in blocks
         */
        public Vector3d vector() {
            return new Vector3d(x, y, z);
        }

        /**
         * Returns this point translated by a vector.
         *
         * @param v offset in blocks
         * @return a new point at the translated coordinates
         * @throws NullPointerException if {@code v} is null
         * @throws IllegalArgumentException if the translated coordinates are outside the supported
         *     range
         */
        public Point shift(Vector3dc v) {
            return new Point(vector().add(v));
        }
    }

    /** Geometry of a path span. */
    public enum Kind {
        /** Straight span from the segment start to its end, without control points. */
        LINE,
        /** Circular span through the segment start, the first control point, and the end. */
        ARC,
        /** Cubic Bezier span from the segment start to its end, with two control handles. */
        BEZIER
    }

    /**
     * One immutable authoring span with a stable UUID. The span starts at the previous endpoint, or
     * at the path start for the first span, and ends at {@code end}. A LINE span uses no control
     * points. An ARC span uses {@code first} as a point on the arc. A BEZIER span uses {@code
     * first} and {@code second} as cubic control points. Unused controls are normalized to null.
     *
     * @param id stable segment identifier
     * @param kind geometry of the span
     * @param end endpoint in the authoring frame
     * @param first through point for ARC or first control point for BEZIER, null for LINE
     * @param second second control point for BEZIER, null otherwise
     */
    public record Segment(UUID id, Kind kind, Point end, Point first, Point second) {
        /**
         * Creates a span and normalizes unused controls to null.
         *
         * @param id stable segment identifier
         * @param kind geometry of the span
         * @param end endpoint in the authoring frame
         * @param first through point for ARC or first control point for BEZIER, ignored for LINE
         * @param second second control point for BEZIER, ignored otherwise
         * @throws NullPointerException if {@code id}, {@code kind}, {@code end}, the required first
         *     control point, or the required second control point is null
         */
        public Segment {
            Objects.requireNonNull(id);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(end);
            if (kind != Kind.LINE) Objects.requireNonNull(first);
            if (kind == Kind.BEZIER) Objects.requireNonNull(second);
            if (kind == Kind.LINE) first = null;
            if (kind != Kind.BEZIER) second = null;
        }

        /**
         * Creates a straight span with a random UUID.
         *
         * @param end endpoint in the authoring frame
         * @return a new LINE segment ending at {@code end}
         * @throws NullPointerException if {@code end} is null
         */
        public static Segment line(Point end) {
            return new Segment(UUID.randomUUID(), Kind.LINE, end, null, null);
        }

        /**
         * Creates a circular span with a random UUID. Collinearity is checked when the arc is
         * evaluated.
         *
         * @param through point on the circular arc
         * @param end endpoint in the authoring frame
         * @return a new ARC segment
         * @throws NullPointerException if {@code through} or {@code end} is null
         */
        public static Segment arc(Point through, Point end) {
            return new Segment(UUID.randomUUID(), Kind.ARC, end, through, null);
        }

        /**
         * Creates a cubic Bezier span with a random UUID.
         *
         * @param first first control point
         * @param second second control point
         * @param end endpoint in the authoring frame
         * @return a new BEZIER segment
         * @throws NullPointerException if any argument is null
         */
        public static Segment bezier(Point first, Point second, Point end) {
            return new Segment(UUID.randomUUID(), Kind.BEZIER, end, first, second);
        }

        /**
         * Returns a copy of this span with a new endpoint.
         *
         * @param p new endpoint in the authoring frame
         * @return a new span with the same ID, kind, and control points
         * @throws NullPointerException if {@code p} is null
         */
        public Segment at(Point p) {
            return new Segment(id, kind, p, first, second);
        }

        /**
         * Replaces one control point of this span.
         *
         * @param n 1 for the ARC through point or BEZIER first control point, 2 for the BEZIER
         *     second control point
         * @param p replacement control point
         * @return a new span with the same ID, kind, and endpoint
         * @throws IllegalArgumentException if the span kind has no handle {@code n}
         * @throws NullPointerException if {@code p} is null for a valid handle
         */
        public Segment handle(int n, Point p) {
            if (n == 1 && kind != Kind.LINE) return new Segment(id, kind, end, p, second);
            if (n == 2 && kind == Kind.BEZIER) return new Segment(id, kind, end, first, p);
            throw Diagnostic.invalid("unknown_control", "Unknown control point");
        }
    }

    /**
     * Creates a validated path definition and copies the segment list.
     *
     * @param start path start in the authoring frame
     * @param segments 1 through 4096 spans with unique UUIDs
     * @param closed true when the last span must end within 1e-7 blocks of the start
     * @throws NullPointerException if {@code start}, {@code segments}, or a segment element is null
     * @throws IllegalArgumentException if the segment count is outside 1 through 4096, a UUID
     *     repeats, or a closed path does not end at its start
     */
    public PathDefinition {
        Objects.requireNonNull(start);
        segments = List.copyOf(segments);
        if (segments.isEmpty() || segments.size() > 4096)
            throw Diagnostic.invalid("segment_count", "Expected 1..4096 segments");
        var ids = new HashSet<UUID>();
        for (var s : segments)
            if (!ids.add(s.id)) throw Diagnostic.invalid("duplicate_segment", "Duplicate segment");
        if (closed && start.vector().distance(segments.getLast().end.vector()) > 1e-7)
            throw Diagnostic.invalid("loop_endpoints", "Closed path endpoints must coincide");
    }

    /**
     * Creates an open path with one straight span. The endpoints may coincide.
     *
     * @param a start in the authoring frame
     * @param b end in the authoring frame
     * @return an open path from {@code a} to {@code b}
     * @throws NullPointerException if {@code a} or {@code b} is null
     */
    public static PathDefinition between(Point a, Point b) {
        return new PathDefinition(a, List.of(Segment.line(b)), false);
    }

    /**
     * Creates a circular arc at the local origin. The local axes are orthonormal. The arc starts at
     * {@link Point#ZERO} with its initial tangent along the positive x axis, lies in the local XY
     * plane when {@code horizontal} is false or in the local XZ plane when true, and the sign of
     * {@code angle} selects the side of the bend. A sweep with magnitude {@code 2 * Math.PI}
     * produces a closed path made of two editable semicircular spans. Any other nonzero sweep
     * produces one open ARC span.
     *
     * @param radius positive finite radius in blocks
     * @param angle signed sweep in radians, nonzero and with magnitude at most {@code 2 * Math.PI}
     * @param horizontal true for the local XZ plane, false for the local XY plane
     * @return a new path starting at the origin, closed only for a full turn
     * @throws IllegalArgumentException if the radius or angle is invalid or generated points exceed
     *     the supported coordinate range
     */
    public static PathDefinition arc(double radius, double angle, boolean horizontal) {
        if (!(radius > 0) || angle == 0 || !Double.isFinite(angle) || Math.abs(angle) > 2 * Math.PI)
            throw Diagnostic.invalid("invalid_arc", "Invalid arc");
        DoubleFunction<Point> at =
                t -> {
                    double a = t * Math.abs(angle),
                            side = Math.copySign(radius * (1 - Math.cos(a)), angle);
                    return new Point(
                            radius * Math.sin(a), horizontal ? 0 : side, horizontal ? side : 0);
                };
        if (Math.abs(angle) == 2 * Math.PI)
            return new PathDefinition(
                    Point.ZERO,
                    List.of(
                            Segment.arc(at.apply(.25), at.apply(.5)),
                            Segment.arc(at.apply(.75), Point.ZERO)),
                    true);
        return new PathDefinition(
                Point.ZERO, List.of(Segment.arc(at.apply(.5), at.apply(1))), false);
    }

    /**
     * Returns an authoring node.
     *
     * @param index node index in 0 through {@code segments.size()}, where 0 is the path start and a
     *     positive index is the end of the segment before it
     * @return the node point in the authoring frame
     * @throws IndexOutOfBoundsException if {@code index} is outside the valid node range
     */
    public Point from(int index) {
        return index == 0 ? start : segments.get(index - 1).end;
    }

    /**
     * Returns a new open path with one span appended.
     *
     * @param s span to append, with a UUID unique in the resulting path
     * @return a new open path containing the original spans followed by {@code s}
     * @throws NullPointerException if {@code s} is null
     * @throws IllegalArgumentException if the segment count would exceed 4096 or the UUID repeats
     */
    public PathDefinition append(Segment s) {
        var list = new ArrayList<>(segments);
        list.add(s);
        return new PathDefinition(start, list, false);
    }

    /**
     * Replaces one span. On a closed path, replacing the last span moves the path start to the
     * replacement endpoint so the loop remains closed.
     *
     * @param index zero-based span index
     * @param s replacement span, with a UUID not already used by another span
     * @return a new path with the span at {@code index} replaced
     * @throws IndexOutOfBoundsException if {@code index} is outside the span range
     * @throws NullPointerException if {@code s} is null
     * @throws IllegalArgumentException if the UUID repeats another span
     */
    public PathDefinition replace(int index, Segment s) {
        var list = new ArrayList<>(segments);
        list.set(index, s);
        return new PathDefinition(closed && index == list.size() - 1 ? s.end : start, list, closed);
    }

    /**
     * Moves one authoring node. On a closed path, node 0 and the final node are the same seam, so
     * moving either moves both endpoints.
     *
     * @param node node index where 0 is the path start and a positive index is the end of the
     *     segment before it. Non-positive values address node 0.
     * @param p new node position in the authoring frame
     * @return a new path with the node moved
     * @throws NullPointerException if {@code p} is null
     * @throws IndexOutOfBoundsException if {@code node} is greater than the segment count
     */
    public PathDefinition moveNode(int node, Point p) {
        if (node > 0) return replace(node - 1, segments.get(node - 1).at(p));
        if (closed) return replace(segments.size() - 1, segments.getLast().at(p));
        return new PathDefinition(p, segments, false);
    }

    /**
     * Aligns the adjacent Bezier control point at the shared endpoint. The neighbor is the previous
     * span for handle 1 and the next span for handle 2, wrapping around a closed path.
     *
     * @param i zero-based index of the Bezier span whose control point is kept
     * @param handle 1 for the first control point at the span start or 2 for the second control
     *     point at the span end
     * @param mirror true to reflect the current control point through the shared node, preserving
     *     its length, or false to align the adjacent control point in the opposite direction while
     *     keeping its current distance from the node
     * @return a new path with the adjacent control point replaced
     * @throws IndexOutOfBoundsException if {@code i} is outside the span range
     * @throws IllegalArgumentException if the selected span or its neighbor is not BEZIER, {@code
     *     handle} is not 1 or 2, the open path has no neighbor at that end, or the current control
     *     point coincides with the shared node
     */
    public PathDefinition align(int i, int handle, boolean mirror) {
        Segment current = segments.get(i);
        if (current.kind != Kind.BEZIER || (handle != 1 && handle != 2))
            throw Diagnostic.invalid("bezier_handle", "Select a Bezier handle first");
        int neighbor = i + (handle == 1 ? -1 : 1);
        if (closed) neighbor = Math.floorMod(neighbor, segments.size());
        if (neighbor < 0
                || neighbor >= segments.size()
                || segments.get(neighbor).kind != Kind.BEZIER)
            throw Diagnostic.invalid(
                    "adjacent_bezier_required", "Adjacent segments must be Bezier curves");
        Segment other = segments.get(neighbor);
        Point node = handle == 1 ? from(i) : current.end;
        var axis = node.vector().sub((handle == 1 ? current.first : current.second).vector());
        if (axis.lengthSquared() < 1e-14)
            throw Diagnostic.invalid("coincident_handle", "Handle and node coincide");
        if (!mirror)
            axis.normalize(
                    node.vector().distance((handle == 1 ? other.second : other.first).vector()));
        return replace(neighbor, other.handle(3 - handle, node.shift(axis)));
    }

    /**
     * Removes one span.
     *
     * @param index zero-based span index
     * @return a new path without the span. A closed path stays closed unless its last span is
     *     removed.
     * @throws IndexOutOfBoundsException if {@code index} is outside the span range
     * @throws IllegalArgumentException if removal leaves no spans
     */
    public PathDefinition remove(int index) {
        var list = new ArrayList<>(segments);
        list.remove(index);
        return new PathDefinition(start, list, closed && index < list.size());
    }

    /**
     * Sets the closure flag. Closing adds a straight span from the last endpoint to the start when
     * the gap exceeds 1e-7 blocks. Opening only clears the flag and keeps every span.
     *
     * @param value true to close the path, false to open it
     * @return this instance when the flag already matches, otherwise a new path
     * @throws IllegalArgumentException if closing would add a span beyond the 4096 span limit
     */
    public PathDefinition closing(boolean value) {
        if (value == closed) return this;
        var list = new ArrayList<>(segments);
        if (value && start.vector().distance(list.getLast().end.vector()) > 1e-7)
            list.add(Segment.line(start));
        return new PathDefinition(start, list, value);
    }

    /**
     * Splits a span at its midpoint. The new right half keeps the original segment UUID. Both
     * original endpoints and the closure flag are preserved.
     *
     * @param i zero-based span index
     * @return a new path with the span replaced by two spans
     * @throws IndexOutOfBoundsException if {@code i} is outside the span range
     * @throws IllegalArgumentException if the span count would exceed 4096 or an ARC span has
     *     invalid geometry
     */
    public PathDefinition split(int i) {
        return split(i, .5);
    }

    /**
     * Splits a span at a parameter value. The new right half keeps the original segment UUID. For a
     * Bezier span, {@code t} is the cubic parameter and not an arc-length fraction.
     *
     * @param i zero-based span index
     * @param t split parameter strictly between 0 and 1
     * @return a new path with the span replaced by two spans
     * @throws IndexOutOfBoundsException if {@code i} is outside the span range
     * @throws IllegalArgumentException if {@code t} is not strictly between 0 and 1, the span count
     *     would exceed 4096, or an ARC span has invalid geometry
     */
    public PathDefinition split(int i, double t) {
        if (!(t > 0 && t < 1))
            throw Diagnostic.invalid("split_ratio", "Split ratio must be between 0 and 1");
        var list = new ArrayList<>(segments);
        var seg = list.get(i);
        var curve = evaluator(i);
        var mid = new Point(curve.apply(t));
        Segment left, right;
        if (seg.kind == Kind.BEZIER) {
            var ab = from(i).vector().lerp(seg.first.vector(), t);
            var bc = seg.first.vector().lerp(seg.second.vector(), t);
            var cd = seg.second.vector().lerp(seg.end.vector(), t);
            left = Segment.bezier(new Point(ab), new Point(ab.lerp(bc, t)), mid);
            right =
                    new Segment(
                            seg.id, Kind.BEZIER, seg.end, new Point(bc.lerp(cd, t)), new Point(cd));
        } else if (seg.kind == Kind.ARC) {
            left = Segment.arc(new Point(curve.apply(t * .5)), mid);
            right = seg.handle(1, new Point(curve.apply((1 + t) * .5)));
        } else {
            left = Segment.line(mid);
            right = seg;
        }
        list.set(i, right);
        list.add(i, left);
        return new PathDefinition(start, list, closed);
    }

    /**
     * Reverses span order and each span direction. Segment UUIDs and the closure flag are
     * preserved.
     *
     * @return a new reversed path
     */
    public PathDefinition reverse() {
        var list = new ArrayList<Segment>();
        for (int i = segments.size() - 1; i >= 0; i--) {
            var s = segments.get(i);
            list.add(
                    new Segment(
                            s.id,
                            s.kind,
                            from(i),
                            s.kind == Kind.BEZIER ? s.second : s.first,
                            s.first));
        }
        return new PathDefinition(segments.getLast().end, list, closed);
    }

    /**
     * Returns an evaluator for one span in the authoring frame. Values outside 0 through 1
     * extrapolate the span, and every call returns a new vector.
     *
     * @param i zero-based span index
     * @return a function mapping the span parameter to a vector in blocks, with 0 at the span start
     *     and 1 at the span end
     * @throws IndexOutOfBoundsException if {@code i} is outside the span range
     * @throws IllegalArgumentException if the span is an ARC with collinear or otherwise invalid
     *     geometry
     */
    public DoubleFunction<Vector3d> evaluator(int i) {
        var seg = segments.get(i);
        Vector3d a = from(i).vector(), d = seg.end.vector();
        if (seg.kind == Kind.LINE) return t -> a.lerp(d, t, new Vector3d());
        var b = seg.first.vector();
        if (seg.kind == Kind.BEZIER) {
            var c = seg.second.vector();
            return t -> {
                double u = 1 - t;
                return new Vector3d(a)
                        .mul(u * u * u)
                        .fma(3 * t * u * u, b)
                        .fma(3 * t * t * u, c)
                        .fma(t * t * t, d);
            };
        }
        return arcGeometry(i)::at;
    }

    /**
     * Circular arc geometry in the authoring frame. This record does not validate its components.
     *
     * @param center circle center in blocks
     * @param normal rotation axis used by {@link #at(double)}
     * @param radial vector from the center to the arc start in blocks
     * @param sweep sweep angle in radians from the parameter 0 start to the parameter 1 end
     */
    public record Arc(Point center, Point normal, Point radial, double sweep) {
        /**
         * Evaluates the arc at a parameter. Values outside 0 through 1 extrapolate the arc.
         *
         * @param t parameter where 0 is the start and 1 is the end
         * @return a new point vector in blocks
         * @throws NullPointerException if {@code center}, {@code normal}, or {@code radial} is null
         */
        public Vector3d at(double t) {
            return radial.vector()
                    .rotateAxis(t * sweep, normal.x, normal.y, normal.z)
                    .add(center.vector());
        }
    }

    /**
     * Computes the circular geometry of an ARC span.
     *
     * @param i zero-based span index
     * @return the arc geometry with a unit normal and a sweep greater than 0 and at most {@code 2 *
     *     Math.PI}
     * @throws IndexOutOfBoundsException if {@code i} is outside the span range
     * @throws IllegalArgumentException if the span is not ARC, its defining points are nearly
     *     collinear, or the computed center is invalid
     */
    public Arc arcGeometry(int i) {
        var s = segments.get(i);
        if (s.kind != Kind.ARC) throw Diagnostic.invalid("arc_required", "Not an arc");
        Vector3d a = from(i).vector(), b = s.first.vector(), d = s.end.vector();
        var u = b.sub(a, new Vector3d());
        var v = d.sub(a, new Vector3d());
        var n = u.cross(v, new Vector3d());
        double denom = 2 * n.lengthSquared();
        if (denom < 1e-24 || !Double.isFinite(denom))
            throw Diagnostic.invalid("collinear_arc", "Arc points must not be collinear");
        var center =
                new Vector3d(a)
                        .fma(u.lengthSquared() / denom, v.cross(n, new Vector3d()))
                        .fma(v.lengthSquared() / denom, n.cross(u, new Vector3d()));
        n.normalize();
        var radial = a.sub(center, new Vector3d());
        double theta = radial.angleSigned(d.sub(center, new Vector3d()), n);
        double sweep = theta <= 0 ? theta + 2 * Math.PI : theta;
        return new Arc(new Point(center), new Point(n), new Point(radial), sweep);
    }

    /**
     * Resizes an ARC span in its existing plane while preserving its start point and starting
     * tangent direction. The sign of {@code radians} selects the side of the center and the
     * rotation direction. A full turn requires this path to contain exactly one span and produces a
     * closed path with two semicircular spans. The original UUID stays on the first resulting span.
     *
     * @param i zero-based ARC span index
     * @param radius new positive finite radius in blocks
     * @param radians new signed sweep in radians, nonzero and with magnitude at most {@code 2 *
     *     Math.PI}
     * @return a new path with the resized arc
     * @throws IndexOutOfBoundsException if {@code i} is outside the span range
     * @throws IllegalArgumentException if the span is not a valid ARC, the radius or sweep is
     *     invalid, a full turn is requested with more than one span, or generated points exceed the
     *     supported coordinate range
     */
    public PathDefinition resizeArc(int i, double radius, double radians) {
        if (!(radius > 0)
                || !Double.isFinite(radians)
                || radians == 0
                || Math.abs(radians) > 2 * Math.PI)
            throw Diagnostic.invalid(
                    "arc_parameters", "Radius must be positive and angle within \u00b1360\u00b0");
        var old = arcGeometry(i);
        var radial = old.radial.vector().normalize(Math.copySign(radius, radians));
        var arc =
                new Arc(
                        from(i).shift(new Vector3d(radial).negate()),
                        old.normal,
                        new Point(radial),
                        radians);
        var s = segments.get(i);
        if (Math.abs(radians) == 2 * Math.PI) {
            if (segments.size() != 1)
                throw Diagnostic.invalid(
                        "full_turn_range", "Full-turn conversion needs a single arc segment");
            return new PathDefinition(
                    start,
                    List.of(
                            new Segment(
                                    s.id,
                                    Kind.ARC,
                                    new Point(arc.at(.5)),
                                    new Point(arc.at(.25)),
                                    null),
                            Segment.arc(new Point(arc.at(.75)), start)),
                    true);
        }
        return replace(
                i, new Segment(s.id, Kind.ARC, new Point(arc.at(1)), new Point(arc.at(.5)), null));
    }

    /**
     * Creates an explicit polyline from a sampled table. Attitude samples and stored distances are
     * ignored.
     *
     * @param table sampled rail table in the authoring frame
     * @return a path with one LINE span per consecutive pair of table points and the table's
     *     closure
     * @throws NullPointerException if {@code table} is null
     */
    public static PathDefinition polyline(RailPath table) {
        return new PathDefinition(
                new Point(table.points().getFirst().copy()),
                table.points().stream()
                        .skip(1)
                        .map(p -> Segment.line(new Point(p.copy())))
                        .toList(),
                table.closed());
    }
}
