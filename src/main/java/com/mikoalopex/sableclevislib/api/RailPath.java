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
 * Immutable chord-length table in anchor A's frame. Coordinates and distances use blocks. Editable
 * paths keep their source plan, while paths without a plan keep the sampled table. A single table
 * may serve many followers. Projection hints belong to the follower and are passed to each query.
 * Instances are safe to share for concurrent reads, but each follower needs its own {@link Cursor}.
 * The compact constructor validates bounds, chord spacing, origin, closure, and cusps. It rewrites
 * stored distances and does not verify that the samples or attitudes were produced by {@code plan}.
 *
 * @param points 2 through 4097 ordered samples in blocks whose stored distances are recomputed from
 *     cumulative chord length
 * @param closed true for a loop, which requires at least four points and a last point within 1e-7
 *     blocks of the first
 * @param plan editable motion plan, or null for a fixed sampled table
 * @param attitudes per-sample orientations relative to anchor A's frame, either empty or the same
 *     size as {@code points}
 * @param settings follower freedoms and transition rates, ignored and rebuilt from {@code plan}
 *     when {@code plan} is non-null, defaulted when both {@code plan} and {@code settings} are null
 */
@JsonAdapter(RailPath.Codec.class)
public record RailPath(
        List<Point> points,
        boolean closed,
        MotionPlan plan,
        List<Attitude> attitudes,
        Settings settings) {
    /**
     * Follower freedoms and transition rates for a path.
     *
     * @param freedoms follower freedoms, non-null
     * @param slewRate maximum attitude correction rate in radians per second, finite and
     *     non-negative. Zero means immediate correction.
     * @param rejoinRate position correction speed in blocks per second, finite and non-negative.
     *     Zero means immediate alignment.
     */
    public record Settings(Freedoms freedoms, double slewRate, double rejoinRate) {
        /**
         * Creates settings.
         *
         * @param freedoms follower freedoms, non-null
         * @param slewRate maximum attitude correction rate in radians per second, finite and
         *     non-negative
         * @param rejoinRate position correction speed in blocks per second, finite and non-negative
         * @throws NullPointerException if {@code freedoms} is null
         * @throws IllegalArgumentException if either rate is non-finite or negative
         */
        public Settings {
            Objects.requireNonNull(freedoms);
            if (!Double.isFinite(slewRate)
                    || !Double.isFinite(rejoinRate)
                    || slewRate < 0
                    || rejoinRate < 0)
                throw Diagnostic.invalid("transition_rates", "Invalid transition rates");
        }

        /**
         * Reads settings from a motion plan, or returns defaults when the plan is null. Defaults
         * use {@link Freedoms#NONE}, a slew rate of {@code 4 * Math.PI} radians per second, and a
         * rejoin rate of 6 blocks per second.
         *
         * @param plan motion plan to read, may be null
         * @return settings matching the plan, or default settings for a null plan
         */
        public static Settings from(MotionPlan plan) {
            return plan == null
                    ? new Settings(Freedoms.NONE, 4 * Math.PI, 6)
                    : new Settings(plan.freedoms(), plan.slewRate(), plan.rejoinRate());
        }
    }

    /**
     * Creates a path with settings read from {@code plan}, or default settings when {@code plan} is
     * null.
     *
     * @param points ordered samples in blocks
     * @param closed true for a loop
     * @param plan editable motion plan, or null for a fixed sampled table
     * @param attitudes per-sample orientations relative to anchor A's frame, empty or the same size
     *     as {@code points}
     * @throws NullPointerException if {@code points}, {@code attitudes}, or a collection element is
     *     null
     * @throws IllegalArgumentException if the samples, attitude count, or closure fail validation
     */
    public RailPath(List<Point> points, boolean closed, MotionPlan plan, List<Attitude> attitudes) {
        this(points, closed, plan, attitudes, null);
    }

    /**
     * Compares centerline samples and closure. Plan, attitudes, and settings are ignored.
     *
     * @param other path to compare, may be null
     * @return true when {@code other} is non-null, has the same closure flag, and has equal sample
     *     points
     */
    public boolean sameCenterline(RailPath other) {
        return other != null && closed == other.closed && points.equals(other.points);
    }

    /**
     * Returns a path with different follower freedoms. Centerline samples, closure, and attitudes
     * are preserved. A stored plan is copied with the same freedoms, and the slew and rejoin rates
     * are preserved. This also attaches freedoms to custom sampled or baked geometry.
     *
     * @param freedoms new follower freedoms, non-null
     * @return a new path with the requested freedoms
     * @throws NullPointerException if {@code freedoms} is null
     */
    public RailPath withFreedoms(Freedoms freedoms) {
        return new RailPath(
                points,
                closed,
                plan == null ? null : plan.withFreedoms(freedoms),
                attitudes,
                new Settings(freedoms, settings.slewRate, settings.rejoinRate));
    }

    /**
     * Creates a fixed table with no plan, no attitudes, and default settings.
     *
     * @param points ordered samples in blocks
     * @param closed true for a loop
     * @throws NullPointerException if {@code points} or a point element is null
     * @throws IllegalArgumentException if the samples or closure fail validation
     */
    public RailPath(List<Point> points, boolean closed) {
        this(points, closed, null, List.of());
    }

    /**
     * Immutable unit quaternion orientation sample relative to anchor A's frame. Components use x,
     * y, z, and w order and are stored without normalization.
     *
     * @param x x component
     * @param y y component
     * @param z z component
     * @param w w component
     */
    public record Attitude(double x, double y, double z, double w) {
        /**
         * Creates an attitude from quaternion components.
         *
         * @param x x component
         * @param y y component
         * @param z z component
         * @param w w component
         * @throws IllegalArgumentException if the quaternion norm is non-finite or differs from 1
         *     by more than 1e-6
         */
        public Attitude {
            double norm = x * x + y * y + z * z + w * w;
            if (!Double.isFinite(norm) || Math.abs(norm - 1) > 1e-6)
                throw Diagnostic.invalid("attitude", "Invalid attitude");
        }

        /**
         * Creates an attitude from a JOML quaternion without normalizing it.
         *
         * @param q quaternion in x, y, z, w order
         * @throws NullPointerException if {@code q} is null
         * @throws IllegalArgumentException if the quaternion norm is non-finite or differs from 1
         *     by more than 1e-6
         */
        public Attitude(Quaterniond q) {
            this(q.x, q.y, q.z, q.w);
        }

        /**
         * Returns a mutable copy of the quaternion.
         *
         * @return a new quaternion with the same components
         */
        public Quaterniond copy() {
            return new Quaterniond(x, y, z, w);
        }
    }

    /**
     * Stateless Gson adapter for {@link RailPath}. A path with a plan is written as an object with
     * a {@code plan} field and rebuilt by compiling that plan. A path without a plan is written as
     * a table with {@code points}, {@code closed}, {@code attitudes}, and {@code settings} fields.
     */
    public static final class Codec
            implements JsonSerializer<RailPath>, JsonDeserializer<RailPath> {
        /** Creates a stateless adapter that can be shared across path conversions. */
        public Codec() {}

        private record Table(
                List<Point> points, boolean closed, List<Attitude> attitudes, Settings settings) {}

        /**
         * Serializes a path as a motion plan reference or as a sampled table.
         *
         * @param value path to serialize
         * @param type declared type, ignored
         * @param context Gson context used for nested values
         * @return a JSON element containing either a {@code plan} field or the sampled table fields
         * @throws NullPointerException if {@code value} or {@code context} is null
         */
        public JsonElement serialize(RailPath value, Type type, JsonSerializationContext context) {
            if (value.plan == null)
                return context.serialize(
                        new Table(value.points, value.closed, value.attitudes, value.settings));
            var obj = new JsonObject();
            obj.add("plan", context.serialize(value.plan));
            return obj;
        }

        /**
         * Rebuilds a path from a {@code plan} field or from a sampled table. A plan is compiled
         * into its sampled table.
         *
         * @param value JSON object to decode
         * @param type declared type, ignored
         * @param context Gson context used for nested values
         * @return the decoded path
         * @throws NullPointerException if {@code value} or {@code context} is null, or a required
         *     field is missing or null
         * @throws IllegalStateException if {@code value} is not a JSON object
         * @throws IllegalArgumentException if the decoded data fails path validation
         * @throws com.google.gson.JsonParseException if nested deserialization fails
         */
        public RailPath deserialize(
                JsonElement value, Type type, JsonDeserializationContext context) {
            var obj = value.getAsJsonObject();
            if (obj.has("plan"))
                return context.<MotionPlan>deserialize(obj.get("plan"), MotionPlan.class).compile();
            Table table = context.deserialize(value, Table.class);
            return new RailPath(table.points, table.closed, null, table.attitudes, table.settings);
        }
    }

    /**
     * One sampled position and cumulative chord distance in anchor A's frame. Coordinates and
     * distance use blocks. This record performs no validation and does not compute the distance.
     *
     * @param x x position in blocks
     * @param y y position in blocks
     * @param z z position in blocks
     * @param distance cumulative chord distance in blocks
     */
    public record Point(double x, double y, double z, double distance) {
        /**
         * Returns the sampled position as a mutable vector.
         *
         * @return a new vector with x, y, and z in blocks. The distance is not included.
         */
        public Vector3d copy() {
            return new Vector3d(x, y, z);
        }
    }

    /**
     * One sampled path result. Distances and positions use blocks in anchor A's frame. This record
     * does not validate or copy its components.
     *
     * @param distance path distance in blocks
     * @param point position in blocks
     * @param tangent unit tangent vector in anchor A's frame
     * @param error non-negative distance in blocks from a query position to the path, zero for
     *     direct samples
     */
    public record Sample(double distance, Vector3d point, Vector3d tangent, double error) {}

    /**
     * Creates a validated path table and copies its collections. Stored point distances are
     * recomputed from the samples. When {@code plan} is non-null, {@code settings} is replaced with
     * values read from the plan. The constructor does not verify that the samples or attitudes were
     * produced by {@code plan}.
     *
     * @param points 2 through 4097 ordered samples in blocks
     * @param closed true for a loop
     * @param plan editable motion plan, or null for a fixed sampled table
     * @param attitudes per-sample orientations relative to anchor A's frame, empty or the same size
     *     as {@code points}
     * @param settings follower freedoms and transition rates, replaced from {@code plan} when
     *     {@code plan} is non-null and defaulted when both {@code plan} and {@code settings} are
     *     null
     * @throws NullPointerException if {@code points}, {@code attitudes}, or a collection element is
     *     null
     * @throws IllegalArgumentException if the sample count is outside 2 through 4097, the attitude
     *     count is neither zero nor the sample count, a point is non-finite or farther than 1e6
     *     blocks from the origin, a chord is shorter than 1e-7 blocks, a table with no plan and no
     *     attitudes does not start within 1e-7 blocks of the origin, a closed loop has fewer than
     *     four points or does not end within 1e-7 blocks of its first point, or a cusp is detected
     *     where adjacent chord directions have a dot product below -0.98
     */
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

    /**
     * Samples a curve into a fixed table at uniform parameter intervals.
     *
     * @param segments 1 through 4096 spans, producing {@code segments + 1} points
     * @param closed true to build a closed loop
     * @param curve sampler mapping a normalized parameter in the closed interval from 0 to 1 to a
     *     position in blocks
     * @return a path with no plan, no attitudes, and default settings
     * @throws IllegalArgumentException if {@code segments} is outside 1 through 4096 or the sampled
     *     points fail path validation
     * @throws NullPointerException if {@code curve} is null or returns null
     */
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

    /**
     * Creates a straight editable path along local positive x.
     *
     * @param length line length in blocks, from 1e-7 through 1e6
     * @return an open path from the origin to {@code (length, 0, 0)} with a retained plan
     * @throws IllegalArgumentException if {@code length} is non-finite or outside 1e-7 through 1e6
     *     blocks
     */
    public static RailPath line(double length) {
        if (!(length > 0)) throw Diagnostic.invalid("length", "Expected positive length");
        return between(new Vector3d(), new Vector3d(length, 0, 0));
    }

    /**
     * Creates a straight editable path between two positions.
     *
     * @param from start position in blocks
     * @param to end position in blocks
     * @return an open path with a retained plan
     * @throws NullPointerException if {@code from} or {@code to} is null
     * @throws IllegalArgumentException if either position is invalid, the endpoints are less than
     *     1e-7 blocks apart, or the resulting path fails validation
     */
    public static RailPath between(Vector3dc from, Vector3dc to) {
        return new MotionPlan(
                        PathDefinition.between(
                                new PathDefinition.Point(from), new PathDefinition.Point(to)))
                .compile();
    }

    /**
     * Creates a circular arc in the local XY plane. The path starts at the origin with its initial
     * tangent along positive x, and the sign of {@code radians} selects the bend side. A full turn
     * produces a closed loop.
     *
     * @param radius positive finite radius in blocks
     * @param radians signed sweep in radians, nonzero and with magnitude at most {@code 2 *
     *     Math.PI}
     * @return an open arc for a partial sweep or a closed loop for a full turn, with a retained
     *     plan
     * @throws IllegalArgumentException if the radius or sweep is invalid or the compiled path fails
     *     validation
     */
    public static RailPath arc(double radius, double radians) {
        return new MotionPlan(PathDefinition.arc(radius, radians, false)).compile();
    }

    /**
     * Creates a cubic Bezier path from the origin through two control points to an endpoint.
     *
     * @param first first control point in blocks
     * @param second second control point in blocks
     * @param end endpoint in blocks
     * @return an open path with a retained plan
     * @throws NullPointerException if any argument is null
     * @throws IllegalArgumentException if a coordinate is invalid or the compiled path fails
     *     validation
     */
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

    /**
     * Returns an editable motion plan for this path. When a plan is stored, that plan is returned.
     * Otherwise a plan is built from the sampled polyline and the current settings.
     *
     * @return the stored plan, or a new plan that uses this table's points as line spans and its
     *     current freedoms and rates
     * @throws IllegalStateException if this is baked motion with no plan and non-empty attitudes
     */
    public MotionPlan editable() {
        if (plan != null) return plan;
        if (!attitudes.isEmpty())
            throw Diagnostic.state("baked_motion", "Baked motion must be edited by its author");
        return new MotionPlan(PathDefinition.polyline(this))
                .withFreedoms(settings.freedoms)
                .slew(settings.slewRate)
                .rejoin(settings.rejoinRate);
    }

    /**
     * Returns the orientation at a path distance. The stored slew rate is not applied.
     *
     * @param distance path distance in blocks, clamped on open paths and wrapped on closed paths
     * @return a new unit quaternion, or identity when no attitudes are stored
     * @throws IllegalArgumentException if {@code distance} is not finite
     */
    public Quaterniond orientation(double distance) {
        if (attitudes.isEmpty()) return new Quaterniond();
        double s = normalize(distance);
        int i = segment(s);
        double t =
                (s - points.get(i).distance)
                        / (points.get(i + 1).distance - points.get(i).distance);
        return attitudes.get(i).copy().slerp(attitudes.get(i + 1).copy(), t).normalize();
    }

    /**
     * Returns the total sampled length.
     *
     * @return length in blocks
     */
    public double length() {
        return points.getLast().distance;
    }

    /**
     * Normalizes a path distance. Open paths clamp to the interval from 0 through the length.
     * Closed paths wrap modulo the length.
     *
     * @param s path distance in blocks
     * @return normalized distance in blocks
     * @throws IllegalArgumentException if {@code s} is not finite
     */
    public double normalize(double s) {
        if (!Double.isFinite(s)) throw Diagnostic.invalid("path_distance", "Invalid path distance");
        if (!closed) return Math.clamp(s, 0, length());
        return s - Math.floor(s / length()) * length();
    }

    /**
     * Returns the signed distance from one path position to another. Open paths return the plain
     * difference. Closed paths return the shortest equivalent signed difference modulo the length.
     * Arguments are not validated.
     *
     * @param target target distance in blocks
     * @param current current distance in blocks
     * @return signed displacement in blocks. For closed paths its magnitude is at most half the
     *     length.
     */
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

    /**
     * Reusable projection cursor owned by one caller. A cursor holds the last sampled span,
     * normalized distance, position, tangent, and error. Results remain valid until the next call
     * on the same cursor. Cursors are mutable and not safe for concurrent use.
     */
    public static final class Cursor {
        private final Vector3d point = new Vector3d(),
                heading = new Vector3d(),
                next = new Vector3d(),
                side = new Vector3d();
        private final Quaterniond second = new Quaterniond();
        private double distance, error, fraction;
        private int span;

        /** Creates an empty cursor. Sample or project a point before reading its orientation. */
        public Cursor() {}

        /**
         * Returns the span index of the last sample.
         *
         * @return zero-based index of the span between two consecutive points, initially 0
         */
        public int span() {
            return span;
        }

        /**
         * Returns the normalized path distance of the last sample.
         *
         * @return distance in blocks, initially 0
         */
        public double distance() {
            return distance;
        }

        /**
         * Returns the last projection error.
         *
         * @return straight-line distance in blocks from the last projected position to the path,
         *     zero after a direct distance sample and initially 0
         */
        public double error() {
            return error;
        }

        /**
         * Returns a live read-only view of the last sampled position.
         *
         * @return position in blocks, initially the zero vector. The view is backed by this cursor
         *     and changes on the next call.
         */
        public Vector3dc point() {
            return point;
        }

        /**
         * Returns a live read-only view of the last tangent.
         *
         * @return unit tangent in anchor A's frame after sampling, initially the zero vector. The
         *     view is backed by this cursor and changes on the next call.
         */
        public Vector3dc tangent() {
            return heading;
        }

        private Sample sample() {
            return new Sample(distance, point, heading, error);
        }
    }

    /**
     * Interpolates the stored attitudes at a cursor sample and writes the result to a quaternion.
     * The stored slew rate is not applied.
     *
     * @param cursor cursor filled by {@link #at(double, Cursor)} or {@link #project(Vector3dc,
     *     double, Cursor)} on this path
     * @param out destination quaternion, overwritten
     * @return {@code out}, set to identity when no attitudes are stored or to the normalized slerp
     *     of the adjacent attitudes
     * @throws NullPointerException if {@code out} is null, or if {@code cursor} is null when
     *     attitudes are stored
     * @throws IndexOutOfBoundsException if the cursor span is not valid for the stored attitudes
     */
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

    /**
     * Samples the path at a distance.
     *
     * @param distance path distance in blocks, clamped on open paths and wrapped on closed paths
     * @return a new sample with normalized distance, interpolated position, unit tangent, and zero
     *     error
     * @throws IllegalArgumentException if {@code distance} is not finite
     */
    public Sample at(double distance) {
        return at(distance, new Cursor()).sample();
    }

    /**
     * Samples the path at a distance into a reusable cursor.
     *
     * @param distance path distance in blocks, clamped on open paths and wrapped on closed paths
     * @param out cursor to fill, non-null
     * @return {@code out}, with position, tangent, normalized distance, and span updated and error
     *     set to zero
     * @throws IllegalArgumentException if {@code distance} is not finite
     * @throws NullPointerException if {@code out} is null
     */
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

    /**
     * Projects a position onto the sampled table. A NaN hint starts a global search. A finite hint
     * starts near the hinted distance and expands only while the boundary remains closest, so the
     * result can be a local rather than global nearest point. Paths with at most 17 spans always
     * use a global search. Finite hints are normalized before the search.
     *
     * @param v query position in blocks
     * @param hint distance hint in blocks, or NaN for a global search
     * @return a new sample with the nearest position on the selected branch, its unit tangent,
     *     normalized distance, and the non-negative projection distance in blocks as error
     * @throws NullPointerException if {@code v} is null
     * @throws IllegalArgumentException if {@code v} has a non-finite component or {@code hint} is
     *     infinite
     */
    public Sample project(Vector3dc v, double hint) {
        return project(v, hint, new Cursor()).sample();
    }

    /**
     * Projects a position into a reusable cursor using the same search rules as {@link
     * #project(Vector3dc, double)}.
     *
     * @param v query position in blocks
     * @param hint distance hint in blocks, or NaN for a global search
     * @param out cursor to fill, non-null
     * @return {@code out}, with position, tangent, normalized distance, span, and error updated
     * @throws NullPointerException if {@code v} or {@code out} is null
     * @throws IllegalArgumentException if {@code v} has a non-finite component or {@code hint} is
     *     infinite
     */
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
