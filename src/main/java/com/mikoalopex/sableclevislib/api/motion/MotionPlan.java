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

/** Ordered transforms. Layer gains use the source path's arc length before composition. */
public record MotionPlan(
        PathDefinition path,
        List<Layer> layers,
        Routes routes,
        Freedoms freedoms,
        Double slewRate,
        Double rejoinRate) {
    public MotionPlan(PathDefinition path, List<Layer> layers, Routes routes, Freedoms freedoms) {
        this(path, layers, routes, freedoms, null, null);
    }

    /**
     * Maximum rate of a linked attitude correction in radians/s. Zero requests immediate changes.
     */
    public MotionPlan slew(double rate) {
        return new MotionPlan(path, layers, routes, freedoms, rate, rejoinRate);
    }

    /** Initial projection correction speed in blocks/s. Zero requests immediate alignment. */
    public MotionPlan rejoin(double rate) {
        return new MotionPlan(path, layers, routes, freedoms, slewRate, rate);
    }

    public MotionPlan(PathDefinition path, List<Layer> layers) {
        this(path, layers, Routes.EMPTY, Freedoms.NONE);
    }

    public enum Operation {
        PATH,
        ROTATE,
        TRANSLATE
    }

    public enum Frame {
        PARENT,
        HOST,
        TANGENT,
        BODY_A,
        BODY_B,
        WORLD;

        public boolean capturesDirection() {
            return this == BODY_A || this == BODY_B || this == WORLD;
        }
    }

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

        /** A compiled route keeps the sampled direction relative to its host anchor. */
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

        /** Choose the parent, host anchor or tangent without sampling a world pose. */
        public Layer inFrame(Frame target) {
            return new Layer(id, operation, target, axis, pivot, offset, gain, enabled);
        }

        public Layer enabled(boolean value) {
            return new Layer(id, operation, frame, axis, pivot, offset, gain, value, captured);
        }
    }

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

    public MotionPlan withPath(PathDefinition definition) {
        return new MotionPlan(definition, layers, routes, freedoms, slewRate, rejoinRate);
    }

    public MotionPlan withFreedoms(Freedoms value) {
        return new MotionPlan(path, layers, routes, value, slewRate, rejoinRate);
    }

    public MotionPlan withRoutes(Routes value) {
        return new MotionPlan(path, layers, value, freedoms, slewRate, rejoinRate);
    }

    public MotionPlan fork(int incoming, List<Segment> alternative) {
        if (path.closed() || incoming >= path.segments().size() - 1)
            throw Diagnostic.invalid(
                    "branch_location", "Add branches at middle nodes of an open path");
        return withRoutes(routes.fork(path.segments().get(incoming).id(), alternative));
    }

    /** Swap the outgoing continuation, preserving the incoming span and nested switches. */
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

    public MotionPlan moveSegment(int from, int to) {
        var list = new ArrayList<>(path.segments());
        list.add(to, list.remove(from));
        return withPath(new PathDefinition(path.start(), list, path.closed()));
    }

    public MotionPlan add(Layer layer) {
        var copy = new ArrayList<>(layers);
        copy.add(layer);
        return new MotionPlan(path, copy, routes, freedoms, slewRate, rejoinRate);
    }

    public MotionPlan replace(int index, Layer layer) {
        var copy = new ArrayList<>(layers);
        copy.set(index, layer);
        return new MotionPlan(path, copy, routes, freedoms, slewRate, rejoinRate);
    }

    public MotionPlan move(int from, int to) {
        var copy = new ArrayList<>(layers);
        copy.add(to, copy.remove(from));
        return new MotionPlan(path, copy, routes, freedoms, slewRate, rejoinRate);
    }

    public MotionPlan remove(int index) {
        var copy = new ArrayList<>(layers);
        copy.remove(index);
        return new MotionPlan(path, copy, routes, freedoms, slewRate, rejoinRate);
    }

    public record Pose(Vector3d point, Quaterniond orientation) {}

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

    /** Distance along the compiled route. Segment indices exclude disabled spans. */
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

    public RailPath compile() {
        return MotionCompiler.compile(this);
    }

    @FunctionalInterface
    public interface Transform {
        Pose apply(Pose input, Vector3d tangent, double sourceDistance);
    }

    /**
     * Bake arbitrary caller functions after the ordered layers. The sampled result survives reload.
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
