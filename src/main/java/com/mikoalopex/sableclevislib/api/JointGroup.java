package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.ConstraintSet.Phase;
import com.mikoalopex.sableclevislib.core.Diagnostic;
import com.mojang.logging.LogUtils;

import java.util.Collections;
import java.util.Map;

/** Named, initially atomic creation. After activation each component has its own lifecycle. */
public final class JointGroup {
    private final Clevis service;
    private final Map<String, JointRef> members;
    private Diagnostic failure;
    private boolean cancelled;

    JointGroup(Clevis service, Map<String, JointRef> members) {
        this.service = service;
        this.members = Collections.unmodifiableMap(members);
    }

    public Map<String, JointRef> members() {
        return members;
    }

    public Diagnostic failure() {
        return failure;
    }

    public void remove() {
        members.values().forEach(JointRef::remove);
    }

    void cancel() {
        if (cancelled) return;
        cancelled = true;
        // Wake waiting peers so that cancelling one member rolls back the whole pending group.
        for (var ref : members.values()) if (ref.phase() != Phase.REMOVED) service.queue(ref);
    }

    void activate() {
        for (var ref : members.values()) {
            if (ref.phase() == Phase.REMOVED) {
                rollback(Diagnostic.of("group_cancelled", "Group cancelled before activation"));
                return;
            }
        }
        for (var ref : members.values()) {
            if (!service.loaded(ref)) {
                for (var member : members.values()) service.waiting(member);
                return;
            }
        }
        try {
            for (var ref : members.values()) {
                ref.commit();
                if (ref.phase() != Phase.ACTIVE)
                    throw Diagnostic.state("group_endpoint", "Missing group endpoint");
            }
            for (var ref : members.values()) {
                ref.pending = null;
                var archive = service.archives.get(ref.key().owner());
                if (archive != null) archive.put(ref.key().slot(), ref.request());
            }
        } catch (RuntimeException ex) {
            rollback(Diagnostic.from(ex));
            LogUtils.getLogger().warn("Cannot create joint group {}", members.keySet(), ex);
        }
    }

    void rollback(Diagnostic reason) {
        failure = reason;
        for (var ref : members.values()) {
            ref.pending = null;
            service.remove(ref, reason);
            try {
                ref.detach();
            } catch (RuntimeException ex) {
                LogUtils.getLogger().warn("Group cleanup failed {}", ref.key(), ex);
            }
        }
    }
}
