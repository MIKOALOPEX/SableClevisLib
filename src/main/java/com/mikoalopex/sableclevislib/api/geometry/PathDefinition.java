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

/** Authoring coordinates live in the host anchor frame. Adjacent spans share a node. */
public record PathDefinition(Point start, List<Segment> segments, boolean closed) {
    public record Point(double x, double y, double z) {
        public static final Point ZERO = new Point(0, 0, 0);

        public Point {
            if (!Double.isFinite(x + y + z)
                    || Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) > 1e6)
                throw Diagnostic.invalid("coordinate", "Invalid coordinate");
        }

        public Point(Vector3dc v) {
            this(v.x(), v.y(), v.z());
        }

        public Vector3d vector() {
            return new Vector3d(x, y, z);
        }

        public Point shift(Vector3dc v) {
            return new Point(vector().add(v));
        }
    }

    public enum Kind {
        LINE,
        ARC,
        BEZIER
    }

    public record Segment(UUID id, Kind kind, Point end, Point first, Point second) {
        public Segment {
            Objects.requireNonNull(id);
            Objects.requireNonNull(kind);
            Objects.requireNonNull(end);
            if (kind != Kind.LINE) Objects.requireNonNull(first);
            if (kind == Kind.BEZIER) Objects.requireNonNull(second);
            if (kind == Kind.LINE) first = null;
            if (kind != Kind.BEZIER) second = null;
        }

        public static Segment line(Point end) {
            return new Segment(UUID.randomUUID(), Kind.LINE, end, null, null);
        }

        public static Segment arc(Point through, Point end) {
            return new Segment(UUID.randomUUID(), Kind.ARC, end, through, null);
        }

        public static Segment bezier(Point first, Point second, Point end) {
            return new Segment(UUID.randomUUID(), Kind.BEZIER, end, first, second);
        }

        public Segment at(Point p) {
            return new Segment(id, kind, p, first, second);
        }

        public Segment handle(int n, Point p) {
            if (n == 1 && kind != Kind.LINE) return new Segment(id, kind, end, p, second);
            if (n == 2 && kind == Kind.BEZIER) return new Segment(id, kind, end, first, p);
            throw Diagnostic.invalid("unknown_control", "Unknown control point");
        }
    }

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

    public static PathDefinition between(Point a, Point b) {
        return new PathDefinition(a, List.of(Segment.line(b)), false);
    }

    /** The axes form an orthonormal local plane. Full circles use two editable semicircles. */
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

    public Point from(int index) {
        return index == 0 ? start : segments.get(index - 1).end;
    }

    public PathDefinition append(Segment s) {
        var list = new ArrayList<>(segments);
        list.add(s);
        return new PathDefinition(start, list, false);
    }

    public PathDefinition replace(int index, Segment s) {
        var list = new ArrayList<>(segments);
        list.set(index, s);
        return new PathDefinition(closed && index == list.size() - 1 ? s.end : start, list, closed);
    }

    public PathDefinition moveNode(int node, Point p) {
        if (node > 0) return replace(node - 1, segments.get(node - 1).at(p));
        if (closed) return replace(segments.size() - 1, segments.getLast().at(p));
        return new PathDefinition(p, segments, false);
    }

    /** Align the adjacent cubic handle at the shared endpoint, optionally matching length. */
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

    public PathDefinition remove(int index) {
        var list = new ArrayList<>(segments);
        list.remove(index);
        return new PathDefinition(start, list, closed && index < list.size());
    }

    public PathDefinition closing(boolean value) {
        if (value == closed) return this;
        var list = new ArrayList<>(segments);
        if (value && start.vector().distance(list.getLast().end.vector()) > 1e-7)
            list.add(Segment.line(start));
        return new PathDefinition(start, list, value);
    }

    /** Exact midpoint subdivision, preserving the old endpoint identity. */
    public PathDefinition split(int i) {
        return split(i, .5);
    }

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

    public record Arc(Point center, Point normal, Point radial, double sweep) {
        public Vector3d at(double t) {
            return radial.vector()
                    .rotateAxis(t * sweep, normal.x, normal.y, normal.z)
                    .add(center.vector());
        }
    }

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

    /** Resize in the existing plane while preserving the starting tangent. */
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

    /** Explicit approximation for custom sampled paths. */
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
