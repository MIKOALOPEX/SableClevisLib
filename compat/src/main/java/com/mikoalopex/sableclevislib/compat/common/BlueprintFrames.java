package com.mikoalopex.sableclevislib.compat.common;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.JointOptions;
import com.mikoalopex.sableclevislib.api.Mount;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

import java.util.UUID;

/** Both picks and solver frames use plot coordinates. The host rotates the plots themselves. */
public record BlueprintFrames(int blueprintId, UUID body, BlockPos offset) {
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
