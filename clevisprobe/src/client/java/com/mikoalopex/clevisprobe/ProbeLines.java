package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.RailPath;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Vector3d;

/** Draws paths, anchors, ropes and motion limits in the world. */
final class ProbeLines {
    private static final class Layers {
        static final RenderType SOLID = layer(false);
        static final RenderType OCCLUDED = layer(true);

        static RenderType layer(boolean occluded) {
            var state =
                    RenderType.CompositeState.builder()
                            .setShaderState(RenderStateShard.POSITION_COLOR_SHADER);
            if (occluded)
                state.setDepthTestState(RenderStateShard.GREATER_DEPTH_TEST)
                        .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                        .setWriteMaskState(RenderStateShard.COLOR_WRITE);
            return RenderType.create(
                    occluded ? "clevis_occluded" : "clevis_lines",
                    DefaultVertexFormat.POSITION_COLOR,
                    VertexFormat.Mode.QUADS,
                    65536,
                    false,
                    false,
                    state.createCompositeState(false));
        }
    }

    static void draw(RenderLevelStageEvent event, ProbeLink.View view, Iterable<Vector3d> trail) {
        if (view.entries().isEmpty()
                && view.first() == null
                && !ProbeClient.holding(Minecraft.getInstance())) return;
        if (DisplayOptions.HIDDEN.get()) pass(event, view, trail, true);
        pass(event, view, trail, false);
    }

    private static void pass(
            RenderLevelStageEvent event,
            ProbeLink.View view,
            Iterable<Vector3d> trail,
            boolean hidden) {
        var type = hidden ? Layers.OCCLUDED : Layers.SOLID;
        var buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        var lines = new ProbeLineBatch(event, buffers.getBuffer(type), hidden);
        boolean guides = DisplayOptions.ENABLED.get();
        if (guides || view.sharing())
            for (var entry : view.entries().reversed()) {
                if (!guides && entry.slot() != -1) continue;
                if (entry.slot() == view.slot()
                        || DisplayOptions.OTHERS.get()
                        || view.sharing()
                        || entry.joint().rope() != null)
                    JointLines.joint(
                            lines, entry.joint(), entry.slot() == view.slot(), entry.slot());
            }
        if (ProbeClient.holding(Minecraft.getInstance())) PlacementLines.area(lines, view.area());
        if (DisplayOptions.PICK.get() && view.area().mode() == AreaSession.Mode.IDLE)
            PlacementLines.placement(lines, view);
        if (guides && DisplayOptions.TRAIL.get()) {
            Vector3d last = null;
            int i = 0;
            for (var next : trail) {
                if (last != null) lines.stroke(last, next, ProbeLineBatch.TRAIL);
                if (i++ % 6 == 0)
                    lines.stroke(
                            new Vector3d(next).add(0, -.09, 0),
                            new Vector3d(next).add(0, .09, 0),
                            ProbeLineBatch.TRAIL);
                last = next;
            }
        }
        buffers.endBatch(type);
    }

    static void reset() {
        JointLines.reset();
        PlacementLines.reset();
        PathOutline.clear();
    }

    static RailPath.Sample locate(
            Joint joint, RailPath path, Vector3d relative, ProbeClient.Pose a, ProbeClient.Pose b) {
        return JointLines.locate(joint, path, relative, a, b);
    }
}
