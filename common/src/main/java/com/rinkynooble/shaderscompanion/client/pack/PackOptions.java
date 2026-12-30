package com.rinkynooble.shaderscompanion.client.pack;

import java.util.HashMap;
import java.util.Map;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.option.values.OptionValues;

/**
 * Options of the shader pack in use that the mod itself acts on (the pack declares them, the mod reads them).
 * The shader loader (Iris, or Oculus on 1.20.1) loads the pack again when its options change, so the values read here are
 * the applied ones.
 */
public final class PackOptions {
    private PackOptions() {
    }

    /** The option's value in the pack in use; false without a pack, or when the pack has no such option. */
    public static boolean on(String name) {
        ShaderPack pack = Iris.getCurrentPack().orElse(null);
        if (pack == null) {
            return false;
        }
        OptionValues values = pack.getShaderPackOptions().getOptionValues();
        return values.getOptionSet().getBooleanOptions().containsKey(name) && values.getBooleanValueOrDefault(name);
    }

    /** A numeric option's value in the pack in use; the fallback without a pack, such an option, or a number in it. */
    public static float number(String name, float fallback) {
        ShaderPack pack = Iris.getCurrentPack().orElse(null);
        if (pack == null) {
            return fallback;
        }
        OptionValues values = pack.getShaderPackOptions().getOptionValues();
        if (!values.getOptionSet().getStringOptions().containsKey(name)) {
            return fallback;
        }
        try {
            return Float.parseFloat(values.getStringValueOrDefault(name));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Every option of the pack in use with its value, or null without a pack. */
    public static Map<String, String> all() {
        ShaderPack pack = Iris.getCurrentPack().orElse(null);
        if (pack == null) {
            return null;
        }
        OptionValues values = pack.getShaderPackOptions().getOptionValues();
        Map<String, String> all = new HashMap<>();
        values.getOptionSet().getBooleanOptions().keySet().forEach(name -> all.put(name, Boolean.toString(values.getBooleanValueOrDefault(name))));
        values.getOptionSet().getStringOptions().keySet().forEach(name -> all.put(name, values.getStringValueOrDefault(name)));
        return all;
    }
}
