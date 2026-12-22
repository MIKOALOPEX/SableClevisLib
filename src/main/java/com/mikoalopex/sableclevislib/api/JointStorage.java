package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;
import com.mojang.logging.LogUtils;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.common.IOUtilities;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Maintenance for one open owner store in one dimension. Call on the server thread outside physics
 * callbacks. The caller controls access. Operations never delete blocks or bodies.
 */
public final class JointStorage {
    private JointStorage() {}

    static Path directory(ServerLevel level) {
        var root = level.getServer().getWorldPath(LevelResource.ROOT);
        return DimensionType.getStorageFolder(level.dimension(), root).resolve("data");
    }

    private static JointData archive(Clevis service, ResourceLocation owner) {
        service.checkMutation();
        var store = service.archives.get(Objects.requireNonNull(owner));
        if (store == null)
            throw Diagnostic.state("incompatible_file", "Incompatible joint file for %s", owner);
        return store;
    }

    /**
     * Lists retained keys whose declarations could not be restored. Waiting and failed live
     * references do not appear here.
     *
     * @param service service for the destination dimension
     * @param owner owner with an open store
     * @return immutable snapshot of the unread slot names
     * @throws IllegalStateException if the store is unavailable or access timing is invalid
     * @throws NullPointerException for null arguments
     */
    public static Set<String> unread(Clevis service, ResourceLocation owner) {
        return archive(service, owner).unreadSlots();
    }

    /**
     * Writes an independent Minecraft saved-data file before an explicit maintenance operation. The
     * backup includes current declarations, metadata, collision batches and unread records.
     *
     * @param service service for the destination dimension
     * @param owner owner with an open store
     * @return backup file name within the dimension's data/clevis-backups directory
     * @throws IllegalStateException if access timing is invalid or the store or backup is
     *     unavailable
     * @throws NullPointerException for null arguments
     */
    public static String backup(Clevis service, ResourceLocation owner) {
        var store = archive(service, owner);
        var level = service.world();
        var folder = directory(level).resolve("clevis-backups");
        var name = owner.getNamespace() + "_" + store.name + "-" + UUID.randomUUID() + ".dat";
        var root = new CompoundTag();
        root.put("data", store.save(new CompoundTag(), level.registryAccess()));
        NbtUtils.addCurrentDataVersion(root);
        try {
            Files.createDirectories(folder);
            IOUtilities.writeNbtCompressed(root, folder.resolve(name));
            return name;
        } catch (IOException | SecurityException failure) {
            LogUtils.getLogger().error("Cannot back up joint store for {}", owner, failure);
            throw Diagnostic.state("backup_failed", "Cannot back up joint store for %s", owner);
        }
    }

    /**
     * Backs up the owner store, then removes exactly the selected unread records and their
     * metadata. A stale selection or failed backup leaves all entries untouched.
     *
     * @param service service for the destination dimension
     * @param owner owner with an open store
     * @param slots non-empty subset of the keys returned by {@link #unread}
     * @return backup file name within the dimension's data/clevis-backups directory
     * @throws IllegalArgumentException for an empty set or any key that is no longer unread
     * @throws IllegalStateException if access timing is invalid or the store or backup is
     *     unavailable
     * @throws NullPointerException for null arguments or keys
     */
    public static String discardUnread(Clevis service, ResourceLocation owner, Set<String> slots) {
        var store = archive(service, owner);
        var selected = Set.copyOf(slots);
        if (selected.isEmpty() || !store.unreadSlots().containsAll(selected))
            throw Diagnostic.invalid(
                    "unread_selection", "Select only existing unread joint records");
        var backup = backup(service, owner);
        store.discardUnread(selected);
        return backup;
    }
}
