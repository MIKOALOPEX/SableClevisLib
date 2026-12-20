package com.mikoalopex.clevisprobe;

import com.mikoalopex.sableclevislib.api.Clevis;
import com.mikoalopex.sableclevislib.api.Joint;
import com.mikoalopex.sableclevislib.api.JointRef;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mojang.logging.LogUtils;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import org.joml.Vector3d;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Measures tick cost and motion over a bounded player-requested sampling window. */
final class Sampling {
    private static final Map<UUID, Sampling> ACTIVE = new HashMap<>();
    private static long start;
    private final ServerPlayer player;
    private final Clevis service;
    private final JointRef selected;
    private final int slot;
    private int poses, lockedPoses, drivenPoses, txPoses;
    private double maxTxError;
    private double minLength = Double.POSITIVE_INFINITY,
            maxLength,
            peakStretch,
            peakCompression,
            peakExcess,
            paidOut;
    private int springs, ropes, distances;
    private double peakDistanceError;
    private double gainTX = 1, gainRX = 1;
    private double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY, lockedError;
    private final long[] tick = new long[200], flush = new long[200];
    private int index = -21;
    private Clevis.Stats baseline;
    private Clevis.Work work;
    private final long[] controller = new long[200];
    private long lastCost;
    private int travelSamples, speeds, holds;
    private double previous = Double.NaN, distance, maxDeviation, peakSpeed, maxDrift;
    private Joint previousJoint;

    private Sampling(ServerPlayer player) {
        this.player = player;
        service = Clevis.in(player.serverLevel());
        var bench = Bench.get(player.serverLevel());
        selected = bench.selected(player.getUUID());
        slot = bench.player(player.getUUID()).slot;
    }

    static void start(ServerPlayer player) {
        var id = player.getUUID();
        if (ACTIVE.containsKey(id))
            throw Text.state("sableclevistest.sampling.your_sampling_is_still_running_use");
        ACTIVE.put(id, new Sampling(player));
    }

    static boolean cancel(UUID id) {
        return ACTIVE.remove(id) != null;
    }

    static void begin(ServerTickEvent.Pre event) {
        if (!ACTIVE.isEmpty()) start = System.nanoTime();
    }

    static void end(ServerTickEvent.Post event) {
        if (ACTIVE.isEmpty()) return;
        long elapsed = System.nanoTime() - start;
        ACTIVE.values().removeIf(sample -> sample.finished(elapsed));
    }

    static void stop(ServerStoppingEvent event) {
        ACTIVE.clear();
    }

    private boolean finished(long elapsed) {
        if (player.isRemoved()
                || !ProbeMod.allowed(player)
                || Clevis.in(player.serverLevel()) != service) return true;
        if (index < 0) {
            if (++index == 0) {
                baseline = service.stats();
                work = service.work();
                lastCost = work.nanos();
            }
            return false;
        }
        tick[index] = elapsed;
        var now = service.work();
        controller[index] = now.nanos() - lastCost;
        lastCost = now.nanos();
        flush[index++] = service.lastUpdateNanos();
        if (selected != null && selected.phase() == Phase.ACTIVE) measure(selected.request());
        else previousJoint = null;
        if (index < tick.length) return false;
        try (var language = Text.forPlayer(player)) {

            var stats = service.stats();
            String report =
                    Text.get("sableclevistest.sampling.clevis_sample_n_200_level")
                            + player.serverLevel().dimension().location()
                            + Text.get("sableclevistest.sampling.server_tick_ms_p50_p95_max")
                            + quantiles(tick, 1e6)
                            + Text.get("sableclevistest.sampling.clevis_flush_s_p50_p95_max")
                            + quantiles(flush, 1e3)
                            + Text.get("sableclevistest.sampling.guide_s_tick_p50_p95_max")
                            + quantiles(controller, 1e3)
                            + Text.get("sableclevistest.sampling.steps")
                            + (now.steps() - work.steps())
                            + Text.get("sableclevistest.sampling.frames")
                            + (now.frames() - work.frames())
                            + Text.get("sableclevistest.sampling.motors")
                            + (now.motors() - work.motors())
                            + Text.get("sableclevistest.sampling.slew")
                            + (now.transitions() - work.transitions())
                            + Text.get("sableclevistest.sampling.active")
                            + stats.active()
                            + Text.get("sableclevistest.sampling.waiting")
                            + stats.waiting()
                            + Text.get("sableclevistest.sampling.failed")
                            + stats.failed()
                            + Text.get("sableclevistest.sampling.created")
                            + (stats.created() - baseline.created())
                            + Text.get("sableclevistest.sampling.released")
                            + (stats.released() - baseline.released())
                            + Text.get("sableclevistest.sampling.rebuilt")
                            + (stats.rebuilt() - baseline.rebuilt())
                            + Text.get("sableclevistest.sampling.updates")
                            + (stats.updates() - baseline.updates())
                            + (poses == 0
                                    ? ""
                                    : String.format(
                                            Locale.ROOT,
                                            Text.get(
                                                    "sableclevistest.sampling.nslot_d_poses_d_driven_d"),
                                            slot,
                                            poses,
                                            drivenPoses,
                                            minX,
                                            maxX))
                            + (txPoses == 0
                                    ? ""
                                    : String.format(
                                            Locale.ROOT,
                                            Text.get(
                                                    "sableclevistest.sampling.tx_target_samples_d_max_absolute"),
                                            txPoses,
                                            maxTxError))
                            + (lockedPoses == 0
                                    ? ""
                                    : String.format(
                                            Locale.ROOT,
                                            Text.get(
                                                    "sableclevistest.sampling.max_locked_translation_error_6f_blocks"),
                                            lockedError))
                            + (travelSamples == 0
                                    ? ""
                                    : String.format(
                                            Locale.ROOT,
                                            Text.get(
                                                    "sableclevistest.sampling.ntravel_end_4f_distance_4f_max"),
                                            previous,
                                            distance,
                                            maxDeviation,
                                            distance * 20 / Math.max(1, speeds),
                                            peakSpeed))
                            + (springs == 0
                                    ? ""
                                    : String.format(
                                            Locale.ROOT,
                                            Text.get(
                                                    "sableclevistest.sampling.nspring_n_d_peak_extension_compression"),
                                            springs,
                                            peakStretch,
                                            peakCompression))
                            + (ropes == 0
                                    ? ""
                                    : String.format(
                                            Locale.ROOT,
                                            Text.get(
                                                    "sableclevistest.sampling.nrope_n_d_payout_4f_peak"),
                                            ropes,
                                            paidOut,
                                            peakExcess))
                            + (distances == 0
                                    ? ""
                                    : String.format(
                                            Locale.ROOT,
                                            Text.get(
                                                    "sableclevistest.sampling.ndistance_n_d_peak_outside_range"),
                                            distances,
                                            peakDistanceError))
                            + (springs + ropes + distances == 0
                                    ? ""
                                    : String.format(
                                            Locale.ROOT,
                                            Text.get("sableclevistest.sampling.span_4f_4f"),
                                            minLength,
                                            maxLength))
                            + (gainTX == 1 && gainRX == 1
                                    ? ""
                                    : String.format(
                                            Locale.ROOT,
                                            Text.get("sableclevistest.sampling.ngains_tx_5g_rx_5g"),
                                            gainTX,
                                            gainRX))
                            + (holds == 0
                                    ? ""
                                    : String.format(
                                            Locale.ROOT,
                                            Text.get(
                                                    "sableclevistest.sampling.held_d_max_drift_6f"),
                                            holds,
                                            maxDrift));
            LogUtils.getLogger().info("{}", report);
            player.sendSystemMessage(Component.literal(report));
            return true;
        }
    }

