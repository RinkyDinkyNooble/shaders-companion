package com.rinkynooble.shaderscompanion.neoforge.mixin;

import com.rinkynooble.shaderscompanion.MixinReport;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * The NeoForge-only mixins (TaCZ's guns, a NeoForge mod on 1.21.x; every mixin named Tacz...): applied only when TaCZ
 * is installed, logged as they apply.
 */
public final class NeoForgeMixinPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1).startsWith("Tacz")) {
            return Platform.INSTANCE.isModLoaded("tacz");
        }
        return true;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        MixinReport.log(targetClassName, targetClass, mixinClassName, mixinInfo);
    }
}
