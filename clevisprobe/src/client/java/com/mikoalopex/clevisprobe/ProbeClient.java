package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Anchor;
import com.mikoalopex.sableclevislib.api.FacePick;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;

import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.Commands;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Routes client input, updates the active selection and draws the wand overlay. */
public final class ProbeClient {
    static void install(IEventBus bus, ModContainer container) {
        container.registerConfig(
                ModConfig.Type.CLIENT, DisplayOptions.SPEC, "sableclevistest-client.toml");
        bus.addListener(ClientPackets::register);
        NeoForge.EVENT_BUS.register(ProbeClient.class);
    }

    record Pose(Vector3d point, Quaterniond frame, Vector3d center) {
        Vector3d offset(double x, double y, double z) {
            return frame.transform(new Vector3d(x, y, z)).add(point);
        }
    }

    private static ProbePanel picking, remembered;

    static void remember(ProbePanel panel) {
        remembered = panel;
    }

    static ProbePanel editing() {
        if (Minecraft.getInstance().screen instanceof ProbePanel panel) return panel;
        return picking;
    }

    static boolean selecting() {
        return picking != null;
    }

    private static boolean tabClosing;

    static void returnToGame() {
        tabClosing = true;
    }

    private static long startingBoxUntil;

    static void startingBox() {
        startingBoxUntil = Util.getMillis() + 1500;
    }