    private void measure(Joint joint) {
        var a = joint.a().world(player.serverLevel()).orElse(null);
        var b = joint.b().world(player.serverLevel()).orElse(null);
        if (a == null || b == null) return;
        var displacement = a.frame().transformInverse(new Vector3d(b.point()).sub(a.point()));
        minX = Math.min(minX, displacement.x);
        maxX = Math.max(maxX, displacement.x);
        poses++;
        if (!joint.drives().isEmpty() && (!joint.held() || joint.drives().size() > 1))
            drivenPoses++;
        gainTX = selected.gain(Joint.Axis.TX);
        gainRX = selected.gain(Joint.Axis.RX);
        if (joint.rope() != null || joint.radial()) {
            previousJoint = null;
            double length = displacement.length();
            minLength = Math.min(minLength, length);
            maxLength = Math.max(maxLength, length);
            if (joint.kind() == Joint.Kind.DISTANCE) {
                distances++;
                peakDistanceError =
                        Math.max(peakDistanceError, joint.distanceRange().violation(length));
            } else if (joint.rope() != null) {
                ropes++;
                paidOut = selected.ropeLength();
                peakExcess = Math.max(peakExcess, length - paidOut);
            } else {
                springs++;
                double extension = length - joint.drives().get(Joint.Axis.TX).target();
                peakStretch = Math.max(peakStretch, extension);
                peakCompression = Math.max(peakCompression, -extension);
            }
            return;
        }
        double position = displacement.x;
        var path = joint.path();
        if (joint.guide() != null) {
            var travel = selected.travel();
            position = travel.position();
            travelSamples++;
            maxDeviation = Math.max(maxDeviation, travel.deviation());
            if (previousJoint == joint) {
                double ds =
                        Math.abs(
                                path == null
                                        ? position - previous
                                        : path.delta(position, previous));
                distance += ds;
                peakSpeed = Math.max(peakSpeed, ds * 20);
                speeds++;
            }
            previousJoint = joint;
            previous = position;
            if (joint.held()) {
                holds++;
                double stop = joint.guide().held();
                maxDrift =
                        Math.max(
                                maxDrift,
                                Math.abs(
                                        path == null
                                                ? stop - position
                                                : path.delta(stop, position)));
            }
        } else previousJoint = null;
        var tx = joint.drives().get(Joint.Axis.TX);
        if (joint.kind() == Joint.Kind.GENERIC
                && tx != null
                && tx.stiffness() > 0
                && !joint.held()
                && (joint.guide() == null || joint.guide().rate() == 0)) {
            txPoses++;
            double error =
                    path == null
                            ? tx.target() - position
                            : path.delta(path.normalize(tx.target()), position);
            maxTxError = Math.max(maxTxError, Math.abs(error));
        }
        if (joint.kind() == Joint.Kind.FREE || path != null) return;
        if (joint.kind() == Joint.Kind.GENERIC) {
            if (!joint.locked().contains(Joint.Axis.TX)
                    && !joint.locked().contains(Joint.Axis.TY)
                    && !joint.locked().contains(Joint.Axis.TZ)) return;
            if (!joint.locked().contains(Joint.Axis.TX)) displacement.x = 0;
            if (!joint.locked().contains(Joint.Axis.TY)) displacement.y = 0;
            if (!joint.locked().contains(Joint.Axis.TZ)) displacement.z = 0;
        }
        lockedPoses++;
        lockedError = Math.max(lockedError, displacement.length());
    }

    private static String quantiles(long[] values, double scale) {
        Arrays.sort(values);
        return String.format(
                Locale.ROOT,
                "%.3f / %.3f / %.3f",
                values[99] / scale,
                values[189] / scale,
                values[199] / scale);
    }
}
