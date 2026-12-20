package com.mikoalopex.sableclevislib.compat.create.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mikoalopex.sableclevislib.compat.create.CannonJob;
import com.mikoalopex.sableclevislib.compat.create.CannonPlan;
import com.mikoalopex.sableclevislib.compat.create.PrinterData;
import com.mojang.logging.LogUtils;
import com.simibubi.create.content.schematics.SchematicPrinter;
import com.simibubi.create.content.schematics.cannon.SchematicannonBlockEntity;
import com.simibubi.create.content.schematics.requirement.ItemRequirement.StackRequirement;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Extends the final stage of a real cannon without changing the regular block printer. */
@Mixin(value = SchematicannonBlockEntity.class, remap = false)
abstract class CannonMixin {
    @Shadow
    protected abstract boolean grabItemsFromAttachedInventories(
            StackRequirement item, boolean simulate);

    @Shadow
    protected abstract boolean shouldIgnoreBlockState(BlockState state, BlockEntity be);

    @Shadow private boolean blockSkipped;

    @Shadow
    protected abstract void resetPrinter();

    @Unique private ItemStack clevis$rejected;
    @Unique private CannonJob clevis$job;
    @Unique private CompoundTag clevis$resume;

    @Unique
    private SchematicannonBlockEntity clevis$cannon() {
        return (SchematicannonBlockEntity) (Object) this;
    }

    @WrapMethod(method = "initializePrinter")
    private void clevis$initialize(ItemStack stack, Operation<Void> original) {
        clevis$job = null;
        clevis$rejected = null;
        try (var scope = PrinterData.open(stack, true)) {
            original.call(stack);
        } finally {
            clevis$resume = null;
        }
        var cannon = clevis$cannon();
        if (clevis$rejected != null) CannonJob.stop(cannon);
        else if (clevis$job != null && clevis$job.active() && cannon.printer.isLoaded()) {
            cannon.blocksToPlace -= cannon.blocksPlaced;
            cannon.missingItem = null;
            cannon.positionNotLoaded = false;
        }
    }

    @WrapOperation(
            method = "initializePrinter",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lcom/simibubi/create/content/schematics/SchematicPrinter;isWorldEmpty()Z"))
    private boolean clevis$prepare(SchematicPrinter printer, Operation<Boolean> original) {
        var cannon = clevis$cannon();
        var stack = cannon.inventory.getStackInSlot(0);
        try {
            var plan = CannonPlan.build(cannon, stack, this::shouldIgnoreBlockState);
            if (plan != null && !plan.deliveries().isEmpty())
                clevis$job = new CannonJob(plan, stack, clevis$resume);
        } catch (RuntimeException invalid) {
            // Preserve the input. Create consumes a blueprint when it considers the file empty.
            LogUtils.getLogger()
                    .warn(
                            "Cannot prepare moving schematic at {}. {}",
                            cannon.getBlockPos(),
                            invalid.getMessage());
            clevis$rejected = stack.copy();
            return false;
        }
        return clevis$job == null && original.call(printer);
    }

    @Inject(
            method = "updateChecklist",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lcom/simibubi/create/content/schematics/cannon/SchematicannonBlockEntity;findInventories()V"))
    private void clevis$materials(CallbackInfo ci) {
        if (clevis$job != null && clevis$cannon().printer.isLoaded())
            clevis$job.checklist(clevis$cannon());
    }

    @Inject(
            method = "tickPrinter",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lcom/simibubi/create/content/schematics/cannon/SchematicannonBlockEntity;finishedPrinting()V"),
            cancellable = true)
    private void clevis$begin(CallbackInfo ci) {
        if (clevis$job == null) return;
        clevis$job.begin();
        clevis$cannon().setChanged();
        ci.cancel();
    }

    @Inject(method = "tickPrinter", at = @At("HEAD"), cancellable = true)
    private void clevis$deliver(CallbackInfo ci) {
        if (clevis$rejected != null) {
            var machine = clevis$cannon();
            blockSkipped = false;
            if (!ItemStack.isSameItemSameComponents(
                    clevis$rejected, machine.inventory.getStackInSlot(0))) resetPrinter();
            else if (machine.state != SchematicannonBlockEntity.State.STOPPED)
                CannonJob.stop(machine);
            ci.cancel();
            return;
        }
        if (clevis$job == null || !clevis$job.active()) return;
        var cannon = clevis$cannon();
        if (cannon.state == SchematicannonBlockEntity.State.STOPPED || !cannon.printer.isLoaded())
            return;
        blockSkipped = false;
        clevis$job.tick(cannon, this::grabItemsFromAttachedInventories);
        ci.cancel();
    }

    @Inject(method = "resetPrinter", at = @At("HEAD"))
    private void clevis$clear(CallbackInfo ci) {
        clevis$job = null;
        clevis$resume = null;
        clevis$rejected = null;
    }

    @Inject(method = "read", at = @At("TAIL"))
    private void clevis$read(
            CompoundTag tag, HolderLookup.Provider registries, boolean client, CallbackInfo ci) {
        if (!client)
            clevis$resume = tag.contains(CannonJob.KEY) ? tag.getCompound(CannonJob.KEY) : null;
    }

    @Inject(method = "write", at = @At("TAIL"))
    private void clevis$write(
            CompoundTag tag, HolderLookup.Provider registries, boolean client, CallbackInfo ci) {
        if (clevis$job != null) clevis$job.write(tag, registries, client);
        else if (!client && clevis$resume != null) tag.put(CannonJob.KEY, clevis$resume);
    }
}
