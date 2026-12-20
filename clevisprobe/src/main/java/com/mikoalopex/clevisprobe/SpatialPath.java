package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mikoalopex.sableclevislib.api.geometry.Curves;
import com.mikoalopex.sableclevislib.api.geometry.Curves.Shape;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Point;
import com.mikoalopex.sableclevislib.api.geometry.PathDefinition.Segment;
import com.mikoalopex.sableclevislib.api.motion.MotionPlan;

import java.util.ArrayList;

/** Shape defaults shared by placement previews and the route editor. */
final class SpatialPath {
    static PathDefinition insert(PathDefinition path, int at, Shape shape, Point end) {
        var list = new ArrayList<>(path.segments());
        if (at < 0 || at > list.size() || at == list.size() && path.closed())
            throw Text.invalid("sableclevistest.spatial_path.select_a_valid_insertion_position");
        list.addAll(at, Curves.between(shape, path.from(at), end).segments());
        return new PathDefinition(path.start(), list, path.closed());
    }

    static MotionPlan replace(MotionPlan plan, int at, Shape shape) {
        var path = plan.path();
        var list = new ArrayList<>(path.segments());
        var old = list.remove(at);
        if (old.kind().name().equals(shape.name())) return plan;
        if (plan.routes().skipped().contains(old.id()))
            throw Text.invalid(
                    "sableclevistest.spatial_path.enable_this_segment_before_changing_its");
        var spans = Curves.between(shape, path.from(at), old.end()).segments();
        list.addAll(at, spans);
        // A branch belongs to the original endpoint, even when it now follows several cubics.
        var last = spans.getLast();
        list.set(
                at + spans.size() - 1,
                new Segment(old.id(), last.kind(), old.end(), last.first(), last.second()));
        return plan.withPath(new PathDefinition(path.start(), list, path.closed()));
    }

    static RailPath path(Anchor start, Anchor end, Bench.Mode mode) {
        var offset = start.frame().transformInverse(end.point().sub(start.point()));
        return new MotionPlan(Curves.between(mode.shape, Point.ZERO, new Point(offset))).compile();
    }
}
