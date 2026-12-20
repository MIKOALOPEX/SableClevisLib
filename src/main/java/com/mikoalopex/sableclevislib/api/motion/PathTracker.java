package com.mikoalopex.sableclevislib.api.motion;

import com.mikoalopex.sableclevislib.api.Joint.Axis;
import com.mikoalopex.sableclevislib.api.Joint.Range;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * A follower may travel beside the centreline. Carry its lateral coordinates forward in the moving
 * frame instead of snapping to the nearest bend. All state belongs to one live follower, never to
 * the shared rail.
 *
 * <p>On a cold start the tracker can choose another path normal when the nearest one does not fit
 * the locked transverse coordinate or the configured lateral limit. Positions and distances use
 * blocks in the path's host frame. Transverse axes come from the path's freedom settings and an
 * optional {@link LateralFrame}.
 *
 * <p>Instances are mutable and not thread-safe. The cursor returned by {@link #update} is borrowed,
 * while {@link #snapshot} returns independent copies.
 */
public final class PathTracker {
    private final RailPath path;
    private final LateralFrame lateral;
    private final boolean freeY, freeZ;
    private final Range lateralLimit;
    private static final double JOIN_EPSILON = 1e-3;
    private static final double PREDICTION_TOLERANCE = 1.0 / 64;
    private final RailPath.Cursor cursor = new RailPath.Cursor();
    private final Vector3d previous = new Vector3d(Double.NaN);
    private final Vector3d offset = new Vector3d(), point = new Vector3d(), slope = new Vector3d();
    private final Quaterniond frame = new Quaterniond();
    private double advance, deviation;
    private final Vector3d chordStart = new Vector3d(), chordEnd = new Vector3d();
    private double best, error;

    /**
     * Returns the distance in blocks between the last follower position and its tracked centerline
     * point. The value is zero before the first update.
     *
     * @return deviation in blocks
     */
    public double deviation() {
        return deviation;
    }

    /**
     * Returns an independent sample of the current cursor and deviation. The point and tangent are
     * copied, so later updates do not change the returned sample.
     *
     * @return a new sample with the current travel distance, point, tangent, and deviation
     */
    public RailPath.Sample snapshot() {
        return new RailPath.Sample(
                cursor.distance(),
                new Vector3d(cursor.point()),
                new Vector3d(cursor.tangent()),
                deviation);
    }

    /**
     * Creates a tracker without a lateral frame. Transverse offsets use tangent-based axes.
     *
     * @param path compiled rail path
     * @throws NullPointerException if {@code path} is null
     */
    public PathTracker(RailPath path) {
        this(path, null);
    }

    /**
     * Creates a tracker for one follower. The path settings determine which transverse coordinates
     * are free and which lateral limit applies. The optional lateral frame supplies the reference
     * axes for carried offsets and should describe the same path when supplied.
     *
     * @param path compiled rail path
     * @param lateral lateral frame for this follower, or {@code null} to use tangent-based axes
     * @throws NullPointerException if {@code path} is null
     */
    public PathTracker(RailPath path, LateralFrame lateral) {
        this.path = path;
        this.lateral = lateral;
        boolean y = false, z = false;
        Range limit = null;
        for (var item : path.settings().freedoms().items()) {
            if (!item.enabled() || item.angular()) continue;
            limit = item.limits();
            if (item.axis() == Axis.TY) y = true;
            if (item.axis() == Axis.TZ) z = true;
        }
        freeY = y;
        freeZ = z;
        lateralLimit = limit;
    }

    /**
     * Projects a follower position and returns the borrowed cursor. A finite seed applies only on
     * the first update. On the first update a finite {@code initial} places the cursor at that
     * travel coordinate, while a non-finite value selects a projection. The seed is ignored on
     * later updates. With enabled transverse freedoms, the previous lateral offset is carried in
     * the moving frame, and movement confined to enabled transverse axes does not advance travel.
     * Without transverse freedoms, the cursor follows the nearest projection from the previous
     * travel coordinate. Calling again with the same position returns the cursor unchanged.
     *
     * @param local follower position in the path's host frame, in blocks
     * @param initial initial travel coordinate in blocks, or a non-finite value to project, used
     *     only on the first update
     * @return the tracker's borrowed cursor, overwritten by the next update
     * @throws IllegalArgumentException if any component of {@code local} is not finite
     * @throws NullPointerException if {@code local} is null
     */
    public RailPath.Cursor update(Vector3d local, double initial) {
        if (!local.isFinite())
            throw Diagnostic.invalid("follower_position", "Invalid follower position");
        if (previous.equals(local)) return cursor;
        if (Double.isNaN(previous.x)) {
            if (Double.isFinite(initial)) path.at(initial, cursor);
            else locate(local);
        } else {
            double start = cursor.distance();
            if (freeY || freeZ) follow(local, start);
            else path.project(local, start, cursor);
            advance = path.delta(cursor.distance(), start);
        }
        deviation = cursor.point().distance(local);
        previous.set(local);
        return cursor;
    }

    // Cold start. A previous slot may be resting beside one segment yet closer
    // to an unrelated one. Only override the nearest point when another normal
    // fits both the locked coordinate and the permitted lateral range.
    private void locate(Vector3d local) {
        path.project(local, Double.NaN, cursor);
        if (freeY == freeZ || cursor.error() <= JOIN_EPSILON || fits(local)) return;
        double nearest = cursor.distance(), match = nearest;
        double shortest = Double.POSITIVE_INFINITY;
        double from = 0, left = longitudinal(local, 0);
        for (int i = 0; i < path.points().size(); i++) {
            double to = path.points().get(i).distance();
            double right = longitudinal(local, to);
            if (Math.abs(right) <= JOIN_EPSILON || left * right < 0) {
                if (Math.abs(right) > JOIN_EPSILON) {
                    double lo = from, hi = to;
                    for (int k = 0; k < 24; k++) {
                        double mid = (lo + hi) * .5;
                        double value = longitudinal(local, mid);
                        if (Math.abs(value) < 1e-7) break;
                        if (value * left > 0) lo = mid;
                        else hi = mid;
                    }
                }
                double d = cursor.point().distanceSquared(local);
                if (d < shortest && fits(local)) {
                    shortest = d;
                    match = cursor.distance();
                }
            }
            left = right;
            from = to;
        }
        path.at(match, cursor);
    }

    private double longitudinal(Vector3d local, double s) {
        path.at(s, cursor);
        return point.set(local).sub(cursor.point()).dot(cursor.tangent());
    }

    private boolean fits(Vector3d local) {
        basis().transformInverse(point.set(local).sub(cursor.point()));
        if (Math.abs(point.x) > JOIN_EPSILON || Math.abs(freeY ? point.z : point.y) > JOIN_EPSILON)
            return false;
        double d = freeY ? point.y : point.z;
        return lateralLimit == null
                || d >= lateralLimit.min() - JOIN_EPSILON && d <= lateralLimit.max() + JOIN_EPSILON;
    }

    private Quaterniond basis() {
        var t = cursor.tangent();
        frame.rotationTo(1, 0, 0, t.x(), t.y(), t.z());
        if (lateral != null) lateral.orient(cursor, frame, frame);
        return frame;
    }

    // Position at s of a point keeping the previous side offset.
    private Vector3d at(double s, Vector3d out) {
        path.at(s, cursor);
        return basis().transform(out.set(offset)).add(cursor.point());
    }

    // A bend can reverse the offset curve inside one step. Seed the local
    // solve from adjacent offset chords on both sides of such a corner.
    private void bracket(Vector3d local, double start, int span, int sign, double limit) {
        var nodes = path.points();
        int n = nodes.size() - 1;
        int index = span + (sign > 0 ? 1 : 0);
        double from = 0;
        at(start, chordStart);
        for (int count = 0; count < Math.min(4, n); count++, index += sign) {
            if (!path.closed() && (index < 0 || index > n)) break;
            double to =
                    nodes.get(Math.floorMod(index, n)).distance()
                            - start
                            + Math.floorDiv(index, n) * path.length();
            if (to == from) continue;
            if (sign * (to - limit) > 0) to = limit;
            at(start + to, chordEnd);
            slope.set(chordEnd).sub(chordStart);
            double length2 = slope.lengthSquared();
            if (length2 > 1e-18) {
                // A chord is only a first approximation to the rotating offset.
                double t = 0;
                point.set(chordStart);
                for (int k = 0; k < 3; k++) {
                    double adjust = point.sub(local).dot(slope) / length2;
                    double next = Math.clamp(t - adjust, 0, 1);
                    if (k > 0 && Math.abs(next - t) < 1e-7) break;
                    t = next;
                    double trial = from + t * (to - from);
                    double e = at(start + trial, point).distanceSquared(local);
                    if (e < error) {
                        best = trial;
                        error = e;
                    }
                    if (t == 0 || t == 1 || length2 < 1e-6) break;
                }
            }
            if (to == limit) break;
            from = to;
            chordStart.set(chordEnd);
        }
    }

    private void follow(Vector3d local, double start) {
        var axis = basis();
        axis.transformInverse(point.set(local).sub(cursor.point()));
        // Pure sideways motion must never advance the travel coordinate.
        if (Math.abs(point.x) < 1e-10
                && (freeY || Math.abs(point.y) < 1e-10)
                && (freeZ || Math.abs(point.z) < 1e-10)) return;
        axis.transformInverse(offset.set(previous).sub(cursor.point()));
        offset.x = 0;
        if (!freeY) offset.y = 0;
        if (!freeZ) offset.z = 0;
        // The continuation radius scales with actual displacement. It cannot
        // grow simply because the body is several blocks away from the rail.
        double movement = previous.distance(local);
        // At the inside of a corner, successive offset points may nearly
        // coincide even while the centreline progresses at a steady rate.
        double radius = Math.max(4 * movement, Math.abs(advance));
        double lo = path.closed() ? -radius : Math.max(-radius, -start);
        double hi = path.closed() ? radius : Math.min(radius, path.length() - start);
        int span = cursor.span();
        best = 0;
        error = axis.transform(point.set(offset)).add(cursor.point()).distanceSquared(local);
        double step = Math.clamp(advance, lo, hi);
        if (step != 0) {
            double predicted = at(start + step, point).distanceSquared(local);
            if (predicted < error) {
                best = step;
                error = predicted;
            } else at(start, point);
        }
        if (error > PREDICTION_TOLERANCE * PREDICTION_TOLERANCE) {
            if (hi > 0) bracket(local, start, span, 1, hi);
            if (lo < 0) bracket(local, start, span, -1, lo);
            at(start + best, point);
        }
        // Local least squares on the offset curve. Retain only improving
        // candidates and bound the work even at a folded or stalled bend.
        for (int i = 0; i < 4 && error > 1e-16; i++) {
            double h = Math.min(1e-5, path.length() * .5);
            if (!path.closed() && start + best + h > path.length()) h = -h;
            at(start + best + h, slope).sub(point);
            double length2 = slope.lengthSquared();
            if (length2 < 1e-18) break;
            double correction =
                    h
                            * ((local.x - point.x) * slope.x
                                    + (local.y - point.y) * slope.y
                                    + (local.z - point.z) * slope.z)
                            / length2;
            double candidate = Math.clamp(best + correction, lo, hi);
            if (Math.abs(candidate - best) < 1e-7) break;
            double next = at(start + candidate, point).distanceSquared(local);
            if (next >= error) break;
            best = candidate;
            error = next;
        }
        if (cursor.distance() != path.normalize(start + best)) path.at(start + best, cursor);
    }
}
