package com.rinkynooble.shaderscompanion.client.view;

import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.jetbrains.annotations.Nullable;

/**
 * Since Minecraft 26.2 the entity features write their vertices into the frame's staged GPU buffer as they prepare, and
 * there is no buffer source to hand the capture in as: while a capture runs, every vertex builder a feature renderer
 * asks for (CaptureBuffersMixin) is the capture's sink for that render type. Set by {@link #redirect} around each
 * capture; only the views' own feature dispatcher ({@link EntityDraw}) prepares while one runs.
 */
public final class CaptureBufferSource {
    /** The capture while one runs, else null. */
    private static EntityCapture current;

    private CaptureBufferSource() {
    }

    /** The capture's sink for a render type while a capture runs (read by CaptureBuffersMixin), else null. */
    public static @Nullable VertexConsumer buffer(RenderType type) {
        EntityCapture capture = current;
        return capture != null ? capture.sink(RenderTypeTextures.unwrap(type)) : null;
    }

    /** Sends the feature renderers' vertices to {@code target} until the returned redirect is closed. */
    static Redirect redirect(EntityCapture target) {
        EntityCapture previous = current;
        current = target;
        return () -> current = previous;
    }

    /** Ends a redirect. */
    interface Redirect extends AutoCloseable {
        @Override
        void close();
    }
}
