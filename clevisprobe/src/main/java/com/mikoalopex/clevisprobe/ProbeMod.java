package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Anchor;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

import org.joml.Vector3d;

import java.util.List;
import java.util.function.Supplier;

/** Installs the wand item, server handlers and tool sessions when tools are enabled. */
final class ProbeMod {
    private static final DeferredRegister.Items ITEMS =
            DeferredRegister.createItems("sableclevistest");
    static final Supplier<Item> PROBE = ITEMS.register("probe", Probe::new);

    private ProbeMod() {}

    static String version(String id) {
        return ModList.get()
                .getModContainerById(id)
                .map(mod -> mod.getModInfo().getVersion().toString())
                .orElse(Text.get("sableclevistest.probe_mod.not_installed"));
    }

    static boolean allowed(Player player) {
        return player.isCreative() || player.hasPermissions(2);
    }

    static void install(IEventBus bus) {
        if (FMLEnvironment.dist == Dist.DEDICATED_SERVER) {
            bus.addListener(ProbeLink::registerDedicated);
        }
        ITEMS.register(bus);
        bus.addListener(ProbeMod::creative);
        var events = NeoForge.EVENT_BUS;
        events.addListener(ProbeCommands::register);
        events.addListener(ProbeMod::tick);
        events.addListener(ProbeLink::tick);
        events.addListener(ProbeLink::dimensionChanged);
        events.addListener(ProbeLink::logout);
        events.addListener(Bench::unload);
        events.addListener(Bench::stop);
        events.addListener(Sampling::begin);
        events.addListener(Sampling::end);
        events.addListener(Sampling::stop);
    }

    private static void creative(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.TOOLS_AND_UTILITIES) event.accept(PROBE.get());
    }

    private static void tick(LevelTickEvent.Pre event) {
        if (event.getLevel() instanceof ServerLevel level) {
            Bench.get(level).directory.cleanFailures(level.getGameTime());
            if (level == level.getServer().overworld() && level.getGameTime() % 20 == 0)
                Bench.expire(level.getServer().getTickCount());
        }
    }

    static String pick(ServerPlayer player, BlockPos pos, Direction face, Vec3 hit) {
        var level = player.serverLevel();
        var bench = Bench.get(level);
        var picked =
                bench.player(player.getUUID())
                        .effectiveSnap()
                        .resolve(pos, face, new Vector3d(hit.x, hit.y, hit.z));
        var anchor = Anchor.at(level, pos, picked.point(), picked.frame());
        var area = bench.player(player.getUUID()).area;
        if (area.picking()) return area.pick(level, anchor);
        return bench.select(level, player.getUUID(), anchor);
    }

    private static final class Probe extends Item {
        Probe() {
            super(new Properties().stacksTo(1));
        }

        @Override
        public boolean isFoil(ItemStack stack) {
            return true;
        }

        @Override
        public void appendHoverText(
                ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
            lines.add(Component.translatable("sableclevistest.hint"));
        }

        private void cancel(ServerPlayer player) {
            var s = Bench.get(player.serverLevel()).player(player.getUUID());
            if (s.area.picking()) {
                s.area.stopPicking();
                ProbeLink.feedback(
                        player,
                        Text.get(
                                "sableclevistest.probe_mod.selection_finished_press_tab_to_return"));
            } else {
                s.cancel();
                ProbeLink.notice(
                        player,
                        ProbeLink.Notice.CANCEL_PICK,
                        Text.get("sableclevistest.probe_mod.point_selection_canceled"));
            }
        }

        // Handle the wand before interactive blocks (doors, containers, levers) consume the pick.
        @Override
        public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
            return useOn(context);
        }

        @Override
        public InteractionResultHolder<ItemStack> use(
                Level level, Player player, InteractionHand hand) {
            if (player instanceof ServerPlayer server && allowed(player)) {
                try (var language = Text.forPlayer(server)) {

                    var area = Bench.get(server.serverLevel()).player(server.getUUID()).area;
                    if (player.isShiftKeyDown()) cancel(server);
                    else if (area.corner()) {
                        try {
                            ProbeLink.feedback(server, area.air(server));
                        } catch (IllegalArgumentException | IllegalStateException e) {
                            ProbeLink.feedback(server, Text.error(e));
                        }
                    }
                }
            }
            return InteractionResultHolder.sidedSuccess(
                    player.getItemInHand(hand), level.isClientSide);
        }

        @Override
        public InteractionResult useOn(UseOnContext context) {
            if (context.getPlayer() instanceof ServerPlayer player) {
                try (var language = Text.forPlayer(player)) {

                    if (!allowed(player)) return InteractionResult.FAIL;
                    if (player.isShiftKeyDown()) {
                        cancel(player);
                        return InteractionResult.CONSUME;
                    }
                    try {
                        String result =
                                pick(
                                        player,
                                        context.getClickedPos(),
                                        context.getClickedFace(),
                                        context.getClickLocation());
                        ProbeLink.feedback(player, result.lines().findFirst().orElse(""));
                    } catch (IllegalArgumentException | IllegalStateException e) {
                        player.sendSystemMessage(Component.literal(Text.error(e)));
                    }
                }
            }
            return InteractionResult.sidedSuccess(context.getLevel().isClientSide);
        }
    }
}
