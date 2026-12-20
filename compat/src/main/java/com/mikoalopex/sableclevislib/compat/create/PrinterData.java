package com.mikoalopex.sableclevislib.compat.create;

import com.simibubi.create.content.schematics.SchematicPrinter;

import dev.ryanhcode.sable.neoforge.mixinterface.compatibility.create.schematics.SchematicLevelExtension;
import dev.ryanhcode.sable.neoforge.mixinterface.compatibility.create.schematics.SchematicLevelExtension.SchematicSubLevel;
import dev.ryanhcode.sable.neoforge.mixinterface.compatibility.create.schematics.SchematicPrinterExtension;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/** Capture only the matching item read within one creative placement or cannon initialization. */
public final class PrinterData implements AutoCloseable {
    private static final ThreadLocal<PrinterData> ACTIVE = new ThreadLocal<>();
    private final PrinterData previous;
    private final ItemStack item;
    private final boolean cannon;
    private CompoundTag joints;
    private int bodyHash;
    private boolean read;

    private PrinterData(ItemStack item, boolean cannon) {
        this.item = item;
        this.cannon = cannon;
        previous = ACTIVE.get();
        ACTIVE.set(this);
    }

    public static PrinterData open(ItemStack item, boolean cannon) {
        return new PrinterData(item, cannon);
    }

    public static void capture(ItemStack stack, CompoundTag root) {
        var scope = ACTIVE.get();
        if (scope == null || scope.item != stack || scope.read) return;
        scope.read = true;
        if (root.contains(CreateJoints.KEY, Tag.TAG_COMPOUND))
            scope.joints = root.getCompound(CreateJoints.KEY);
        if (scope.cannon && root.contains("sub_levels", Tag.TAG_LIST))
            scope.bodyHash = root.getList("sub_levels", Tag.TAG_COMPOUND).hashCode();
    }

    public static CompoundTag joints() {
        var scope = ACTIVE.get();
        return scope == null ? null : scope.joints;
    }

    static int bodyHash() {
        var scope = ACTIVE.get();
        return scope == null ? 0 : scope.bodyHash;
    }

    @Override
    public void close() {
        if (previous == null) ACTIVE.remove();
        else ACTIVE.set(previous);
    }

    static List<SchematicSubLevel> bodies(SchematicPrinter printer) {
        if (printer instanceof SchematicPrinterExtension extension
                && extension.sable$getSchematicLevel() instanceof SchematicLevelExtension level)
            return level.sable$getSubLevels();
        return List.of();
    }
}
