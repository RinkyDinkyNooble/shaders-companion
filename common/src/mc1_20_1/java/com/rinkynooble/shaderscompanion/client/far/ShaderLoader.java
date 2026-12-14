package com.rinkynooble.shaderscompanion.client.far;

import net.irisshaders.iris.uniforms.SystemTimeUniforms;

/** What the shared code asks of Oculus, the shader loader of this Minecraft version. Render thread. */
public final class ShaderLoader {
    public static final String NAME = "Oculus";
    /** Its frame counter starts over after this many. */
    private static final int FRAMES = 720720;

    private ShaderLoader() {
    }

    /** The frame counter as it is now (a pack's {@code frameCounter} during the world's rendering). */
    public static int frame() {
        return SystemTimeUniforms.COUNTER.getAsInt() % FRAMES;
    }

    /**
     * The frame counter the world's rendering will have, asked from the frame hook before it: Oculus counts the frame at
     * the head of {@code LevelRenderer.renderLevel}, after the hook.
     */
    public static int frameToCome() {
        return (frame() + 1) % FRAMES;
    }
}
