package com.mikoalopex.sableclevislib.api;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;
import com.google.gson.annotations.JsonAdapter;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition;
import com.mikoalopex.sableclevislib.api.motion.Freedoms;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.DoubleFunction;

/**
 * Immutable chord-length table in anchor A's frame. Editable paths keep their source plan. A single
 * table may serve many followers. Projection hints belong to the follower.
 */
@JsonAdapter(RailPath.Codec.class)
public record RailPath(
        List<Point> points,
        boolean closed,
        MotionPlan plan,
        List<Attitude> attitudes,
        Settings settings) {
    public record Settings(Freedoms freedoms, double slewRate, double rejoinRate) {
        public Settings {
            Objects.requireNonNull(freedoms);
            if (!Double.isFinite(slewRate)
                    || !Double.isFinite(rejoinRate)
                    || slewRate < 0
                    || rejoinRate < 0)
                throw Diagnostic.invalid("transition_rates", "Invalid transition rates");
        }

        public static Settings from(MotionPlan plan) {
            return plan == null
                    ? new Settings(Freedoms.NONE, 4 * Math.PI, 6)
                    : new Settings(plan.freedoms(), plan.slewRate(), plan.rejoinRate());
        }
    }

    public RailPath(List<Point> points, boolean closed, MotionPlan plan, List<Attitude> attitudes) {
        this(points, closed, plan, attitudes, null);
    }

    /** A change to follower axes alone leaves every path distance on the same branch. */
    public boolean sameCenterline(RailPath other) {
        return other != null && closed == other.closed && points.equals(other.points);
    }

    /** Attach live coordinates even to custom sampled or baked geometry. */
    public RailPath withFreedoms(Freedoms freedoms) {
        return new RailPath(
                points,
                closed,
                plan == null ? null : plan.withFreedoms(freedoms),
                attitudes,
                new Settings(freedoms, settings.slewRate, settings.rejoinRate));
    }

    public RailPath(List<Point> points, boolean closed) {
        this(points, closed, null, List.of());
    }

    public record Attitude(double x, double y, double z, double w) {
        public Attitude {
            double norm = x * x + y * y + z * z + w * w;
            if (!Double.isFinite(norm) || Math.abs(norm - 1) > 1e-6)
                throw Diagnostic.invalid("attitude", "Invalid attitude");
        }

        public Attitude(Quaterniond q) {
            this(q.x, q.y, q.z, q.w);
        }

        public Quaterniond copy() {
            return new Quaterniond(x, y, z, w);
        }
    }

    /** Store editable motion plans by definition and custom samples as exact tables. */
    public static final class Codec
            implements JsonSerializer<RailPath>, JsonDeserializer<RailPath> {
        private record Table(
                List<Point> points, boolean closed, List<Attitude> attitudes, Settings settings) {}

        public JsonElement serialize(RailPath value, Type type, JsonSerializationContext context) {
            if (value.plan == null)
                return context.serialize(
                        new Table(value.points, value.closed, value.attitudes, value.settings));
            var obj = new JsonObject();
            obj.add("plan", context.serialize(value.plan));
            return obj;
        }

        public RailPath deserialize(
                JsonElement value, Type type, JsonDeserializationContext context) {
            var obj = value.getAsJsonObject();
            if (obj.has("plan"))
                return context.<MotionPlan>deserialize(obj.get("plan"), MotionPlan.class).compile();
            Table table = context.deserialize(value, Table.class);
            return new RailPath(table.points, table.closed, null, table.attitudes, table.settings);
        }
    }

    public record Point(double x, double y, double z, double distance) {
        public Vector3d copy() {
            return new Vector3d(x, y, z);
        }
    }

    public record Sample(double distance, Vector3d point, Vector3d tangent, double error) {}

    public RailPath {
        if (plan != null || settings == null) settings = Settings.from(plan);
        if (points.size() < 2 || points.size() > 4097)
            throw Diagnostic.invalid("sample_count", "Expected 2..4097 samples");
        attitudes = List.copyOf(attitudes);
        if (!attitudes.isEmpty() && attitudes.size() != points.size())
            throw Diagnostic.invalid("attitude_samples", "Missing attitude samples");
        var table = new ArrayList<Point>(points.size());
        Vector3d previous = null;
        double total = 0;
        for (var p : points) {
            var v = p.copy();
            if (!v.isFinite() || v.length() > 1000000)
                throw Diagnostic.invalid("path_point", "Invalid path point");
            if (previous == null) {
                if (plan == null && attitudes.isEmpty() && v.length() > 1e-7)
                    throw Diagnostic.invalid("path_origin", "Path must begin at local origin");
            } else {
                double chord = previous.distance(v);
                if (chord < 1e-7)
                    throw Diagnostic.invalid("degenerate_segment", "Degenerate path segment");
                total += chord;
            }
            table.add(new Point(p.x, p.y, p.z, total));
            previous = v;
        }
        if (closed && (table.size() < 4 || previous.distance(points.getFirst().copy()) > 1e-7))
            throw Diagnostic.invalid("loop_origin", "Closed path must end at its origin");
        points = List.copyOf(table);
        for (int i = closed ? 0 : 1; i < points.size() - 1; i++) {
            var a = points.get(i == 0 ? points.size() - 2 : i - 1).copy();
            var b = points.get(i).copy();
            if (b.sub(a, new Vector3d())
                            .normalize()
                            .dot(points.get(i + 1).copy().sub(b).normalize())
                    < -0.98) throw Diagnostic.invalid("cusp", "Path reverses at a cusp");
        }
    }

    public static RailPath sample(
            int segments, boolean closed, DoubleFunction<? extends Vector3dc> curve) {
        if (segments < 1 || segments > 4096)
            throw Diagnostic.invalid("resolution", "Invalid resolution");
        var list = new ArrayList<Point>(segments + 1);
        for (int i = 0; i <= segments; i++) {
            var v = curve.apply((double) i / segments);
            list.add(new Point(v.x(), v.y(), v.z(), 0));
        }
        return new RailPath(list, closed);
    }

    public static RailPath line(double length) {
        if (!(length > 0)) throw Diagnostic.invalid("length", "Expected positive length");
        return between(new Vector3d(), new Vector3d(length, 0, 0));
    }

    public static RailPath between(Vector3dc from, Vector3dc to) {
        return new MotionPlan(
                        PathDefinition.between(
                                new PathDefinition.Point(from), new PathDefinition.Point(to)))
                .compile();
    }

    public static RailPath arc(double radius, double radians) {
        return new MotionPlan(PathDefinition.arc(radius, radians, false)).compile();
    }

    public static RailPath bezier(Vector3dc first, Vector3dc second, Vector3dc end) {
        var segment =
                PathDefinition.Segment.bezier(
                        new PathDefinition.Point(first),
                        new PathDefinition.Point(second),
                        new PathDefinition.Point(end));
        return new MotionPlan(
                        new PathDefinition(PathDefinition.Point.ZERO, List.of(segment), false))
                .compile();
    }

    public MotionPlan editable() {
        if (plan != null) return plan;
        if (!attitudes.isEmpty())
            throw Diagnostic.state("baked_motion", "Baked motion must be edited by its author");
        return new MotionPlan(PathDefinition.polyline(this))
                .withFreedoms(settings.freedoms)
                .slew(settings.slewRate)
                .rejoin(settings.rejoinRate);
    }

    public Quaterniond orientation(double distance) {
        if (attitudes.isEmpty()) return new Quaterniond();
        double s = normalize(distance);
        int i = segment(s);
        double t =
                (s - points.get(i).distance)
                        / (points.get(i + 1).distance - points.get(i).distance);
        return attitudes.get(i).copy().slerp(attitudes.get(i + 1).copy(), t).normalize();
    }

    public double length() {
        return points.getLast().distance;
    }

    public double normalize(double s) {
        if (!Double.isFinite(s)) throw Diagnostic.invalid("path_distance", "Invalid path distance");
        if (!closed) return Math.clamp(s, 0, length());
        return s - Math.floor(s / length()) * length();
    }

    public double delta(double target, double current) {
        return closed ? Math.IEEEremainder(target - current, length()) : target - current;
    }

    private int segment(double s) {
        int lo = 0, hi = points.size() - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (points.get(mid).distance <= s) lo = mid;
            else hi = mid;
        }
        return lo;
    }

    /** Reusable scratch owned by one caller. Results remain valid until the next projection. */
    public static final class Cursor {
        private final Vector3d point = new Vector3d(),
                heading = new Vector3d(),
                next = new Vector3d(),
                side = new Vector3d();
        private final Quaterniond second = new Quaterniond();
        private double distance, error, fraction;
        private int span;

        public int span() {
            return span;
        }

        public double distance() {
            return distance;
        }

        public double error() {
            return error;
        }

        public Vector3dc point() {
            return point;
        }

        public Vector3dc tangent() {
            return heading;
        }

        private Sample sample() {
            return new Sample(distance, point, heading, error);
        }
    }

    public Quaterniond orientation(Cursor cursor, Quaterniond out) {
        if (attitudes.isEmpty()) return out.identity();
        var a = attitudes.get(cursor.span);
        var b = attitudes.get(cursor.span + 1);
        return out.set(a.x, a.y, a.z, a.w)
                .slerp(cursor.second.set(b.x, b.y, b.z, b.w), cursor.fraction)
                .normalize();
    }

    private Vector3d direction(int i, Vector3d out) {
        var p = points.get(i);
        var q = points.get(i + 1);
        return out.set(q.x - p.x, q.y - p.y, q.z - p.z).normalize();
    }

    private Vector3d tangent(int i, Vector3d out, Vector3d scratch) {
        int n = points.size() - 1;
        if (!closed && (i == 0 || i == n)) return direction(i == 0 ? 0 : n - 1, out);
        return direction((i + n - 1) % n, out).add(direction(i % n, scratch)).normalize();
    }

    public Sample at(double distance) {
        return at(distance, new Cursor()).sample();
    }

    public Cursor at(double distance, Cursor out) {
        double s = normalize(distance);
        int i = out.span;
        if (i >= points.size() - 1 || s < points.get(i).distance || s >= points.get(i + 1).distance)
            i = segment(s);
        var a = points.get(i);
        var b = points.get(i + 1);
        double u = (s - a.distance) / (b.distance - a.distance);
        double blend = Math.min(.5, .125 / (b.distance - a.distance));
        if (blend == .5)
            tangent(i, out.heading, out.side)
                    .lerp(tangent(i + 1, out.next, out.side), u)
                    .normalize();
        else if (u < blend)
            tangent(i, out.heading, out.side).lerp(direction(i, out.next), u / blend).normalize();
        else if (u > 1 - blend)
            tangent(i + 1, out.heading, out.side)
                    .lerp(direction(i, out.next), (1 - u) / blend)
                    .normalize();
        else direction(i, out.heading);
        out.point.set(a.x, a.y, a.z).lerp(out.next.set(b.x, b.y, b.z), u);
        out.span = i;
        out.fraction = u;
        out.distance = s;
        out.error = 0;
        return out;
    }

    /** NaN selects an initial global search. Subsequent searches stay on a local branch. */
    public Sample project(Vector3dc v, double hint) {
        return project(v, hint, new Cursor()).sample();
    }

    public Cursor project(Vector3dc v, double hint, Cursor out) {
        if (!v.isFinite())
            throw Diagnostic.invalid("follower_position", "Invalid follower position");
        int n = points.size() - 1;
        int center = Double.isNaN(hint) ? -1 : segment(normalize(hint));
        boolean global = center < 0 || n <= 17;
        int start = global ? 0 : closed ? center - 8 : Math.max(0, center - 8);
        int stop = global ? n - 1 : closed ? center + 8 : Math.min(n - 1, center + 8);
        double best = Double.POSITIVE_INFINITY, distance = 0;
        // Walk out of the local window only while its boundary is still the closest span.
        int bestIndex = center;
        int j = start, direction = 1, visited = 0;
        while (visited++ < n && (closed || (j >= 0 && j < n))) {
            int i = closed ? Math.floorMod(j, n) : j;
            var a = points.get(i);
            var b = points.get(i + 1);
            double x = v.x() - a.x, y = v.y() - a.y, z = v.z() - a.z;
            double dx = b.x - a.x, dy = b.y - a.y, dz = b.z - a.z;
            double u = Math.clamp((x * dx + y * dy + z * dz) / (dx * dx + dy * dy + dz * dz), 0, 1);
            x -= u * dx;
            y -= u * dy;
            z -= u * dz;
            double error = x * x + y * y + z * z;
            double s = a.distance + u * (b.distance - a.distance);
            if (error < best - 1e-14
                    || (Math.abs(error - best) <= 1e-14
                            && center >= 0
                            && Math.abs(delta(s, hint)) < Math.abs(delta(distance, hint)))) {
                best = error;
                distance = s;
                bestIndex = j;
            }
            if (direction > 0 && j < stop) {
                j++;
                continue;
            }
            if (global) break;
            if (direction > 0 && j == stop && bestIndex == start && (closed || start > 0)) {
                direction = -1;
                j = start - 1;
            } else if (bestIndex == j) j += direction;
            else break;
        }
        at(distance, out);
        out.error = Math.sqrt(best);
        return out;
    }
}
