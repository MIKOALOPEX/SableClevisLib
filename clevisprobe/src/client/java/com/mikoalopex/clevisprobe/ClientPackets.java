package com.mikoalopex.clevisprobe;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** Registered by ProbeClient on the physical client only. */
final class ClientPackets {
    private ClientPackets() {}

    static void register(RegisterPayloadHandlersEvent event) {
        ProbeLink.register(event, ClientPackets::receive);
    }

    private static void receive(CustomPacketPayload payload) {
        switch (payload) {
            case ProbeLink.Snapshot view ->
                    ProbeClient.accept(view.decode(), view.page(), view.notice(), view.message());
            case ProbeLink.LoadView load -> ProbeClient.load(load);
            case ProbeLink.RopeView rope -> ProbeClient.rope(rope);
            case RouteMessage.Picked point -> ProbeClient.picked(point);
            default ->
                    throw new IllegalArgumentException(
                            "Unexpected Clevis payload " + payload.type().id());
        }
    }
}
