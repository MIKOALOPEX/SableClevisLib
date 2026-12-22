package com.mikoalopex.sableclevislib.api;

import com.mikoalopex.sableclevislib.core.Diagnostic;

import net.minecraft.resources.ResourceLocation;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Immutable snapshot of a declaration with its current cable payout and independent collision batch
 * requests. A snapshot may carry batches only for a free declaration with contacts disabled, no
 * drives, no mount and no ground endpoint. Owner metadata belongs to {@link JointRef#customData()}
 * and is carried separately by persistence and blueprint providers. Runtime motors are excluded.
 *
 * @param joint captured declaration, never {@code null}
 * @param batches independent collision batch identifiers, copied to an immutable set
 */
public record JointSnapshot(Joint joint, Set<UUID> batches) {
    /**
     * Creates a snapshot and validates its components. The batch set is copied and must be empty
     * unless the declaration can carry independent exclusions.
     *
     * @param joint captured declaration, never {@code null}
     * @param batches independent collision batch identifiers, copied to an immutable set
     * @throws NullPointerException if joint or batches is {@code null}, or if batches contains a
     *     {@code null} element
     * @throws IllegalArgumentException if batches is non-empty and joint cannot carry independent
     *     exclusions
     */
    public JointSnapshot {
        Objects.requireNonNull(joint);
        batches = Set.copyOf(batches);
        if (!batches.isEmpty() && !CollisionGroups.independentCarrier(joint))
            throw Diagnostic.invalid(
                    "exclusion_required",
                    "Only independent collision exclusion records can register batches");
    }

    /**
     * Captures the current request and independent collision batches of a live reference on demand.
     * The capture uses the current rope payout and does not borrow native handles. Call on the
     * owning server thread outside a physics step.
     *
     * @param ref live reference, never {@code null}
     * @return snapshot of the current declaration
     * @throws IllegalStateException if called off the server thread, after the service closes, or
     *     for a temporary attraction
     * @throws NullPointerException if ref is {@code null}
     */
    public static JointSnapshot capture(JointRef ref) {
        ref.checkAccess();
        if (ref.temporary())
            throw Diagnostic.state(
                    "active_attraction",
                    "Cancel temporary attraction before creating a persistent constraint");
        return new JointSnapshot(ref.snapshot(), ref.exclusions());
    }

    /**
     * Returns whether the supplied owner already has an open persistence store in the service. This
     * method never opens a store. A {@code null} owner is not stored and returns {@code false}.
     *
     * @param service service to query, never {@code null}
     * @param owner owner namespace, or {@code null} to receive {@code false}
     * @return {@code true} when a persistence store is already open for the owner
     * @throws NullPointerException if service is {@code null}
     * @throws IllegalStateException if called off the server thread or after the service closes
     */
    public static boolean hasStore(Clevis service, ResourceLocation owner) {
        service.checkAccess();
        return service.archives.get(owner) != null;
    }

    /**
     * Restores a group of declarations from snapshots using the supplied owner and slot keys, then
     * registers each snapshot's independent collision batches. If group creation or batch
     * registration fails, every created member is removed and the exception is rethrown. Call on
     * the server thread outside a physics step.
     *
     * @param service target service, never {@code null}
     * @param owner owner namespace, never {@code null}
     * @param records non-empty map from owner-local slot names to snapshots, never {@code null}
     * @return the restored group handle
     * @throws IllegalArgumentException if records is empty, a slot is invalid or occupied, a
     *     request belongs to another dimension, or a snapshot batch request is rejected
     * @throws IllegalStateException if called off the server thread, inside a physics step, on an
     *     inactive service, or when a slot is reserved by an unread stored record
     * @throws NullPointerException if service, owner, records or a map value is {@code null}
     */
    public static JointGroup restore(
            Clevis service, ResourceLocation owner, Map<String, JointSnapshot> records) {
        var joints = new LinkedHashMap<String, Joint>();
        records.forEach((key, value) -> joints.put(key, value.joint()));
        var group = service.createGroup(owner, joints);
        try {
            records.forEach(
                    (key, value) -> {
                        if (!value.batches().isEmpty())
                            group.members().get(key).exclusions(value.batches());
                    });
            return group;
        } catch (RuntimeException failure) {
            group.remove();
            throw failure;
        }
    }
}
