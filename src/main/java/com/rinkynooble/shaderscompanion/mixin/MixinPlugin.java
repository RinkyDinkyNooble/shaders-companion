package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.BundledPack;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import net.minecraftforge.fml.loading.LoadingModList;
import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Logs one line per applied mixin, so a missing frame hook shows up in the log. Its loading is also the mod's earliest
 * moment at launch, before Oculus reads its shader pack: the bundled pack is installed then.
 */
public final class MixinPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
        BundledPack.installEarly();
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        // Mixins into other mods' classes apply only when that mod is installed (every TaCZ mixin is named Tacz...)
        String mixinName = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        if (mixinName.startsWith("Tacz")) {
            ModFileInfo tacz = LoadingModList.get().getModFileById("tacz");
            if (tacz == null) {
                return false;
            }
            if (mixinName.equals("TaczGunVboMixin")) {
                // TaCZ 1.2's static gun mesh renderer: only when this TaCZ has the class (1.1.x doesn't, and needs nothing)
                boolean present = Files.exists(tacz.getFile().findResource(targetClassName.replace('.', '/') + ".class"));
                if (!present) {
                    ShadersCompanion.LOGGER.info("Shaders Companion: skipped {}: TaCZ {} has no {} (added in TaCZ 1.2)", mixinName,
                            tacz.getMods().isEmpty() ? "?" : tacz.getMods().get(0).getVersion(), targetClassName.substring(targetClassName.lastIndexOf('.') + 1));
                }
                return present;
            }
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
        ShadersCompanion.LOGGER.info("Shaders Companion: applied {} to {}", mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1), targetClassName);
    }
}
