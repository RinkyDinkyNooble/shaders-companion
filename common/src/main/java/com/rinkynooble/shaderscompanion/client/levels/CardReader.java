package com.rinkynooble.shaderscompanion.client.levels;

import java.util.function.Supplier;
import org.lwjgl.opengl.ATIMeminfo;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.opengl.NVShaderThreadGroup;
import org.lwjgl.opengl.NVXGPUMemoryInfo;

/** Asks the graphics driver about the card the game runs on. Needs the game's OpenGL context. */
final class CardReader {
    private CardReader() {
    }

    /** @param processor the processor's name */
    static Hardware read(Supplier<String> processor) {
        String renderer = GL11C.glGetString(GL11C.GL_RENDERER);
        String card = CardName.clean(renderer);
        if (card.equalsIgnoreCase("AMD Radeon Graphics")) {
            // The same name for very different built-in graphics: the processor's tells them apart
            String name = CardName.cleanProcessor(processor.get());
            card = name.isEmpty() ? card : card + ", " + name;
        }
        GLCapabilities caps = GL.getCapabilities();
        int memory = 0;
        if (caps.GL_NVX_gpu_memory_info) {
            memory = GL11C.glGetInteger(NVXGPUMemoryInfo.GL_GPU_MEMORY_INFO_DEDICATED_VIDMEM_NVX) / 1024;
        } else if (caps.GL_ATI_meminfo) {
            int[] free = new int[4];
            GL11C.glGetIntegerv(ATIMeminfo.GL_TEXTURE_FREE_MEMORY_ATI, free);
            memory = free[0] / 1024;
        }
        return new Hardware(renderer == null ? "" : renderer, card, cores(caps), memory, caps.GL_NVX_gpu_memory_info, hasGl43(caps));
    }

    /**
     * NVIDIA's driver tells how many streaming multiprocessors (SM) the card has. One has 128 cores; Turing's, which run 32
     * warps at a time, have 64. AMD's driver tells its SIMD units but not how wide they are, Intel's nothing.
     */
    private static int cores(GLCapabilities caps) {
        if (!caps.GL_NV_shader_thread_group) {
            return 0;
        }
        return GL11C.glGetInteger(NVShaderThreadGroup.GL_SM_COUNT_NV) * (GL11C.glGetInteger(NVShaderThreadGroup.GL_WARPS_PER_SM_NV) == 32 ? 64 : 128);
    }

    /** By the functions, not only the version: NVIDIA's driver tells Minecraft 3.2 and has the later ones all the same. */
    private static boolean hasGl43(GLCapabilities caps) {
        return caps.OpenGL43 || caps.glDispatchCompute != 0 && caps.glBindImageTexture != 0 && caps.GL_ARB_shader_storage_buffer_object;
    }
}
