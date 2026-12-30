package com.rinkynooble.shaderscompanion.client.levels;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

/** Looks into Oculus's classes for what the levels call and hook into, without running any of it. */
class OculusLoaderTest {
    @Test
    void oculusHasEveryMethodTheLevelsCall() throws IOException {
        List<String> missing = new ArrayList<>();
        for (OculusLoader.Needed needed : OculusLoader.NEEDED) {
            boolean there = read(needed.owner()).methods.stream().anyMatch(method -> method.name.equals(needed.name())
                    && method.desc.equals(needed.descriptor()) && (method.access & Opcodes.ACC_PUBLIC) != 0);
            if (!there) {
                missing.add(needed.toString());
            }
        }
        assertTrue(read(OculusLoader.PROFILE).fields.stream().anyMatch(field -> field.name.equals("optionValues")
                && field.desc.equals("Ljava/util/Map;") && (field.access & Opcodes.ACC_PUBLIC) != 0));
        assertEquals(List.of(), missing);
    }

    @Test
    void theHookIsWhereTheMixinLooks() throws IOException {
        assertTrue(read("net.irisshaders.iris.Iris").methods.stream().anyMatch(method -> method.name.equals("onRenderSystemInit")
                && method.desc.equals("()V") && (method.access & Opcodes.ACC_STATIC) != 0));
    }

    private static ClassNode read(String name) throws IOException {
        ClassNode node = new ClassNode();
        try (InputStream in = OculusLoader.class.getClassLoader().getResourceAsStream(name.replace('.', '/') + ".class")) {
            new ClassReader(in).accept(node, ClassReader.SKIP_CODE);
        }
        return node;
    }
}
