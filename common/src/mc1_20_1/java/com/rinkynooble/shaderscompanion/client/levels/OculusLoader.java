package com.rinkynooble.shaderscompanion.client.levels;

import com.rinkynooble.shaderscompanion.client.pack.PackOptions;
import java.io.IOException;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.config.IrisConfig;
import net.irisshaders.iris.shaderpack.ShaderPack;

/**
 * The levels' calls into Oculus (read in 1.8.0). Its own shader screen goes the same way: note the pack and the options,
 * save, reload. Oculus writes {@code shaderpacks/<pack>.txt} itself when it loads a pack.
 */
public final class OculusLoader implements PackLoader {
    /** A method this class calls. */
    record Needed(String owner, String name, String descriptor) {
    }

    private static final String IRIS = "net.irisshaders.iris.Iris";
    private static final String CONFIG = "net.irisshaders.iris.config.IrisConfig";
    private static final String PACK = "net.irisshaders.iris.shaderpack.ShaderPack";
    private static final String OPTIONS = "net.irisshaders.iris.shaderpack.option.ShaderPackOptions";
    private static final String OPTION_SET = "net.irisshaders.iris.shaderpack.option.OptionSet";
    private static final String OPTION_VALUES = "net.irisshaders.iris.shaderpack.option.values.OptionValues";
    private static final String MENU = "net.irisshaders.iris.shaderpack.option.menu.OptionMenuContainer";
    private static final String PROFILES = "net.irisshaders.iris.shaderpack.option.ProfileSet";
    /** Its field optionValues holds what a preset sets. */
    static final String PROFILE = "net.irisshaders.iris.shaderpack.option.Profile";

    static final List<Needed> NEEDED = List.of(
            new Needed(IRIS, "getIrisConfig", "()Lnet/irisshaders/iris/config/IrisConfig;"),
            new Needed(IRIS, "getCurrentPack", "()Ljava/util/Optional;"),
            new Needed(IRIS, "getShaderPackOptionQueue", "()Ljava/util/Map;"),
            new Needed(IRIS, "clearShaderPackOptionQueue", "()V"),
            new Needed(IRIS, "reload", "()V"),
            new Needed(CONFIG, "areShadersEnabled", "()Z"),
            new Needed(CONFIG, "setShadersEnabled", "(Z)V"),
            new Needed(CONFIG, "getShaderPackName", "()Ljava/util/Optional;"),
            new Needed(CONFIG, "setShaderPackName", "(Ljava/lang/String;)V"),
            new Needed(CONFIG, "save", "()V"),
            new Needed(PACK, "getShaderPackOptions", "()Lnet/irisshaders/iris/shaderpack/option/ShaderPackOptions;"),
            new Needed(PACK, "getMenuContainer", "()Lnet/irisshaders/iris/shaderpack/option/menu/OptionMenuContainer;"),
            new Needed(OPTIONS, "getOptionValues", "()Lnet/irisshaders/iris/shaderpack/option/values/OptionValues;"),
            new Needed(OPTION_SET, "getBooleanOptions", "()Lcom/google/common/collect/ImmutableMap;"),
            new Needed(OPTION_SET, "getStringOptions", "()Lcom/google/common/collect/ImmutableMap;"),
            new Needed(OPTION_VALUES, "getOptionSet", "()Lnet/irisshaders/iris/shaderpack/option/OptionSet;"),
            new Needed(OPTION_VALUES, "getBooleanValueOrDefault", "(Ljava/lang/String;)Z"),
            new Needed(OPTION_VALUES, "getStringValueOrDefault", "(Ljava/lang/String;)Ljava/lang/String;"),
            new Needed(MENU, "getProfiles", "()Lnet/irisshaders/iris/shaderpack/option/ProfileSet;"),
            new Needed(PROFILES, "forEach", "(Ljava/util/function/BiConsumer;)V"));

    /** Oculus has just read its settings and the chosen pack, and compiles it only when the main menu opens. */
    public static void started() {
        Levels.start(new OculusLoader(), HardwareReader::card, HardwareReader::pixels);
    }

    @Override
    public String missing() {
        for (Needed needed : NEEDED) {
            try {
                if (!isThere(needed)) {
                    return needed.owner() + "." + needed.name() + needed.descriptor();
                }
            } catch (ReflectiveOperationException | LinkageError e) {
                return needed.owner() + " (" + e + ")";
            }
        }
        try {
            Class.forName(PROFILE, false, OculusLoader.class.getClassLoader()).getField("optionValues");
        } catch (ReflectiveOperationException | LinkageError e) {
            return PROFILE + " (" + e + ")";
        }
        return null;
    }

    private static boolean isThere(Needed needed) throws ReflectiveOperationException {
        for (Method method : Class.forName(needed.owner(), false, OculusLoader.class.getClassLoader()).getMethods()) {
            if (method.getName().equals(needed.name()) && MethodType.methodType(method.getReturnType(), method.getParameterTypes())
                    .toMethodDescriptorString().equals(needed.descriptor())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean shadersOn() {
        return Iris.getIrisConfig().areShadersEnabled();
    }

    @Override
    public String pack() {
        return Iris.getIrisConfig().getShaderPackName().orElse(null);
    }

    @Override
    public Map<String, String> packOptions() {
        return PackOptions.all();
    }

    @Override
    public Map<String, String> profile(String name) {
        ShaderPack pack = Iris.getCurrentPack().orElse(null);
        if (pack == null) {
            return null;
        }
        Map<String, Map<String, String>> found = new HashMap<>();
        pack.getMenuContainer().getProfiles().forEach((profile, content) -> found.put(profile, content.optionValues));
        return found.get(name);
    }

    @Override
    public void select(boolean shaders, String pack) throws IOException {
        IrisConfig config = Iris.getIrisConfig();
        config.setShaderPackName(pack);
        config.setShadersEnabled(shaders);
        config.save();
        // Left there by the shader screen, for another pack perhaps
        Iris.clearShaderPackOptionQueue();
        Iris.reload();
    }

    @Override
    public void setOptions(Map<String, String> options) throws IOException {
        Iris.clearShaderPackOptionQueue();
        Iris.getShaderPackOptionQueue().putAll(options);
        Iris.reload();
    }
}
