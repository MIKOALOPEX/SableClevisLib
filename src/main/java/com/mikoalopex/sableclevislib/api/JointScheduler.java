package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.api.Clevis.Key;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mikoalopex.sableclevislib.core.ConstraintSet.Subscription;

import net.minecraft.server.level.ServerLevel;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Tracks only temporary pulls and joints with a pending automatic retry. */
final class JointScheduler {
    private final Map<Key, JointRef> watched = new HashMap<>();
    private Subscription listener;
    private final Clevis service;
    private final ServerLevel level;
    private final Set<JointRef> pulls = new LinkedHashSet<>();
    private final Map<JointRef, Long> retries = new LinkedHashMap<>();

    JointScheduler(Clevis service) {
        this.service = service;
        this.level = service.world();
    }

    void trackPull(JointRef ref) {
        pulls.add(ref);
    }

    void retryAfter(JointRef ref, int delay) {
        retries.put(ref, level.getGameTime() + delay);
    }

    void cancelRetry(JointRef ref) {
        retries.remove(ref);
    }

    // Stop generating change events when the last retry policy is removed.
    void watchRetries(JointRef ref, boolean enabled) {
        if (!enabled) {
            if (watched.remove(ref.key(), ref) && watched.isEmpty()) {
                listener.close();
                listener = null;
            }
            return;
        }
        watched.put(ref.key(), ref);
        if (listener != null) return;
        listener =
                service.listen(
                        change -> {
                            if (change.current() != Phase.FAILED
                                    && change.current() != Phase.ACTIVE) return;
                            var current = watched.get(change.key());
                            if (current != null && current.phase() == change.current())
                                current.retryTransition();
                        });
    }

    private void updatePulls() {
        var iterator = pulls.iterator();
        while (iterator.hasNext()) {
            var ref = iterator.next();
            // Solver failures use the owner's normal failure policy. Expiry and range exits are
            // removals.
            if (ref.phase() == Phase.REMOVED || ref.phase() == Phase.FAILED) {
                iterator.remove();
                continue;
            }
            var j = ref.pull.target;
            var a = j.a().world(level);
            var b = j.b().world(level);
            double goal =
                    a.isEmpty() || b.isEmpty()
                            ? -1
                            : ref.pull.update(level.getGameTime(), a.get(), b.get());
            if (goal < 0) {
                iterator.remove();
                ref.remove();
            } else if (j.radial()
                    && ref.pull.arrived >= 0
                    && ref.pull.settings.mode() == Attraction.Mode.EXACT) {
                ref.pull.holdFaces(level);
                service.queue(ref);
            } else if (j.radial()) {
                var drive = j.drives().get(Joint.Axis.TX);
                if (goal < drive.target()) {
                    ref.pull.target =
                            j.drive(
                                    Joint.Axis.TX,
                                    new Joint.Drive(
                                            goal, drive.stiffness(), drive.damping(), drive.cap()));
                    service.queue(ref);
                }
            }
        }
    }

    void flush() {
        if (!retries.isEmpty()) {
            long now = level.getGameTime();
            var it = retries.entrySet().iterator();
            while (it.hasNext()) {
                var entry = it.next();
                var ref = entry.getKey();
                if (ref.phase() != Phase.FAILED) {
                    it.remove();
                    continue;
                }
                if (now < entry.getValue()) continue;
                it.remove();
                ref.retryDue();
            }
        }
        if (!pulls.isEmpty()) updatePulls();
    }

    void clear() {
        watched.clear();
        listener = null;
        pulls.clear();
        retries.clear();
    }
}
