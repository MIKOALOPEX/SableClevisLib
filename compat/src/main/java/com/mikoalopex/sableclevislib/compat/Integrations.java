package com.mikoalopex.sableclevislib.compat;

import com.mikoalopex.sableclevislib.compat.create.QuillNetwork;
import com.mikoalopex.sableclevislib.compat.photomancy.PhotomancyJoints;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import org.apache.maven.artifact.versioning.DefaultArtifactVersion;

/** Loads each optional integration only when its host provides the required API. */
@EventBusSubscriber(modid = "sableclevislib")
public final class Integrations {
    /** Shared by the early Mixin gate and the later packet registration. */
    public static final String MIN_CREATE = "6.0.10";

    private Integrations() {}

    private static boolean installed(String id, String minimum) {
        var host = ModList.get().getModContainerById(id);
        if (host.isEmpty()) return false;
        var version = host.get().getModInfo().getVersion();
        return version.compareTo(new DefaultArtifactVersion(minimum)) >= 0;
    }

    @SubscribeEvent
    public static void registerPackets(RegisterPayloadHandlersEvent event) {
        if (installed("create", MIN_CREATE)) QuillNetwork.register(event);
    }

    @SubscribeEvent
    public static void setup(FMLCommonSetupEvent event) {
        if (installed("sable_schematic_api", "1.0.1")) {
            event.enqueueWork(() -> PhotomancyJoints.register());
        }
    }
}
