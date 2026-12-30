package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.BundledPack;
import com.rinkynooble.shaderscompanion.client.levels.LevelsLaunch;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Logs one line per applied mixin ({@link com.rinkynooble.shaderscompanion.MixinReport}), so a missing frame hook shows
 * up in the log, tells it which mixins should apply (the status command lists those that never did), and applies the
 * mixins into other mods' classes only when that mod is there. Its loading is also the mod's earliest moment at launch,
 * before the shader loader (Iris or Oculus) reads its shader pack: the bundled pack is installed then, and before any
 * mod writes its settings: the shader levels look then whether the player has some.
 */
public final class MixinPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
        LevelsLaunch.look();
        BundledPack.installEarly();
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        boolean apply = applies(targetClassName, mixinClassName);
        if (apply) {
            com.rinkynooble.shaderscompanion.MixinReport.expect(targetClassName, mixinClassName);
        }
        return apply;
    }

    private static boolean applies(String targetClassName, String mixinClassName) {
        // Mixins into other mods' classes apply only when that mod is installed (every TaCZ mixin is named Tacz...)
        String mixinName = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        if (mixinName.startsWith("Tacz")) {
            if (!Platform.INSTANCE.isModLoaded("tacz")) {
                return false;
            }
            if (mixinName.equals("TaczGunVboMixin")) {
                // TaCZ 1.2's static gun mesh renderer: only when this TaCZ has the class (1.1.x doesn't, and needs nothing)
                boolean present = Platform.INSTANCE.modHasClass("tacz", targetClassName);
                if (!present) {
                    ShadersCompanion.LOGGER.info("Shaders Companion: skipped {}: TaCZ {} has no {} (added in TaCZ 1.2)", mixinName,
                            Platform.INSTANCE.modVersion("tacz"), targetClassName.substring(targetClassName.lastIndexOf('.') + 1));
                }
                return present;
            }
            // TaCZ 1.2 is told from 1.1 by the class above
            boolean second = Platform.INSTANCE.modHasClass("tacz", "com.tacz.guns.client.renderer.item.ExternalGunItemVboRenderer");
            if (mixinName.equals("TaczLens12Mixin")) {
                return second;
            }
            if (mixinName.equals("TaczMuzzleFlashMixin") || mixinName.equals("TaczGunModelMixin") || mixinName.equals("TaczLensMixin")) {
                // The first two put right how TaCZ 1.1 places the muzzle flash, which 1.2 does anew
                return !second;
            }
        }
        if (mixinName.startsWith("Flerovium")) {
            // Puts right what Flerovium's model drawing takes from Entity Texture Features: only with both installed
            if (!Platform.INSTANCE.isModLoaded("flerovium") || !Platform.INSTANCE.isModLoaded("entity_texture_features")) {
                return false;
            }
            boolean present = Platform.INSTANCE.modHasClass("flerovium", targetClassName);
            if (!present) {
                ShadersCompanion.LOGGER.info("Shaders Companion: skipped {}: Flerovium {} has no {}", mixinName,
                        Platform.INSTANCE.modVersion("flerovium"), targetClassName.substring(targetClassName.lastIndexOf('.') + 1));
            }
            return present;
        }
        return !mixinName.equals("LevelsStartMixin") || LevelsLaunch.on();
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
        com.rinkynooble.shaderscompanion.MixinReport.log(targetClassName, targetClass, mixinClassName, mixinInfo);
    }
}