    static boolean depthModifier() {
        var player = Minecraft.getInstance().player;
        if (player == null || !player.getMainHandItem().is(ProbeMod.PROBE.get())) return false;
        long window = Minecraft.getInstance().getWindow().getWindow();
        return InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_CONTROL)
                || InputConstants.isKeyDown(window, GLFW.GLFW_KEY_RIGHT_CONTROL);
    }

    private static boolean boxActive(Minecraft mc) {
        if (mc.screen != null
                || !holding(mc)
                || !mc.player.getMainHandItem().is(ProbeMod.PROBE.get())
                || mc.getConnection() == null) return false;
        if (Util.getMillis() < startingBoxUntil) return true;
        if (view == null) return false;
        var mode = view.area().mode();
        return mode == AreaSession.Mode.CORNER || mode == AreaSession.Mode.END;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void adjustDepth(InputEvent.MouseScrollingEvent event) {
        var mc = Minecraft.getInstance();
        if (!boxActive(mc) || !depthModifier()) return;
        // MouseHandler already waited for a whole notch, but passes only the final fractional
        // delta.
        double delta =
                event.getScrollDeltaY() != 0 ? event.getScrollDeltaY() : -event.getScrollDeltaX();
        if (delta == 0) return;
        event.setCanceled(true);
        int step = (int) Math.copySign(Math.clamp(Math.round(Math.abs(delta)), 1, 64), delta);
        mc.player.connection.sendCommand("clevis quick area shift " + step);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void airPick(InputEvent.InteractionKeyMappingTriggered event) {
        var mc = Minecraft.getInstance();
        if (!event.isUseItem()
                || !boxActive(mc)
                || !depthModifier()
                || mc.player.isShiftKeyDown()
                || event.getHand() != InteractionHand.MAIN_HAND) return;
        event.setCanceled(true);
        event.setSwingHand(false);
        mc.player.connection.sendCommand("clevis quick area air");
    }

    @SubscribeEvent
    public static void key(InputEvent.Key event) {
        if (event.getKey() != GLFW.GLFW_KEY_TAB) return;
        if (event.getAction() == GLFW.GLFW_RELEASE) {
            tabClosing = false;
            return;
        }
        if (tabClosing || event.getAction() != GLFW.GLFW_PRESS) return;
        var mc = Minecraft.getInstance();
        if (mc.screen != null
                || !holding(mc)
                || !ProbeMod.allowed(mc.player)
                || mc.getConnection() == null) return;
        mc.options.keyPlayerList.setDown(false);
        mc.player.connection.sendCommand("clevis panel");
    }

    static void pick(ProbePanel panel, long revision) {
        picking = panel;
        PacketDistributor.sendToServer(new RouteMessage(revision, new byte[0]));
        panel.onClose();
    }

    static void picked(RouteMessage.Picked hit) {
        var panel = picking;
        picking = null;
        if (panel == null || panel.route() == null || world != Minecraft.getInstance().level)
            return;
        panel.route().picked(hit);
        // The editor was remembered on close. Only an explicit Tab should take focus back.
    }

    private static ClientLevel world;
    private static ProbeLink.View view;
    // Rebuild the two HUD lines only when a relevant input changes.
    private static HudText hudText;

    private record HudText(
            Language language,
            int width,
            boolean picking,
            boolean mainHand,
            String line,
            String hint,
            int pixels) {}

    static ProbeLink.LoadView measured;

    static void load(ProbeLink.LoadView packet) {
        if (view == null || view.revision() != packet.revision()) return;
        measured = packet;
        if (Minecraft.getInstance().screen instanceof ProbePanel panel) panel.measured(packet);
    }

    static final class Cable {
        private ProbeLink.RopeView previous, current;
        private long tick;
        private int duration;

        void receive(ProbeLink.RopeView packet, int interval) {
            long now = world.getGameTime();
            previous =
                    current != null
                                    && current.revision() == packet.revision()
                                    && now - tick <= interval + 1
                                    && current.points().size() == packet.points().size()
                            ? current
                            : null;
            current = packet;
            tick = now;
            duration = interval;
        }

        ProbeLink.RopeView frame() {
            return current;
        }

        Vector3d node(int index, float partial) {
            var point = current.points().get(index);
            if (previous == null) return point;
            double fraction =
                    Math.clamp((world.getGameTime() - tick + (double) partial) / duration, 0, 1);
            return fraction >= 1
                    ? point
                    : new Vector3d(previous.points().get(index)).lerp(point, fraction);
        }
    }

    static final Map<Integer, Cable> pageCables = new HashMap<>();
    static Cable cable;

    static void rope(ProbeLink.RopeView packet) {
        if (view == null || world == null) return;
        if (packet.revision() < 0) {
            int n = (int) -packet.revision();
            if (view.entries().stream().anyMatch(e -> e.slot() == n && e.joint().rope() != null))
                pageCables
                        .computeIfAbsent(n, k -> new Cable())
                        .receive(packet, ProbeLink.PAGE_INTERVAL);
            return;
        }
        if (view.revision() != packet.revision()) return;
        if (cable == null) cable = new Cable();
        cable.receive(packet, 1);
    }

    private static int watch = -1;
    private static final ArrayDeque<Vector3d> trail = new ArrayDeque<>();
    private static int idle;

    static Pose pose(Anchor anchor, float partial) {
        if (anchor.isGround()) return new Pose(anchor.point(), anchor.frame(), null);
        if (world == null) return null;
        var container = SubLevelContainer.getContainer(world);
        if (container == null
                || !(container.getSubLevel(anchor.body()) instanceof ClientSubLevel body)
                || body.isRemoved()) return null;
        var transform = partial == 1 ? body.logicalPose() : body.renderPose(partial);
        var projected = anchor.project(transform);
        var point = projected.point();
        var frame = projected.frame();
        var center = new Vector3d(transform.position());
        return point.isFinite() && frame.isFinite() && center.isFinite()
                ? new Pose(point, frame, center)
                : null;
    }

    private static boolean activeRope(ProbeLink.View view, int slot) {
        for (var entry : view.entries()) {
            if (entry.slot() == slot
                    && entry.state() == Phase.ACTIVE
                    && entry.joint().rope() != null) return true;
        }
        return false;
    }

    static void accept(ProbeLink.View next, int page, ProbeLink.Notice notice, String message) {
        var mc = Minecraft.getInstance();
        if (mc.level == null
                || !next.dimension().equals(mc.level.dimension().location().toString())) return;
        if (world != mc.level) reset(mc.level);
        if (view == null
                || view.slot() != next.slot()
                || !Objects.equals(view.current(), next.current())) trail.clear();
        if (cable != null
                && (cable.frame().revision() != next.revision()
                        || next.current() == null
                        || next.current().state() != Phase.ACTIVE)) cable = null;
        if (notice == ProbeLink.Notice.CANCEL_PICK && picking != null) {
            if (picking.route() != null) picking.route().cancelPick();
            picking = null;
        }
        if (!pageCables.isEmpty()) pageCables.keySet().removeIf(slot -> !activeRope(next, slot));
        if (next.area().mode() == AreaSession.Mode.CORNER
                || next.area().mode() == AreaSession.Mode.END
                || notice == ProbeLink.Notice.ERROR) startingBoxUntil = 0;
        view = next;
        hudText = null;
        if (page != 0) {
            if (picking != null && picking.route() != null) picking.route().cancelPick();
            picking = null;
            if (remembered != null && remembered.sameSlot(next)) {
                var panel = remembered;
                panel.resume(next, page);
                mc.setScreen(panel);
            } else mc.setScreen(new ProbePanel(next, page));
        } else if (mc.screen instanceof ProbePanel panel) panel.update(next, message);
        else if (!message.isBlank() && mc.player != null)
            mc.player.displayClientMessage(Component.literal(message), true);
    }

    private static void reset(ClientLevel level) {
        picking = remembered = null;
        pageCables.clear();
        tabClosing = false;
        startingBoxUntil = 0;
        cable = null;
        sampling = null;
        measured = null;
        world = level;
        ProbeLines.reset();
        watch = -1;
        view = null;
        hudText = null;
        trail.clear();
    }

    static boolean holding(Minecraft mc) {
        return mc.player != null && mc.player.isHolding(ProbeMod.PROBE.get());
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (world != mc.level) reset(mc.level);
        if (mc.player == null
                || world == null
                || mc.getConnection() == null
                || !DisplayOptions.SPEC.isLoaded()) return;
        if (!ProbeMod.allowed(mc.player)) {
            if (watch > 0) PacketDistributor.sendToServer(new ProbeLink.Watch(0));
            if (mc.screen instanceof ProbePanel) mc.setScreen(null);
            if (watch != 0 || view != null || picking != null || remembered != null)
                reset(mc.level);
            watch = 0;
            return;
        }
        boolean enabled = DisplayOptions.ENABLED.get();
        int wanted =
                enabled
                        ? (DisplayOptions.OTHERS.get() ? 2 : 1)
                        : mc.screen instanceof ProbePanel || holding(mc) ? 1 : 0;
        if (wanted > 0 && enabled && (DisplayOptions.LINKS.get() || DisplayOptions.POINTS.get()))
            wanted |= 4;
        if (wanted > 0 && mc.screen instanceof ProbePanel panel && panel.flexible()) wanted |= 8;
        if (wanted > 0 && mc.screen instanceof ProbePanel panel && panel.loading()) wanted |= 16;
        if (wanted > 0 && mc.screen instanceof ProbePanel panel && panel.collisionInfo())
            wanted |= 32;
        if (watch != wanted) {
            if (watch > 0 || wanted > 0)
                PacketDistributor.sendToServer(new ProbeLink.Watch(wanted));
            watch = wanted;
            if (watch == 0) {
                view = null;
                hudText = null;
                pageCables.clear();
            }
            if ((wanted & 12) == 0) cable = null;
        }
        if (!enabled
                || !DisplayOptions.TRAIL.get()
                || view == null
                || view.current() == null
                || view.current().state() != Phase.ACTIVE) {
            trail.clear();
            return;
        }
        var joint = view.current().joint();
        var moving = pose(joint.b().isGround() ? joint.a() : joint.b(), 1);
        if (moving == null) {
            trail.clear();
            return;
        }
        Vector3d p = moving.point();
        if (!joint.canDrive(Joint.Axis.TX)
                && !joint.canDrive(Joint.Axis.TY)
                && !joint.canDrive(Joint.Axis.TZ)) {
            if (joint.canDrive(Joint.Axis.RX)) p = moving.offset(0, .75, 0);
            else if (joint.canDrive(Joint.Axis.RY) || joint.canDrive(Joint.Axis.RZ))
                p = moving.offset(.75, 0, 0);
        }
        if (!trail.isEmpty() && trail.getLast().distanceSquared(p) > 64) trail.clear();
        if (trail.isEmpty() || trail.getLast().distanceSquared(p) > .0009) {
            trail.addLast(p);
            if (trail.size() > 64) trail.removeFirst();
            idle = 0;
        } else if (++idle > 30 && !trail.isEmpty()) trail.removeFirst();
    }

    record Hover(Pose cursor, FacePick.Hit hit, Vector3d du, Vector3d dv, Quaterniondc bodyAxes) {}

    static Hover hover(float partial) {
        var mc = Minecraft.getInstance();
        if (!holding(mc)
                || mc.screen != null
                || !DisplayOptions.PICK.get()
                || !(mc.hitResult instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK) return null;
        var pos = hit.getBlockPos();
        var loc = hit.getLocation();
        FacePick.Hit picked;
        try {
            picked =
                    view.snap().resolve(pos, hit.getDirection(), new Vector3d(loc.x, loc.y, loc.z));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
        var point = picked.point();
        var frame = picked.frame();
        int u = FacePick.uAxis(picked.face()), v = FacePick.vAxis(picked.face());
        var du = new Vector3d().setComponent(u, 1);
        var dv = new Vector3d().setComponent(v, 1);
        Quaterniondc bodyAxes = null;
        if (Sable.HELPER.getContaining(world, pos) instanceof ClientSubLevel body) {
            var pose = body.renderPose(partial);
            bodyAxes = pose.orientation();
            var projected = pose.transformPosition(new Vector3d(point));
            du = pose.transformPosition(du.add(point)).sub(projected);
            dv = pose.transformPosition(dv.add(point)).sub(projected);
            frame.premul(pose.orientation());
            point = projected;
        }
        return point.isFinite()
                ? new Hover(new Pose(point, frame, null), picked, du, dv, bodyAxes)
                : null;
    }

    private static OverlaySample sampling;

    @SubscribeEvent
    public static void commands(RegisterClientCommandsEvent event) {
        event.getDispatcher()
                .register(Commands.literal("clevisperf").executes(ctx -> toggleSampling()));
    }

    private static int toggleSampling() {
        var player = Minecraft.getInstance().player;
        if (player == null) return 0;
        String message;
        if (sampling != null) {
            sampling = null;
            message =
                    Text.get(
                            "sableclevistest.probe_client.auxiliary_line_comparison_sampling_canceled");
        } else if (view == null || !DisplayOptions.ENABLED.get()) {
            message =
                    Text.get(
                            "sableclevistest.probe_client.enable_constraint_display_first_then_select");
        } else {
            sampling = new OverlaySample(System.nanoTime());
            message =
                    Text.get(
                            "sableclevistest.probe_client.keep_view_and_controls_unchanged_auxiliary");
        }
        player.displayClientMessage(Component.literal(message), false);
        return 1;
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES
                || world == null
                || world != Minecraft.getInstance().level) return;
        long start = 0;
        if (sampling != null) {
            var mc = Minecraft.getInstance();
            start = System.nanoTime();
            if (view == null
                    || !DisplayOptions.ENABLED.get()
                    || mc.screen != null
                    || sampling.finished(start)) {
                String message =
                        view == null || !DisplayOptions.ENABLED.get() || mc.screen != null
                                ? Text.get(
                                        "sableclevistest.probe_client.auxiliary_line_comparison_sampling_interrupted_keep")
                                : sampling.report();
                sampling = null;
                LogUtils.getLogger().info("{}", message);
                if (mc.player != null)
                    mc.player.displayClientMessage(Component.literal(message), false);
            } else if (!sampling.begin(start)) return;
        }
        if (view == null
                || !DisplayOptions.ENABLED.get()
                        && (!holding(Minecraft.getInstance()) || !DisplayOptions.PICK.get()))
            return;
        ProbeLines.draw(event, view, trail);
        if (sampling != null) sampling.submitted(System.nanoTime() - start);
    }

    static String label(Bench.Mode mode) {
        return mode.label();
    }

    static String summary(ProbeLink.View state) {
        switch (state.area().mode()) {
            case CORNER -> {
                return Text.get("sableclevistest.probe_client.box_select_right_click_the_first");
            }
            case END -> {
                return Text.get(
                        "sableclevistest.probe_client.box_select_click_the_opposite_corner");
            }
            case MULTI -> {
                return Text.get("sableclevistest.probe_client.multi_select")
                        + state.area().bodies()
                        + Text.get("sableclevistest.probe_client.bodies_click_again_to_deselect");
            }
            default -> {}
        }
        String prefix =
                state.slot() == 0
                        ? Text.get("sableclevistest.probe_client.new")
                        : "#" + state.slot() + "  ·  ";
        if (state.sharing())
            return prefix
                    + Text.get("sableclevistest.probe_client.shared_track_select_a_new_slider");
        if (state.middle() != null)
            return prefix
                    + Text.get("sableclevistest.probe_client.two_points_selected_select_a_slider");
        if (state.current() == null) {
            String mode = label(state.mode());
            return prefix + mode + " · " + state.mode().prompt(state.first() == null);
        }
        var j = state.current().joint();
        String kind =
                state.current().temporary()
                        ? Text.get("sableclevistest.probe_client.temporary_attract")
                        : state.current().managed()
                                ? Text.get("sableclevistest.probe_client.pair_exclusion")
                                : BenchReport.kind(j);
        String motion = translationLabel(j);
        var spin = j.drives().get(Joint.Axis.RX);
        if (spin != null && spin.angularRate() != 0)
            motion +=
                    " "
                            + decimal(Math.toDegrees(spin.angularRate()))
                            + Text.get("sableclevistest.probe_client.s");
        String status = BenchReport.recordState(state.current().state());
        return prefix + kind + "  " + status + "   " + motion;
    }

    private static String translationLabel(Joint joint) {
        var guide = joint.guide();
        if (joint.entering())
            return Text.get("sableclevistest.probe_client.attach")
                    + decimal(guide.entry())
                    + Text.get("sableclevistest.general.blocks");
        if (joint.held())
            return Text.get("sableclevistest.probe_client.lock") + decimal(guide.held());
        if (guide != null && guide.rate() != 0)
            return decimal(guide.rate()) + Text.get("sableclevistest.probe_client.blocks_s");
        var drive = joint.drives().get(Joint.Axis.TX);
        return drive == null
                ? ""
                : Text.get("sableclevistest.freedom_editor.target") + decimal(drive.target());
    }

    private static String hint(boolean mainHand) {
        var area = view.area();
        return switch (area.mode()) {
            case CORNER, END -> {
                if (!mainHand)
                    yield Text.get("sableclevistest.probe_client.put_the_wand_in_your_main");
                yield Text.get("sableclevistest.probe_client.ahead")
                        + area.depth()
                        + Text.get(
                                "sableclevistest.probe_client.blocks_ctrl_scroll_to_adjust_distance");
            }
            case MULTI -> Text.get("sableclevistest.probe_client.right_click_to_add_remove_bodies");
            case IDLE -> idleHint();
        };
    }

    private static String idleHint() {
        if (picking != null)
            return Text.get("sableclevistest.probe_client.right_click_to_pick_coordinates_tab");
        if (view.first() != null || view.sharing())
            return Text.get("sableclevistest.probe_client.right_click_to_continue_picking_sneak");
        if (view.current() != null)
            return Text.get("sableclevistest.probe_client.tab_to_manage_constraints");
        return Text.get("sableclevistest.probe_client.tab_tools_right_click_a_block");
    }

    private static String decimal(double value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }

    @SubscribeEvent
    public static void hud(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (view == null
                || world != mc.level
                || mc.screen != null
                || mc.options.hideGui
                || !holding(mc)
                || !DisplayOptions.HUD.get()) return;
        var g = event.getGuiGraphics();
        int limit = mc.getWindow().getGuiScaledWidth() - 24;
        var language = Language.getInstance();
        boolean mainHand = mc.player.getMainHandItem().is(ProbeMod.PROBE.get());
        if (hudText == null
                || hudText.width() != limit
                || hudText.language() != language
                || hudText.picking() != (picking != null)
                || hudText.mainHand() != mainHand) {
            String line = summary(view);
            String hint = hint(mainHand);
            line = mc.font.plainSubstrByWidth(line, limit);
            hint = mc.font.plainSubstrByWidth(hint, limit);
            int w = Math.max(mc.font.width(line), mc.font.width(hint));
            hudText = new HudText(language, limit, picking != null, mainHand, line, hint, w);
        }
        g.fill(5, 5, 15 + hudText.pixels(), 33, 0x88000000);
        g.drawString(mc.font, hudText.line(), 10, 9, 0xFFFFFFFF, true);
        g.drawString(mc.font, hudText.hint(), 10, 21, 0xFFDDDDDD, true);
    }
}
