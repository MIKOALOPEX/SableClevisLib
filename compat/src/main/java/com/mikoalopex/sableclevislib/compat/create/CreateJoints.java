package com.mikoalopex.sableclevislib.compat.create;

import com.mikoalopex.sableclevislib.compat.common.BlueprintFrames;
import com.mikoalopex.sableclevislib.compat.common.BlueprintHooks.SkipReason;
import com.mikoalopex.sableclevislib.compat.common.BlueprintJoints;

import dev.ryanhcode.sable.api.schematic.SubLevelSchematicSerializationContext;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Collection;
import java.util.UUID;

/** Associates a server snapshot with the temporary body IDs assigned by Sable during export. */
public final class CreateJoints {
    public static final String KEY = "sableclevislib:joints";
    public static final int MAX_BODIES = 512;

    private CreateJoints() {}

    public static CompoundTag capture(ServerLevel level, Collection<UUID> bodies) {
        var result = new CompoundTag();
        var container = SubLevelContainer.getContainer(level);
        if (container == null || bodies.isEmpty() || bodies.size() > MAX_BODIES) return result;
        var frames = new ArrayList<BlueprintFrames>();
        var sources = new ListTag();
        for (var id : bodies) {
            var body = container.getSubLevel(id);
            if (body == null || body.isRemoved()) continue;
            var bounds = body.getPlot().getBoundingBox();
            var origin = new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ());
            var tag = new CompoundTag();
            tag.putUUID("source", id);
            tag.putLong("origin", origin.asLong());
            frames.add(BlueprintFrames.relative(sources.size(), id, origin));
            sources.add(tag);
        }
        BlueprintJoints.save(level, frames, result);
        if (!result.isEmpty()) result.put("bodies", sources);
        return result;
    }

    public static void export(Level level, CompoundTag root) {
        var context = SubLevelSchematicSerializationContext.getCurrentContext();
        if (context == null
                || context.getType() != SubLevelSchematicSerializationContext.Type.SAVE
                || context.getMappings().isEmpty()) return;
        var data =
                level instanceof ServerLevel server
                        ? capture(server, context.getMappings().keySet())
                        : QuillNetwork.current();
        if (data == null || data.isEmpty()) return;
        ListTag frames = data.getList("bodies", Tag.TAG_COMPOUND);
        for (int i = 0; i < frames.size(); i++) {
            var tag = frames.getCompound(i);
            var mapping = context.getMapping(tag.getUUID("source"));
            if (mapping != null
                    && mapping.transform()
                            .apply(BlockPos.of(tag.getLong("origin")))
                            .equals(BlockPos.ZERO)) tag.putUUID("template", mapping.newUUID());
            tag.remove("origin");
        }
        var entries = data.getList("entries", Tag.TAG_COMPOUND);
        var notices = data.getList("skipped", Tag.TAG_COMPOUND);
        notices.removeIf(
                item -> !frames.getCompound(((CompoundTag) item).getInt("a")).hasUUID("template"));
        // The client prefetch may include a plot which the final Sable template omits.
        entries.removeIf(
                item -> {
                    var row = (CompoundTag) item;
                    boolean a = frames.getCompound(row.getInt("a")).hasUUID("template");
                    boolean b = frames.getCompound(row.getInt("b")).hasUUID("template");
                    if (a && b) return false;
                    if (a != b && row.hasUUID("bodyA") && row.hasUUID("bodyB")) {
                        var notice = new CompoundTag();
                        notice.putString("owner", row.getString("owner"));
                        notice.putUUID("id", row.getUUID("id"));
                        notice.putInt("a", row.getInt(a ? "a" : "b"));
                        notice.putUUID("bodyA", row.getUUID(a ? "bodyA" : "bodyB"));
                        notice.putIntArray("fromA", row.getIntArray(a ? "fromA" : "fromB"));
                        notice.putString("reason", SkipReason.OUTSIDE_SELECTION.name());
                        notices.add(notice);
                    }
                    return true;
                });
        if (entries.isEmpty()) data.remove("entries");
        if (notices.isEmpty()) data.remove("skipped");
        else data.put("skipped", notices);
        if (!entries.isEmpty() || !notices.isEmpty()) root.put(KEY, data);
    }

    public static void restore(
            ServerLevel level, CompoundTag data, SubLevelSchematicSerializationContext context) {
        if (data == null
                || data.isEmpty()
                || context == null
                || context.getType() != SubLevelSchematicSerializationContext.Type.PLACE) return;
        var frames = data.getList("bodies", Tag.TAG_COMPOUND);
        if (frames.size() > MAX_BODIES) return;
        BlueprintJoints.place(
                level,
                data,
                (index, source) -> {
                    var frame = frames.getCompound(index);
                    if (!frame.getUUID("source").equals(source))
                        throw new IllegalArgumentException("Conflicting source body");
                    var mapping = context.getMapping(frame.getUUID("template"));
                    if (mapping == null) throw new IllegalArgumentException("Unplaced body");
                    return new BlueprintFrames(
                            index, mapping.newUUID(), mapping.transform().apply(BlockPos.ZERO));
                },
                ignored -> UUID.randomUUID());
    }
}
