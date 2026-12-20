package com.mikoalopex.sableclevislib;

import com.mikoalopex.sableclevislib.core.PhysicsWorld;

import net.neoforged.fml.common.Mod;

/** Registers the per-level physics lifecycle for library consumers. */
@Mod("sableclevislib")
public final class SableClevisLib {
    public SableClevisLib() {
        PhysicsWorld.install();
    }
}
