package com.mikoalopex.sableclevislib.compat.toolgun;

import com.enxv.aeronauticsstructuretool.blueprint.codec.BlueprintArchiveCodec;
import com.enxv.aeronauticsstructuretool.blueprint.geometry.LoadedSubLevelCoordinates;
import com.enxv.aeronauticsstructuretool.blueprint.geometry.PlotBlockTransform;
import com.enxv.aeronauticsstructuretool.blueprint.model.CapturePlan;
import com.enxv.aeronauticsstructuretool.blueprint.model.CapturedBlueprintArchive;
import com.enxv.aeronauticsstructuretool.blueprint.model.LoadedSubLevel;
import com.enxv.aeronauticsstructuretool.vehicle.container.PortableContainerStorage;
import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.JointSnapshot;
import com.mikoalopex.sableclevislib.compat.BlueprintOwners;
import com.mikoalopex.sableclevislib.compat.common.BlueprintFrames;
import com.mikoalopex.sableclevislib.compat.common.BlueprintJoints;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;

import dev.ryanhcode.sable.sublevel.ServerSubLevel;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Bridges native Toolgun archives and the common joint codec without changing block data. */
public final class ToolgunJoints {
    public static final String KEY = "sableclevislib:joints";

    private ToolgunJoints() {}

    public static void save(ServerLevel level, CapturePlan plan, CompoundTag root) {
        if (plan.sublevels().isEmpty()) return;
        var frames = new ArrayList<BlueprintFrames>();
        var ids = new ListTag();
        for (var captured : plan.sublevels()) {
            var body = captured.subLevel();
            var origin = PlotBlockTransform.capture(body).toGlobalBlockPos(BlockPos.ZERO);
            frames.add(BlueprintFrames.relative(frames.size(), body.getUniqueId(), origin));
            ids.add(NbtUtils.createUUID(captured.blueprintId()));
        }
        var data = new CompoundTag();
        var result = BlueprintJoints.captureDetailed(level, frames, data);
        if (result.saved() == 0 && result.skipped() == 0) return;
        if (result.skipped() > 0) data.putInt("noticeCount", result.skipped());
        data.putInt("count", result.saved());
        data.put("bodies", ids);
        root.put(KEY, data);
    }

    /** Verify the prepared item before the host writes its receipt or removes the first body. */
    public static void verify(
            ServerLevel level,
            List<ServerSubLevel> bodies,
            CapturedBlueprintArchive saved,
            ItemStack prepared)
            throws IOException {
        var service = Clevis.in(level);
        var selection = new HashSet<UUID>();
        for (var body : bodies) selection.add(body.getUniqueId());
        var required = new HashSet<Clevis.Key>();
        var excluded = new HashSet<Clevis.Key>();
        for (var id : selection) {
            for (var ref : service.connected(id)) {
                var key = ref.key();
                if (ref.temporary()
                        || !BlueprintOwners.registered(key.owner())
                        || key.uuid().isEmpty()) continue;
                var joint = ref.request();
                var other = id.equals(joint.a().body()) ? joint.b().body() : joint.a().body();
                // Pair exclusions must never pull unrelated bodies into the container.
                if (other == null || ref.independentCollision() && !selection.contains(other)) {
                    if (BlueprintOwners.hooks(key.owner()) != null
                            && JointSnapshot.hasStore(service, key.owner())) excluded.add(key);
                    continue;
                }
                if (!selection.contains(other)
                        || ref.phase() != Phase.ACTIVE
                        || !JointSnapshot.hasStore(service, key.owner()))
                    throw new IOException("Cannot pack an incomplete Clevis connection");
                required.add(key);
            }
        }
        if (required.isEmpty() && excluded.isEmpty()) return;
        byte[] bytes = PortableContainerStorage.readStoredBlueprint(prepared);
        var data = BlueprintArchiveCodec.decode(bytes).getCompound(KEY);
        if (!Arrays.equals(bytes, saved.fileContents())
                && !data.equals(
                        BlueprintArchiveCodec.decode(saved.fileContents()).getCompound(KEY)))
            throw new IOException("Clevis data changed while preparing the container");
        if (data.getInt("count") != required.size()
                || data.getInt("noticeCount") != excluded.size()
                || data.getList("bodies", Tag.TAG_INT_ARRAY).size() != selection.size())
            throw new IOException("Missing Clevis data in the prepared container");
        verifyKeys(data.getList("entries", Tag.TAG_COMPOUND), required);
        verifyKeys(data.getList("skipped", Tag.TAG_COMPOUND), excluded);
    }

    private static void verifyKeys(ListTag entries, HashSet<Clevis.Key> required)
            throws IOException {
        if (entries.size() != required.size())
            throw new IOException("Incomplete Clevis container data");
        for (int i = 0; i < entries.size(); i++) {
            var row = entries.getCompound(i);
            if (!required.remove(
                    Clevis.Key.of(
                            ResourceLocation.parse(row.getString("owner")), row.getUUID("id"))))
                throw new IOException("Unexpected Clevis entry in the prepared container");
        }
    }

    public static void place(
            ServerLevel level, CompoundTag data, Map<UUID, LoadedSubLevel> loaded, boolean strict) {
        var ids = data.getList("bodies", Tag.TAG_INT_ARRAY);
        BlueprintJoints.Destination destination =
                (index, source) -> {
                    if (index < 0 || index >= ids.size())
                        throw new IllegalArgumentException("Missing Toolgun frame");
                    var body = loaded.get(NbtUtils.loadUUID(ids.get(index)));
                    if (body == null || !source.equals(body.saved().originalId()))
                        throw new IllegalArgumentException("Unmatched Toolgun body");
                    // Toolgun handles the vertical layout and rotates the plot itself.
                    return new BlueprintFrames(
                            index,
                            body.subLevel().getUniqueId(),
                            LoadedSubLevelCoordinates.toGlobalBlockPos(body, BlockPos.ZERO));
                };
        if (strict) {
            int count = data.getInt("count");
            int notices = data.getInt("noticeCount");
            if (!data.contains("count", Tag.TAG_INT)
                    || data.contains("noticeCount") && !data.contains("noticeCount", Tag.TAG_INT)
                    || count + notices < 1
                    || notices != data.getList("skipped", Tag.TAG_COMPOUND).size()
                    || count != data.getList("entries", Tag.TAG_COMPOUND).size()
                    || ids.size() != loaded.size())
                throw new IllegalArgumentException("Incomplete Clevis container data");
            BlueprintJoints.restore(level, data, destination, ignored -> UUID.randomUUID());
        } else BlueprintJoints.place(level, data, destination, ignored -> UUID.randomUUID());
    }
}
