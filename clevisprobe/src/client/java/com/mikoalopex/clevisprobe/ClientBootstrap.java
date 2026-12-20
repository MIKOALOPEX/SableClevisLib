package com.mikoalopex.clevisprobe;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;

/** Installs the wand interface only on a compatible physical client. */
@Mod(value = "sableclevistest", dist = Dist.CLIENT)
public final class ClientBootstrap {
    public ClientBootstrap(IEventBus bus, ModContainer container) {
        if (ProbeBootstrap.enabled(container)) ProbeClient.install(bus, container);
    }
}
