package com.mikoalopex.sableclevislib.compat;

import static com.mikoalopex.sableclevislib.compat.Integrations.MIN_CREATE;

import net.neoforged.fml.loading.LoadingModList;

import org.apache.maven.artifact.versioning.DefaultArtifactVersion;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Load only adapters for supported optional hosts. */
public final class AdapterGate implements IMixinConfigPlugin {
    private static final Set<String> TOOLGUN_VERSIONS = Set.of("0.3.9", "0.4.0");
    private boolean active;

    @Override
    public void onLoad(String pkg) {
        var mods = LoadingModList.get().getMods();
        if (pkg.contains(".toolgun.")) {
            active =
                    mods.stream()
                            .filter(mod -> mod.getModId().equals("create_aeronautics_toolgun"))
                            .anyMatch(
                                    mod -> TOOLGUN_VERSIONS.contains(mod.getVersion().toString()));
            return;
        }
        var minimum = new DefaultArtifactVersion(MIN_CREATE);
        active =
                mods.stream()
                        .filter(mod -> mod.getModId().equals("create"))
                        .anyMatch(mod -> mod.getVersion().compareTo(minimum) >= 0);
    }

    @Override
    public boolean shouldApplyMixin(String target, String mixin) {
        return active;
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void acceptTargets(Set<String> mine, Set<String> others) {}

    @Override
    public void preApply(String name, ClassNode node, String mixin, IMixinInfo info) {}

    @Override
    public void postApply(String name, ClassNode node, String mixin, IMixinInfo info) {}
}
