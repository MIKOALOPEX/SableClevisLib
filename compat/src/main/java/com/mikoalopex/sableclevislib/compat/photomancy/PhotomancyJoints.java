package com.mikoalopex.sableclevislib.compat.photomancy;

import com.mikoalopex.sableclevislib.compat.common.BlueprintFrames;
import com.mikoalopex.sableclevislib.compat.common.BlueprintJoints;

import dev.rew1nd.sableschematicapi.api.blueprint.BlueprintPlaceSession;
import dev.rew1nd.sableschematicapi.api.blueprint.BlueprintSaveSession;
import dev.rew1nd.sableschematicapi.api.blueprint.SableBlueprintEvent;
import dev.rew1nd.sableschematicapi.api.blueprint.SableBlueprintEventRegistry;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;

/** Adapts Photomancy's selection and placement sessions to the shared joint codec. */
public final class PhotomancyJoints implements SableBlueprintEvent {
    private PhotomancyJoints() {}

    public static void register() {
        SableBlueprintEventRegistry.register(new PhotomancyJoints());
    }

    @Override
    public ResourceLocation id() {
        return ResourceLocation.fromNamespaceAndPath("sableclevislib", "joints");
    }

    @Override
    public void onSaveAfterBlocks(BlueprintSaveSession session, CompoundTag data) {
        var frames = new ArrayList<BlueprintFrames>();
        for (var frame : session.frames())
            frames.add(
                    BlueprintFrames.relative(
                            frame.blueprintId(), frame.sourceUuid(), frame.blocksOrigin()));
        BlueprintJoints.save(session.level(), frames, data);
    }

    @Override
    public void onPlaceAfterBlocks(BlueprintPlaceSession session, CompoundTag data) {
        BlueprintJoints.place(
                session.level(),
                data,
                (id, source) -> {
                    var body = session.placedSubLevel(id);
                    var origin = session.placedBlockOrigin(id);
                    if (body == null
                            || origin == null
                            || !body.getUniqueId().equals(session.mapSubLevel(source)))
                        throw new IllegalArgumentException("Missing destination body");
                    return new BlueprintFrames(id, body.getUniqueId(), origin);
                },
                session::allocateMappedUuid);
    }
}
