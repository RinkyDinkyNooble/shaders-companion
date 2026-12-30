package com.rinkynooble.shaderscompanion.client.levels;

import com.mojang.blaze3d.platform.GlUtil;
import com.mojang.blaze3d.platform.Monitor;
import com.mojang.blaze3d.platform.VideoMode;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.ATIMeminfo;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.opengl.NVXGPUMemoryInfo;

/** Reads the graphics card the game runs on and the screen. Needs the game's window. */
final class HardwareReader {
    private HardwareReader() {
    }

    static Hardware read() {
        String renderer = GlUtil.getRenderer();
        String card = CardName.clean(renderer);
        if (card.equalsIgnoreCase("AMD Radeon Graphics")) {
            // The same name for very different built-in graphics: the processor's tells them apart
            String processor = CardName.cleanProcessor(GlUtil.getCpuInfo());
            card = processor.isEmpty() ? card : card + ", " + processor;
        }
        GLCapabilities caps = GL.getCapabilities();
        int width = 0;
        int height = 0;
        // The monitor and not the window, which is small on the first start
        Monitor monitor = Minecraft.getInstance().getWindow().findBestMonitor();
        if (monitor != null) {
            VideoMode mode = monitor.getCurrentMode();
            width = mode.getWidth();
            height = mode.getHeight();
        }
        return new Hardware(renderer == null ? "" : renderer, card, memoryMb(caps), width, height, hasGl43(caps));
    }

    /** NVIDIA tells the whole memory, AMD only what is free, Intel nothing. */
    private static int memoryMb(GLCapabilities caps) {
        if (caps.GL_NVX_gpu_memory_info) {
            return GL11C.glGetInteger(NVXGPUMemoryInfo.GL_GPU_MEMORY_INFO_TOTAL_AVAILABLE_MEMORY_NVX) / 1024;
        }
        if (caps.GL_ATI_meminfo) {
            int[] free = new int[4];
            GL11C.glGetIntegerv(ATIMeminfo.GL_TEXTURE_FREE_MEMORY_ATI, free);
            return free[0] / 1024;
        }
        return 0;
    }

    /** By the functions, not only the version: NVIDIA's driver tells Minecraft 3.2 and has the later ones all the same. */
    private static boolean hasGl43(GLCapabilities caps) {
        return caps.OpenGL43 || caps.glDispatchCompute != 0 && caps.glBindImageTexture != 0 && caps.GL_ARB_shader_storage_buffer_object;
    }
}
