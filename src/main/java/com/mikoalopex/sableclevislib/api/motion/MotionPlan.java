package com.mikoalopex.sableclevislib.api.motion;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Point;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Segment;
import com.mikoalopex.sableclevislib.api.geometry.Routes;
import com.mikoalopex.sableclevislib.core.Diagnostic;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Ordered transforms. Layer gains use the source path's arc length before composition. The source
 * path is authored in host anchor A's frame in blocks.
 *
 * <p>A plan has exactly one enabled {@link Operation#PATH} layer, at most 64 layers, and unique
 * layer and segment identifiers. Routes hold dormant branch tails and disabled segments. Freedoms
 * and transition rates travel with the plan into the compiled rail.
 *
 * <p>Instances are immutable and safe for concurrent use.
 *
 * @param path source path in the host anchor frame
 * @param layers ordered transforms, including exactly one enabled path layer
 * @param routes branch continuations and disabled segments, {@code null} becomes {@link
 *     Routes#EMPTY}
 * @param freedoms independent follower coordinates, {@code null} becomes {@link Freedoms#NONE}
 * @param slewRate maximum linked attitude correction rate in radians per second, zero for immediate
 *     changes, {@code null} becomes {@code 4 * Math.PI}
 * @param rejoinRate initial projection correction speed in blocks per second, zero for immediate
 *     alignment, {@code null} becomes {@code 6}
 */
public record MotionPlan(
        PathDefinition path,
        List<Layer> layers,
        Routes routes,
        Freedoms freedoms,
        Double slewRate,
        Double rejoinRate) {
    /**
     * Creates a plan with default transition rates. A {@code null} routes value becomes {@link
     * Routes#EMPTY}, and a {@code null} freedoms value becomes {@link Freedoms#NONE}.
     *
     * @param path source path in the host anchor frame
     * @param layers ordered transforms
     * @param routes branch continuations and disabled segments, or {@code null}
     * @param freedoms follower coordinates, or {@code null}
     * @throws NullPointerException if {@code path}, {@code layers}, or a layer is null
     * @throws IllegalArgumentException if the layer layout is invalid, routes are invalid for the
     *     path, or segment identifiers conflict
     */
    public MotionPlan(PathDefinition path, List<Layer> layers, Routes routes, Freedoms freedoms) {
        this(path, layers, routes, freedoms, null, null);
    }

    /**
     * Maximum rate of a linked attitude correction in radians per second. Zero requests immediate
     * changes. Returns a copy with the requested rate.
     *
     * @param rate maximum rate in radians per second, zero for immediate changes
     * @return a copy with the requested rate
     * @throws IllegalArgumentException if {@code rate} is not finite or negative
     */
    public MotionPlan slew(double rate) {
        return new MotionPlan(path, layers, routes, freedoms, rate, rejoinRate);
    }

    /**
     * Initial projection correction speed in blocks per second. Zero requests immediate alignment.
     * Returns a copy with the requested rate.
     *
     * @param rate initial speed in blocks per second, zero for immediate alignment
     * @return a copy with the requested rate
     * @throws IllegalArgumentException if {@code rate} is not finite or negative
     */
    public MotionPlan rejoin(double rate) {
        return new MotionPlan(path, layers, routes, freedoms, slewRate, rate);
    }

    /**
     * Creates a plan with empty routes, no freedoms, and default transition rates.
     *
     * @param path source path in the host anchor frame
     * @param layers ordered transforms
     * @throws NullPointerException if {@code path}, {@code layers}, or a layer is null
     * @throws IllegalArgumentException if the layer layout is invalid
     */
    public MotionPlan(PathDefinition path, List<Layer> layers) {
        this(path, layers, Routes.EMPTY, Freedoms.NONE);
    }

    /** A layer operation. */
    public enum Operation {
        /**
         * Contributes the source path point after applying the orientation accumulated by earlier
         * layers. The path layer uses the parent frame and must be enabled.
         */
        PATH,
        /**
         * Rotates accumulated geometry around an axis through a pivot and composes the rotation
         * with the accumulated orientation. The angle is {@code offset + sourceDistance * gain} in
         * radians.
         */
        ROTATE,
        /**
         * Translates accumulated geometry along an axis direction by {@code offset + sourceDistance
         * * gain} blocks.
         */
        TRANSLATE
    }

    /** Reference frame for a layer's axis, pivot, and captured direction. */
    public enum Frame {
        /** Orientation accumulated by earlier layers. */
        PARENT,
        /** Host anchor A frame, independent of earlier layer orientation. */
        HOST,
        /** Travel frame with local X along the source path tangent. */
        TANGENT,
        /** Fixed frame captured from the local axes of body A. */
        BODY_A,
        /** Fixed frame captured from the local axes of body B. */
        BODY_B,
        /** Fixed frame captured from world directions. */
        WORLD;

        /**
         * Reports whether this frame requires a captured direction.
         *
         * @return {@code true} for {@link #BODY_A}, {@link #BODY_B}, and {@link #WORLD}
         */
        public boolean capturesDirection() {
            return this == BODY_A || this == BODY_B || this == WORLD;
        }
    }

    /**
     * One ordered transform over the source path. A path layer contributes the source position,
     * rotation layers rotate the accumulated geometry, and translation layers displace it.
     *
     * @param id unique layer identifier within a plan
     * @param operation layer operation
     * @param frame reference frame for axis, pivot, and captured direction
     * @param axis nonzero direction in the layer frame, normalized when applied
     * @param pivot rotation center in the layer frame, required even for other operations
     * @param offset angle in radians for ROTATE, distance in blocks for TRANSLATE, and ignored by
     *     PATH
     * @param gain radians per block for ROTATE, blocks per block for TRANSLATE, and ignored by PATH
     * @param enabled whether the layer is applied, must be true for PATH
     * @param captured fixed reference attitude, required for BODY_A, BODY_B, and WORLD and {@code
     *     null} otherwise
     */
    public record Layer(
            UUID id,
            Operation operation,
            Frame frame,
            Point axis,
            Point pivot,
            double offset,
            double gain,
            boolean enabled,
            RailPath.Attitude captured) {
        /**
         * Creates a layer without a captured direction. This constructor accepts only frames that
         * do not capture a direction.
         *
         * @param id layer identifier
         * @param operation layer operation
         * @param frame reference frame
         * @param axis nonzero direction
         * @param pivot rotation center
         * @param offset rotation angle or translation distance
         * @param gain rotation or translation gain per block
         * @param enabled whether the layer is applied
         * @throws NullPointerException if {@code id}, {@code operation}, {@code frame}, {@code
         *     axis}, or {@code pivot} is null
         * @throws IllegalArgumentException if the layer settings are invalid or the frame captures
         *     a direction
         */
        public Layer(
                UUID id,
                Operation operation,
                Frame frame,
                Point axis,
                Point pivot,
                double offset,
                double gain,
                boolean enabled) {
            this(id, operation, frame, axis, pivot, offset, gain, enabled, null);
        }

        /**
         * Validates the layer and its captured direction.
         *
         * @param id layer identifier
         * @param operation layer operation
         * @param frame reference frame
         * @param axis nonzero direction
         * @param pivot rotation center
         * @param offset rotation angle or translation distance
         * @param gain rotation or translation gain per block
         * @param enabled whether the layer is applied
         * @param captured fixed reference attitude for a capturing frame, otherwise {@code null}
         * @throws NullPointerException if {@code id}, {@code operation}, {@code frame}, {@code
         *     axis}, or {@code pivot} is null
         * @throws IllegalArgumentException if the axis has zero length, the sum of offset and gain
         *     is not finite, a rotation offset or gain exceeds {@code Math.toRadians(1e6)} in
         *     magnitude, a path layer is disabled or not in the parent frame, or the captured
         *     direction does not match the frame
         */
        public Layer {
            Objects.requireNonNull(id);
            Objects.requireNonNull(operation);
            Objects.requireNonNull(frame);
            Objects.requireNonNull(pivot);
            if (frame.capturesDirection() != (captured != null))
                throw Diagnostic.invalid(
                        "layer_frame",
                        "Capture the reference direction when setting the layer frame");
            if (axis.vector().lengthSquared() < 1e-16 || !Double.isFinite(offset + gain))
                throw Diagnostic.invalid("layer_settings", "Invalid layer axis or gain");
            if (operation == Operation.ROTATE
                    && Math.max(Math.abs(offset), Math.abs(gain)) > Math.toRadians(1e6))
                throw Diagnostic.invalid("rotation_bounds", "Rotation exceeds the supported range");
            if (operation == Operation.PATH && (!enabled || frame != Frame.PARENT))
                throw Diagnostic.invalid(
                        "path_coordinate", "The path is the independent coordinate");
        }

        /**
         * Creates an enabled rotation layer in the {@link Frame#PARENT} frame with a random UUID
         * and zero offset. The angle at source distance {@code d} is {@code d * radiansPerBlock}
         * radians.
         *
         * @param axis nonzero rotation direction in the parent frame
         * @param pivot rotation center in the parent frame
         * @param radiansPerBlock signed rotation gain in radians per block of source arc length
         * @return a new rotation layer
         * @throws NullPointerException if {@code axis} or {@code pivot} is null
         * @throws IllegalArgumentException if the axis has zero length or the gain is not finite or
         *     exceeds the supported range
         */
        public static Layer rotate(Point axis, Point pivot, double radiansPerBlock) {
            return new Layer(
                    UUID.randomUUID(),
                    Operation.ROTATE,
                    Frame.PARENT,
                    axis,
                    pivot,
                    0,
                    radiansPerBlock,
                    true);
        }

        /**
         * Creates an enabled translation layer in the {@link Frame#PARENT} frame with a random
         * UUID, zero offset, and a zero pivot. The displacement at source distance {@code d} is
         * {@code d * blocksPerBlock} blocks.
         *
         * @param axis nonzero translation direction in the parent frame
         * @param blocksPerBlock signed translation gain in blocks per block of source arc length
         * @return a new translation layer
         * @throws NullPointerException if {@code axis} is null
         * @throws IllegalArgumentException if the axis has zero length or the gain is not finite
         */
        public static Layer translate(Point axis, double blocksPerBlock) {
            return new Layer(
                    UUID.randomUUID(),
                    Operation.TRANSLATE,
                    Frame.PARENT,
                    axis,
                    Point.ZERO,
                    0,
                    blocksPerBlock,
                    true);
        }

        /**
         * A compiled route keeps the sampled direction relative to its host anchor. Returns a copy
         * expressed in a different reference frame. For a frame that captures a direction, the
         * reference direction is sampled once from the supplied anchors and world poses and stored
         * as the layer captured attitude. Non-capturing frames ignore the anchor and rotation
         * arguments.
         *
         * @param target requested reference frame
         * @param a first anchor, required for BODY_A and WORLD
         * @param b second anchor, required for BODY_B
         * @param worldA world orientation of the first anchor frame, required when target captures
         *     a direction
         * @param worldB world orientation of the second anchor frame, required when target captures
         *     a direction
         * @return a copy in the requested frame
         * @throws NullPointerException if {@code target} is null or a required anchor or rotation
         *     is null
         */
        public Layer inFrame(
                Frame target, Anchor a, Anchor b, Quaterniondc worldA, Quaterniondc worldB) {
            if (!target.capturesDirection()) return inFrame(target);
            var reference =
                    switch (target) {
                        case BODY_A -> AxisFrame.BODY_A;
                        case BODY_B -> AxisFrame.BODY_B;
                        case WORLD -> AxisFrame.WORLD;
                        default -> throw new AssertionError(target);
                    };
            var measured = new Quaterniond(worldA).conjugate().mul(worldB);
            var sample = new Quaterniond();
            reference.resolve(a, b, worldA, measured, null, null, sample);
            return new Layer(
                    id,
                    operation,
                    target,
                    axis,
                    pivot,
                    offset,
                    gain,
                    enabled,
                    new RailPath.Attitude(sample.normalize()));
        }

        /**
         * Choose the parent, host anchor or tangent without sampling a world pose. Returns a copy
         * in the target frame with no captured direction.
         *
         * @param target requested reference frame
         * @return a copy in the requested frame
         * @throws NullPointerException if {@code target} is null
         * @throws IllegalArgumentException if {@code target} captures a direction
         */
        public Layer inFrame(Frame target) {
            return new Layer(id, operation, target, axis, pivot, offset, gain, enabled);
        }

        /**
         * Returns a copy with a different enabled flag. The captured direction and all other
         * settings are preserved.
         *
         * @param value whether the layer is applied
         * @return a copy with the requested flag
         * @throws IllegalArgumentException if this is the path layer and {@code value} is false
         */
        public Layer enabled(boolean value) {
            return new Layer(id, operation, frame, axis, pivot, offset, gain, value, captured);
        }
    }

    /**
     * Creates a plan with one enabled path layer in the parent frame. The layer has a random UUID,
     * axis {@code (1, 0, 0)}, zero pivot, zero offset, gain {@code 1}, and no captured direction.
     * Routes are empty, freedoms are {@link Freedoms#NONE}, and transition rates are the defaults.
     *
     * @param path source path in the host anchor frame
     * @throws NullPointerException if {@code path} is null
     */
    public MotionPlan(PathDefinition path) {
        this(
                path,
                List.of(
                        new Layer(
                                UUID.randomUUID(),
                                Operation.PATH,
                                Frame.PARENT,
                                new Point(1, 0, 0),
                                Point.ZERO,
                                0,
                                1,
                                true)));
    }

    /**
     * Validates the plan and replaces null routes, freedoms, and transition rates with defaults.
     *
     * @param path source path in the host anchor frame
     * @param layers ordered transforms
     * @param routes branch continuations and disabled segments, {@code null} becomes {@link
     *     Routes#EMPTY}
     * @param freedoms follower coordinates, {@code null} becomes {@link Freedoms#NONE}
     * @param slewRate maximum linked attitude correction rate in radians per second, {@code null}
     *     becomes {@code 4 * Math.PI}
     * @param rejoinRate initial projection correction speed in blocks per second, {@code null}
     *     becomes {@code 6}
     * @throws NullPointerException if {@code path}, {@code layers}, or a layer is null
     * @throws IllegalArgumentException if a transition rate is not finite or negative, routes do
     *     not validate for the path, the layer count exceeds 64, the path layer is missing or
     *     repeated, or layer identifiers repeat
     */
    public MotionPlan {
        Objects.requireNonNull(path);
        layers = List.copyOf(layers);
        if (routes == null) routes = Routes.EMPTY;
        if (freedoms == null) freedoms = Freedoms.NONE;
        if (rejoinRate == null) rejoinRate = 6d;
        if (!Double.isFinite(rejoinRate) || rejoinRate < 0)
            throw Diagnostic.invalid("rejoin_speed", "Rejoin speed must be non-negative");
        if (slewRate == null) slewRate = 4 * Math.PI;
        if (!Double.isFinite(slewRate) || slewRate < 0)
            throw Diagnostic.invalid(
                    "attitude_speed", "Attitude transition speed must be non-negative");
        routes.validate(path);
        if (layers.size() > 64
                || layers.stream().filter(l -> l.operation == Operation.PATH).count() != 1
                || layers.stream().map(Layer::id).distinct().count() != layers.size())
            throw Diagnostic.invalid(
                    "layer_layout", "Expected one path and unique layer IDs (max 64)");
    }

    /**
     * Returns a copy with a different source path. Layers, routes, freedoms, and transition rates
     * are preserved. Existing routes are validated against the new path.
     *
     * @param definition new source path
     * @return a copy with the requested path
     * @throws NullPointerException if {@code definition} is null
     * @throws IllegalArgumentException if the existing routes are invalid for the new path
     */
    public MotionPlan withPath(PathDefinition definition) {
        return new MotionPlan(definition, layers, routes, freedoms, slewRate, rejoinRate);
    }

    /**
     * Returns a copy with different follower coordinates. Other settings are preserved. A {@code
     * null} value selects {@link Freedoms#NONE}.
     *
     * @param value follower coordinates, or {@code null}
     * @return a copy with the requested coordinates
     */
    public MotionPlan withFreedoms(Freedoms value) {
        return new MotionPlan(path, layers, routes, value, slewRate, rejoinRate);
    }

    /**
     * Returns a copy with different branch routes. Other settings are preserved. A {@code null}
     * value selects {@link Routes#EMPTY}. Routes are validated against the current path.
     *
     * @param value branch routes, or {@code null}
     * @return a copy with the requested routes
     * @throws IllegalArgumentException if routes are invalid for the current path, including
     *     identifier conflicts, missing segments, missing skipped segments, or cycles
     */
    public MotionPlan withRoutes(Routes value) {
        return new MotionPlan(path, layers, value, freedoms, slewRate, rejoinRate);
    }

    /**
     * Adds branches at middle nodes of an open path. The new branch begins at the end of the given
     * segment and remains dormant until selected. The active route does not change.
     *
     * @param incoming zero-based index of the segment whose endpoint starts the branch
     * @param alternative non-empty branch tail
     * @return a copy with the branch added
     * @throws NullPointerException if {@code alternative} or a tail element is null
     * @throws IndexOutOfBoundsException if {@code incoming} is negative
     * @throws IllegalArgumentException if the path is closed, {@code incoming} is the last segment
     *     or beyond it, the tail is empty, or the resulting routes are invalid
     */
    public MotionPlan fork(int incoming, List<Segment> alternative) {
        if (path.closed() || incoming >= path.segments().size() - 1)
            throw Diagnostic.invalid(
                    "branch_location", "Add branches at middle nodes of an open path");
        return withRoutes(routes.fork(path.segments().get(incoming).id(), alternative));
    }

    /**
     * Swap the outgoing continuation, preserving the incoming span and nested switches. Makes the
     * selected branch tail the active continuation. The previously active continuation after the
     * branch point becomes that exit's new tail, which allows the choice to be reversed. Segments
     * before the branch point, other exits, layers, freedoms, and transition rates are preserved.
     *
     * @param exit zero-based branch exit index
     * @return a copy with the selected continuation active
     * @throws IndexOutOfBoundsException if {@code exit} is out of range
     * @throws IllegalArgumentException if the path is closed, the branch point is not an interior
     *     segment of the current route, or the resulting routes are invalid
     */
    public MotionPlan selectExit(int exit) {
        if (path.closed()) throw Diagnostic.invalid("closed_loop", "Open the loop first");
        var choices = new ArrayList<>(routes.exits());
        var chosen = choices.get(exit);
        var list = new ArrayList<>(path.segments());
        int i = 0;
        while (i < list.size() && !list.get(i).id().equals(chosen.at())) i++;
        if (i >= list.size() - 1)
            throw Diagnostic.invalid(
                    "branch_node", "Branch point is not in the middle of the current route");
        var old = list.subList(i + 1, list.size());
        choices.set(exit, new Routes.Exit(chosen.at(), old));
        old.clear();
        list.addAll(chosen.tail());
        return new MotionPlan(
                new PathDefinition(path.start(), list, false),
                layers,
                new Routes(choices, routes.skipped()),
                freedoms,
                slewRate,
                rejoinRate);
    }

    /**
     * Moves a source path segment to a new position and returns a copy. Other plan settings are
     * preserved. The destination index is interpreted after the source segment is removed.
     *
     * @param from zero-based source segment index
     * @param to zero-based destination index in the list after removal
     * @return a copy with the new segment order
     * @throws IndexOutOfBoundsException if either index is out of range
     * @throws IllegalArgumentException if the reordered path is invalid
     */
    public MotionPlan moveSegment(int from, int to) {
        var list = new ArrayList<>(path.segments());
        list.add(to, list.remove(from));
        return withPath(new PathDefinition(path.start(), list, path.closed()));
    }

    /**
     * Appends a layer and returns a validated copy.
     *
     * @param layer layer to add
     * @return a copy with the layer appended
     * @throws NullPointerException if {@code layer} is null
     * @throws IllegalArgumentException if the resulting plan violates the layer layout
     */
    public MotionPlan add(Layer layer) {
        var copy = new ArrayList<>(layers);
        copy.add(layer);
        return new MotionPlan(path, copy, routes, freedoms, slewRate, rejoinRate);
    }

    /**
     * Replaces the layer at an index and returns a validated copy.
     *
     * @param index zero-based layer index
     * @param layer replacement layer
     * @return a copy with the replacement
     * @throws IndexOutOfBoundsException if {@code index} is out of range
     * @throws NullPointerException if {@code layer} is null
     * @throws IllegalArgumentException if the resulting plan violates the layer layout
     */
    public MotionPlan replace(int index, Layer layer) {
        var copy = new ArrayList<>(layers);
        copy.set(index, layer);
        return new MotionPlan(path, copy, routes, freedoms, slewRate, rejoinRate);
    }

    /**
     * Moves a layer within the ordered list and returns a validated copy. The destination index is
     * interpreted after the source layer is removed.
     *
     * @param from zero-based source layer index
     * @param to zero-based destination index in the list after removal
     * @return a copy with the new layer order
     * @throws IndexOutOfBoundsException if either index is out of range
     */
    public MotionPlan move(int from, int to) {
        var copy = new ArrayList<>(layers);
        copy.add(to, copy.remove(from));
        return new MotionPlan(path, copy, routes, freedoms, slewRate, rejoinRate);
    }

    /**
     * Removes the layer at an index and returns a validated copy.
     *
     * @param index zero-based layer index
     * @return a copy without that layer
     * @throws IndexOutOfBoundsException if {@code index} is out of range
     * @throws IllegalArgumentException if the remaining layers violate the layer layout
     */
    public MotionPlan remove(int index) {
        var copy = new ArrayList<>(layers);
        copy.remove(index);
        return new MotionPlan(path, copy, routes, freedoms, slewRate, rejoinRate);
    }

    /**
     * Evaluated pose in the host anchor frame. The point uses blocks and the orientation is
     * expected to be a unit rotation. The components are mutable objects owned by the pose and are
     * not copied.
     *
     * @param point host-frame point in blocks
     * @param orientation host-frame orientation
     */
    public record Pose(Vector3d point, Quaterniond orientation) {}

    /**
     * Evaluates enabled layers in order at a point on the source path. The result starts at the
     * origin with identity orientation. A path layer adds the source point after applying the
     * accumulated orientation. A rotation layer rotates the accumulated point around its pivot and
     * composes its rotation with the accumulated orientation. A translation layer displaces the
     * accumulated point. Each non-path layer uses {@code offset + distance * gain} in its own
     * frame. Disabled layers are skipped.
     *
     * @param position source path point in the host anchor frame, in blocks
     * @param tangent unit source path tangent
     * @param distance source path arc length in blocks before composition
     * @return a new pose in the host anchor frame
     * @throws NullPointerException if {@code position} is null or if an enabled tangent-frame layer
     *     requires a null {@code tangent}
     */
    public Pose evaluate(Vector3d position, Vector3d tangent, double distance) {
        var p = new Vector3d();
        var orientation = new Quaterniond();
        for (var layer : layers) {
            if (!layer.enabled) continue;
            if (layer.operation == Operation.PATH) {
                p.add(orientation.transform(new Vector3d(position)));
                continue;
            }
            double value = layer.offset + distance * layer.gain;
            var frame =
                    switch (layer.frame) {
                        case HOST -> new Quaterniond();
                        case BODY_A, BODY_B, WORLD -> layer.captured.copy();
                        case PARENT -> orientation;
                        case TANGENT ->
                                new Quaterniond().rotationTo(new Vector3d(1, 0, 0), tangent);
                    };
            var direction = frame.transform(layer.axis.vector().normalize());
            if (layer.operation == Operation.TRANSLATE) p.fma(value, direction);
            else {
                var r =
                        new Quaterniond()
                                .rotationAxis(value, direction.x, direction.y, direction.z);
                var pivot = frame.transform(layer.pivot.vector());
                p.add(pivot).sub(r.transform(new Vector3d(pivot)));
                orientation.premul(r).normalize();
            }
        }
        return new Pose(p, orientation);
    }

    /**
     * Distance along the compiled route. Segment indices exclude disabled spans. Converts a segment
     * position in the active route into a distance from the route origin. Segment indices count
     * active segments only, so skipped segments do not occupy an index.
     *
     * @param segment zero-based active segment index
     * @param fraction fraction of the segment from its start, from {@code 0} through {@code 1}
     *     inclusive
     * @return travel distance in blocks from the start of the active route
     * @throws IllegalArgumentException if {@code segment} or {@code fraction} is out of range or
     *     the active route is invalid or cannot be compiled
     */
    public double distanceAt(int segment, double fraction) {
        int n = routes.active(path).segments().size();
        if (segment < 0 || segment >= n || !(fraction >= 0 && fraction <= 1))
            throw Diagnostic.invalid(
                    "segment_position", "Segment number or segment fraction is out of range");
        int[] ends = new int[n + 1];
        var table = MotionCompiler.compile(this, 1, List.of(), ends).points();
        double start = table.get(ends[segment]).distance();
        return start + (table.get(ends[segment + 1]).distance() - start) * fraction;
    }

    /**
     * Compiles the active route and enabled layers into a rail path in the host anchor frame. The
     * compiled path retains this plan when no bake transforms are used.
     *
     * @return a compiled rail path
     * @throws IllegalArgumentException if the active route cannot be compiled or exceeds the sample
     *     limit
     */
    public RailPath compile() {
        return MotionCompiler.compile(this);
    }

    /**
     * A caller-supplied transform applied during baking. Transforms run after all enabled layers,
     * receive a fresh tangent copy and the source distance for each sample, and propagate runtime
     * exceptions to the caller of {@link MotionPlan#bake}.
     */
    @FunctionalInterface
    public interface Transform {
        /**
         * Transforms a pose at one compiled sample.
         *
         * @param input pose after the ordered layers and any earlier transforms
         * @param tangent unit source path tangent at the sample, a fresh copy for this call
         * @param sourceDistance source path arc length in blocks
         * @return transformed pose, must not be null
         */
        Pose apply(Pose input, Vector3d tangent, double sourceDistance);
    }

    /**
     * Bake arbitrary caller functions after the ordered layers. The sampled result survives reload.
     * Transforms run in order after the enabled layers at every compiled sample and receive the
     * source tangent and distance. The returned rail path has no editable plan.
     *
     * @param minimumSamplesPerSegment minimum samples per active segment, from {@code 1} through
     *     {@code 4096}
     * @param transforms one or more transforms applied in order
     * @return a baked rail path without an editable plan
     * @throws IllegalArgumentException if branch exits are present, the sample minimum is out of
     *     range, no transform is supplied, or the route cannot be compiled or exceeds the sample
     *     limit
     * @throws NullPointerException if the transform array or an element is null
     */
    public RailPath bake(int minimumSamplesPerSegment, Transform... transforms) {
        if (!routes.exits().isEmpty())
            throw Diagnostic.invalid("single_route", "Select a single route before baking");
        if (minimumSamplesPerSegment < 1
                || minimumSamplesPerSegment > 4096
                || transforms.length == 0)
            throw Diagnostic.invalid("sampling_settings", "Invalid sampling settings");
        return MotionCompiler.compile(this, minimumSamplesPerSegment, List.of(transforms));
    }
}
