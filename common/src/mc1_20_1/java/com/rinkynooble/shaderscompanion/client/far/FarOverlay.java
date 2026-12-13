package com.rinkynooble.shaderscompanion.client.far;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.FarTextures;
import com.rinkynooble.shaderscompanion.client.Gl;
import com.rinkynooble.shaderscompanion.client.GlState;
import com.rinkynooble.shaderscompanion.client.Program;
import com.rinkynooble.shaderscompanion.client.Shaders;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;

/**
 * The far terrain's debug view: the far layers lit simply over the finished frame, where the screen shows sky
 * ({@code far_overlay.fsh}), or {@link #alone}. Render thread.
 */
final class FarOverlay {
    /** The debug view shows the far layers alone (not saved; {@code far show alone}). */
    static boolean alone;
    /** The texture units: the two layers' albedo and data, the far depth, the scene's depth. */
    private static final int UNITS = 6;

    private static Program program;
    private static int vertexArray;
    private static int sampler;
    /**
     * The screen's colour texture alone. The overlay samples the screen's depth texture, so it must not draw into the
     * screen's own framebuffer, where that texture is attached: sampling an attachment of the bound framebuffer is a
     * feedback loop with undefined results, and NVIDIA's compressed depth read as sky in bands over near terrain.
     */
    private static int framebuffer;
    /** The colour texture attached to {@link #framebuffer} (the screen's is made again when the window resizes). */
    private static int attached;

    private FarOverlay() {
    }

