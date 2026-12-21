package com.mikoalopex.sableclevislib.compat.common;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.JointOptions;
import com.mikoalopex.sableclevislib.api.Mount;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.Objects;
import java.util.UUID;

/**
 * Maps both picked and solver anchors between plot and blueprint coordinates. The host rotates the
 * bodies. Supply one frame per body, using the same integer ID during capture and placement.
 *
 * @param blueprintId body index scoped to one blueprint
 * @param body source UUID on capture or newly allocated UUID on placement
 * @param offset translation in blocks to add to each anchor in this direction
 */
public record BlueprintFrames(int blueprintId, UUID body, BlockPos offset) {
    /**
     * Takes a stable copy of the translation, even when the host reuses a mutable block position.
     *
     * @param blueprintId unique body index in the blueprint
     * @param body body UUID for this direction
     * @param offset translation to add, in blocks
     * @throws NullPointerException if the body or offset is null
     */
    public BlueprintFrames {
        Objects.requireNonNull(body, "body");
        offset = offset.immutable();
    }

    /**
     * Creates a capture frame that subtracts the storage origin.
     *
     * @param id unique body index
     * @param source original body UUID
     * @param origin block origin of the saved coordinate system in the source plot
     * @return translation from plot coordinates to blueprint coordinates
     * @throws NullPointerException if the origin or source is null
     */
    public static BlueprintFrames relative(int id, UUID source, BlockPos origin) {
        return new BlueprintFrames(id, source, origin.multiply(-1));
    }

    private Anchor move(ServerLevel level, Anchor anchor) {
        var p = anchor.point().add(offset.getX(), offset.getY(), offset.getZ());
        return Anchor.local(level, body, p, anchor.frame());
    }

    static Joint map(
            ServerLevel level, Joint joint, BlueprintFrames first, BlueprintFrames second) {
        var options = joint.options();
        var mount = joint.mount();
        if (mount != null) {
            mount =
                    new Mount(
                            first.move(level, mount.first()),
                            second.move(level, mount.second()),
                            mount.method());
            options =
                    new JointOptions(
                            options.contacts(),
                            options.load(),
                            options.rope(),
                            mount,
                            options.movement(),
                            options.rotation());
        }
        return new Joint(
                joint.kind(),
                first.move(level, joint.a()),
                second.move(level, joint.b()),
                joint.motion(),
                options);
    }
}
