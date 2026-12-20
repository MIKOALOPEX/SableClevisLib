package com.mikoalopex.sableclevislib.compat.create;

import com.mojang.logging.LogUtils;
import com.simibubi.create.content.schematics.cannon.LaunchedItem;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity.State;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.StackRequirement;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.function.BiPredicate;

/**
 * Bills a cannon's moving structures after its normal print queue, before returning the schematic.
 */
public final class CannonJob {
    public static final String KEY = "sableclevislib:deliveries";
    private final CannonPlan plan;
    private final ItemStack blueprint;
    private final CompoundTag joints;
    private final BitSet skipped = new BitSet();
    private final ArrayList<LaunchedItem.ForBlockState> flights = new ArrayList<>();
    private int cursor, cooldown, wait;
    private boolean active, failed;

    public CannonJob(CannonPlan plan, ItemStack stack, CompoundTag saved) {
        this.plan = plan;
        this.blueprint = stack.copy();
        this.joints = PrinterData.joints();
        if (saved == null) return;
        if (saved.getInt("plan") != plan.fingerprint()
                || saved.getInt("size") != plan.deliveries().size())
            throw new IllegalArgumentException("Schematic changed while printing");
        int next = saved.getInt("cursor");
        if (next < 0 || next > plan.deliveries().size())
            throw new IllegalArgumentException("Invalid delivery progress");
        cursor = next;
        skipped.or(BitSet.valueOf(saved.getLongArray("skipped")));
        skipped.clear(cursor, Math.max(cursor, skipped.length()));
        wait = Math.clamp(saved.getInt("flight"), 0, 100);
        cooldown = Math.clamp(saved.getInt("delay"), 0, 1200);
        active = true;
    }

    public boolean active() {
        return active;
    }

    public void begin() {
        active = true;
    }

    public void checklist(SchematicannonBlockEntity cannon) {
        cannon.blocksToPlace += plan.deliveries().size() - cursor;
        for (int i = cursor; i < plan.deliveries().size(); i++) {
            var step = plan.deliveries().get(i);
            if (!step.cost().isEmpty()) cannon.checklist.require(step.cost());
        }
    }

    public void write(CompoundTag tag, HolderLookup.Provider registries, boolean client) {
        if (!active) return;
        if (client) {
            // Only the client receives the visual flights. Server landings belong to the new plots.
            var visible = tag.getList("FlyingBlocks", Tag.TAG_COMPOUND);
            for (var shot : flights) visible.add(shot.serializeNBT(registries));
            tag.put("FlyingBlocks", visible);
            if (!flights.isEmpty())
                tag.getCompound("Printer")
                        .put(
                                "CurrentPos",
                                NbtUtils.writeBlockPos(
                                        flights.getLast().target.subtract(plan.anchor())));
            return;
        }
        var save = new CompoundTag();
        save.putInt("plan", plan.fingerprint());
        save.putInt("size", plan.deliveries().size());
        save.putInt("cursor", cursor);
        save.putLongArray("skipped", skipped.toLongArray());
        save.putInt("flight", wait);
        save.putInt("delay", cooldown);
        tag.put(KEY, save);
    }

    public void tick(
            SchematicannonBlockEntity cannon, BiPredicate<StackRequirement, Boolean> take) {
        var level = (ServerLevel) cannon.getLevel();
        if (wait > 0) wait--;
        if (flights.removeIf(shot -> --shot.ticksRemaining <= 0)) cannon.sendUpdate = true;
        if (failed
                || !ItemStack.isSameItemSameComponents(
                        blueprint, cannon.inventory.getStackInSlot(0))) {
            stop(cannon);
            return;
        }
        if (cannon.state == State.PAUSED
                && (cannon.statusMsg.equals("paused") || cannon.statusMsg.equals("ready"))) return;
        if (cursor == plan.deliveries().size()) {
            if (cannon.positionNotLoaded && (level.getGameTime() % 10) != 0) return;
            if (wait != 0 || !cannon.flyingBlocks.isEmpty()) return;
            try {
                for (var chunk : plan.chunks()) {
                    if (!level.hasChunk(chunk.x, chunk.z)) {
                        pause(cannon, "targetNotLoaded");
                        return;
                    }
                }
                CannonAssembly.place(level, blueprint, plan, skipped, joints);
            } catch (RuntimeException ex) {
                failed = true;
                LogUtils.getLogger()
                        .warn("Cannot assemble schematic bodies at {}", cannon.getBlockPos(), ex);
                stop(cannon);
                return;
            }
            active = false;
            cannon.finishedPrinting();
            cannon.setChanged();
            return;
        }
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        var step = plan.deliveries().get(cursor);
        if (!level.isLoaded(step.target())) {
            pause(cannon, "targetNotLoaded");
            return;
        }
        if (!cannon.hasCreativeCrate && cannon.remainingFuel <= 0) {
            pause(cannon, "noGunpowder");
            return;
        }
        var costs = step.cost().getRequiredItems();
        for (var item : costs) {
            if (take.test(item, true)) continue;
            if (!cannon.skipMissing) {
                cannon.missingItem = item.stack;
                pause(cannon, "missingBlock");
                return;
            }
            skipped.set(cursor++);
            cannon.blocksToPlace--;
            running(cannon, "skipping");
            return;
        }
        for (var item : costs) {
            if (!take.test(item, false)) {
                failed = true;
                stop(cannon);
                return;
            }
        }
        var shot =
                new LaunchedItem.ForBlockState(
                        cannon.getBlockPos(), step.target(), step.icon(), step.state(), null);
        flights.add(shot);
        wait = Math.max(wait, shot.totalTicks);
        cannon.playFiringSound();
        cursor++;
        cannon.blocksPlaced++;
        if (!cannon.hasCreativeCrate) cannon.remainingFuel--;
        cooldown = cannon.config().schematicannonDelay.get();
        running(cannon, "placing");
    }

    private static void running(SchematicannonBlockEntity cannon, String status) {
        cannon.missingItem = null;
        cannon.positionNotLoaded = false;
        cannon.state = State.RUNNING;
        cannon.statusMsg = status;
        cannon.sendUpdate = true;
        cannon.setChanged();
    }

    private static void pause(SchematicannonBlockEntity cannon, String status) {
        if (cannon.state == State.PAUSED && cannon.statusMsg.equals(status)) return;
        cannon.positionNotLoaded = status.equals("targetNotLoaded");
        cannon.state = State.PAUSED;
        cannon.statusMsg = status;
        cannon.sendUpdate = true;
        cannon.setChanged();
    }

    public static void stop(SchematicannonBlockEntity cannon) {
        cannon.state = State.STOPPED;
        cannon.statusMsg = "schematicErrored";
        cannon.sendUpdate = true;
        cannon.setChanged();
    }
}