    /**
     * Draws it over the frame.
     *
     * @param projection the projection the far layers were drawn with
     * @param from       the camera they were drawn from
     */
    static void draw(RenderTarget main, Matrix4f projection, FarCamera from) {
        if (program == null) {
            program = new Program("far overlay", Shaders.compile(GL20C.GL_VERTEX_SHADER, "far_overlay.vsh"), Shaders.compile(GL20C.GL_FRAGMENT_SHADER, "far_overlay.fsh"));
        }
        GlState saved = GlState.capture();
        int vertexArrayBefore = GL11C.glGetInteger(GL30C.GL_VERTEX_ARRAY_BINDING);
        int[] textures = new int[UNITS];
        int[] samplers = new int[UNITS];
        for (int unit = 0; unit < UNITS; unit++) {
            Gl.activeTexture(GL13C.GL_TEXTURE0 + unit);
            textures[unit] = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
            samplers[unit] = GL11C.glGetInteger(GL33C.GL_SAMPLER_BINDING);
        }
        try {
            ensureObjects();
            int sceneDepth = alone ? 0 : main.getDepthTextureId();
            int[] bind = {FarTextures.albedo(), FarTextures.data(), FarTextures.translucentAlbedo(), FarTextures.translucentData(), FarTextures.depth(), sceneDepth};
            for (int unit = 0; unit < UNITS; unit++) {
                Gl.activeTexture(GL13C.GL_TEXTURE0 + unit);
                Gl.bindTexture(bind[unit]);
                GL33C.glBindSampler(unit, sampler);
            }
            Gl.activeTexture(GL13C.GL_TEXTURE0);
            Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, sceneDepth != 0 ? framebuffer(main) : main.frameBufferId);
            Gl.viewport(0, 0, main.width, main.height);
            Gl.disableScissorTest();
            Gl.disableDepthTest();
            Gl.depthMask(false);
            Gl.disableCull();
            // The overlay writes the far terrain with its haze already mixed in: no blending
            Gl.disableBlend();
            Gl.disableStencilTest();
            Gl.colorMask(true, true, true, true);
            setUniforms(main, projection, from, sceneDepth != 0);
            Gl.bindVertexArray(vertexArray);
            GL11C.glDrawArrays(GL11C.GL_TRIANGLES, 0, 3);
        } finally {
            for (int unit = UNITS - 1; unit >= 0; unit--) {
                GL33C.glBindSampler(unit, samplers[unit] != 0 && GL33C.glIsSampler(samplers[unit]) ? samplers[unit] : 0);
                Gl.activeTexture(GL13C.GL_TEXTURE0 + unit);
                Gl.bindTextureIfAlive(textures[unit]);
            }
            saved.restore();
            Gl.bindVertexArray(vertexArrayBefore != 0 && GL30C.glIsVertexArray(vertexArrayBefore) ? vertexArrayBefore : 0);
        }
    }

    private static void ensureObjects() {
        if (sampler == 0) {
            sampler = GL33C.glGenSamplers();
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_MIN_FILTER, GL11C.GL_NEAREST);
            GL33C.glSamplerParameteri(sampler, GL11C.GL_TEXTURE_MAG_FILTER, GL11C.GL_NEAREST);
            GL33C.glSamplerParameteri(sampler, GL14C.GL_TEXTURE_COMPARE_MODE, GL11C.GL_NONE);
        }
        if (vertexArray == 0) {
            vertexArray = GL30C.glGenVertexArrays();
        }
    }

    private static void setUniforms(RenderTarget main, Matrix4f projection, FarCamera from, boolean useScene) {
        Minecraft mc = Minecraft.getInstance();
        program.use();
        // The protocol's inverse projection (API.md): the frame's, with [2].w and [3].w from the far depth's N and F
        float near = FarRenderer.depthNear(from);
        float far = FarRenderer.depthFar(from);
        Matrix4f inverse = new Matrix4f(projection).invert();
        inverse.m23(-(far - near) / (2.0F * far * near)).m33((far + near) / (2.0F * far * near));
        program.setMatrix("u_InverseProjection", inverse.get(new float[16]));
        program.set("u_ScreenSize", (float) main.width, (float) main.height);
        program.set("u_Alone", alone ? 1 : 0);
        program.set("u_UseScene", useScene ? 1 : 0);
        // The sun moves in the x-y plane: up at noon, east (+x) at sunrise
        float partial = mc.getFrameTime();
        float sunAngle = mc.level == null ? 0.0f : mc.level.getSunAngle(partial);
        program.set("u_SunDir", -Mth.sin(sunAngle), Mth.cos(sunAngle), 0.0f);
        program.set("u_Daylight", mc.level == null ? 1.0f : Mth.clamp((mc.level.getSkyDarken(partial) - 0.2f) / 0.8f, 0.0f, 1.0f));
        program.set("u_FarRange", (float) from.farRange());
        // The vanilla fog colour of this frame (FogRenderer: time of day, weather, biome, sunsets)
        float[] fogColor = RenderSystem.getShaderFogColor();
        program.set("u_FogColor", Mth.clamp(fogColor[0], 0.0f, 1.0f), Mth.clamp(fogColor[1], 0.0f, 1.0f), Mth.clamp(fogColor[2], 0.0f, 1.0f));
        program.set("u_FogStart", from.farRange() * FarTerrain.FOG_START);
    }

    /**
     * The overlay's framebuffer with the screen's colour texture attached and no depth, or the screen's own framebuffer
     * if that can't be made complete (logged once). Attached every frame: a texture the screen made again (a resize) can
     * reuse the old one's name, and the old attachment would still be the deleted texture.
     */
    private static int framebuffer(RenderTarget main) {
        if (framebuffer < 0) {
            return main.frameBufferId;
        }
        if (framebuffer == 0) {
            framebuffer = GL30C.glGenFramebuffers();
            attached = 0;
        }
        Gl.bindFramebuffer(GL30C.GL_FRAMEBUFFER, framebuffer);
        int color = main.getColorTextureId();
        GL30C.glFramebufferTexture2D(GL30C.GL_FRAMEBUFFER, GL30C.GL_COLOR_ATTACHMENT0, GL11C.GL_TEXTURE_2D, color, 0);
        if (color != attached) {
            GL20C.glDrawBuffers(GL30C.GL_COLOR_ATTACHMENT0);
            int status = GL30C.glCheckFramebufferStatus(GL30C.GL_FRAMEBUFFER);
            if (status != GL30C.GL_FRAMEBUFFER_COMPLETE) {
                ShadersCompanion.LOGGER.warn("Shaders Companion far terrain: the debug view's framebuffer is incomplete (0x{}); drawing it into the screen's own",
                        Integer.toHexString(status));
                GL30C.glDeleteFramebuffers(framebuffer);
                framebuffer = -1;
                return main.frameBufferId;
            }
            attached = color;
        }
        return framebuffer;
    }

    static void release() {
        if (vertexArray != 0) {
            GL30C.glDeleteVertexArrays(vertexArray);
            vertexArray = 0;
        }
        if (sampler != 0) {
            GL33C.glDeleteSamplers(sampler);
            sampler = 0;
        }
        if (framebuffer > 0) {
            GL30C.glDeleteFramebuffers(framebuffer);
        }
        framebuffer = 0;
        attached = 0;
    }
}
