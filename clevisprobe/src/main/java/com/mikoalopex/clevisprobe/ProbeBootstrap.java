package com.mikoalopex.clevisprobe;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

import org.apache.maven.artifact.versioning.ArtifactVersion;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;

/** Keep the entry point independent of items, client classes and LDLib2. */
@Mod("sableclevistest")
public final class ProbeBootstrap {
    private static final ArtifactVersion MIN_LDLIB = new DefaultArtifactVersion("2.2.23");

    private static Boolean enabled;

    /**
     * Installs the tools when a compatible LDLib2 is present and the startup setting allows it.
     *
     * @param bus mod event bus for tool registration
     * @param container probe mod container that owns the startup configuration
     */
    public ProbeBootstrap(IEventBus bus, ModContainer container) {
        if (enabled(container)) ProbeMod.install(bus);
    }

    // The two entry points share the startup decision regardless of construction order.
    static boolean enabled(ModContainer container) {
        if (enabled == null) enabled = configure(container);
        return enabled;
    }

    private static boolean configure(ModContainer container) {
        var ldlib = ModList.get().getModContainerById("ldlib2");
        if (ldlib.isEmpty() || !supportsTools(ldlib.get().getModInfo().getVersion())) return false;

        var config = new ModConfigSpec.Builder();
        var enabled =
                config.comment(
                                "Clevis tools start automatically with compatible LDLib2.",
                                "Set to false on both client and server to disable them, then"
                                        + " restart.")
                        .gameRestart()
                        .define("enabled", true);
        container.registerConfig(
                ModConfig.Type.STARTUP, config.build(), "sableclevislib-tools.toml");
        return enabled.get();
    }

    static boolean supportsTools(ArtifactVersion version) {
        return version.compareTo(MIN_LDLIB) >= 0;
    }
}
