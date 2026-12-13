package com.rinkynooble.shaderscompanion.client;

import java.nio.ShortBuffer;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.system.MemoryUtil;

/** Dev checks: whether the fog's ground map on the GPU is the one worked out, of which only changed pieces are uploaded. */
public final class FogMapProbe {
    private FogMapProbe() {
    }

    public static String compare() {
        short[] wanted = FogGround.texelsForChecks();
        if (wanted == null) {
            return "map texture busy";
        }
        ShortBuffer out = MemoryUtil.memAllocShort(wanted.length);
        try (PixelTransfer transfer = PixelTransfer.save3D()) {
            GL11C.glBindTexture(GL12C.GL_TEXTURE_3D, FogGround.texture());
            GL11C.glGetTexImage(GL12C.GL_TEXTURE_3D, 0, GL11C.GL_RGBA, GL30C.GL_HALF_FLOAT, out);
            int other = 0;
            for (int i = 0; i < wanted.length; i++) {
                other += out.get(i) == wanted[i] ? 0 : 1;
            }
            return "map texture: " + other + " of " + wanted.length + " values other than worked out";
        } finally {
            MemoryUtil.memFree(out);
        }
    }
}
