package com.rinkynooble.shaderscompanion.client.game;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraftforge.client.model.QuadTransformers;
import org.junit.jupiter.api.Test;

/** The light a model's quads carry, as Forge bakes a model file's "forge_data" into them. */
class BlockModelsTest {
    private static final int VERTEX_INTS = 8;

    private static BakedQuad quad() {
        return new BakedQuad(new int[4 * VERTEX_INTS], -1, Direction.UP, null, true);
    }

    private static int light(BakedQuad quad) {
        return BlockModels.light(quad.getVertices(), VERTEX_INTS);
    }

    @Test
    void aModelFilesLightIsRead() {
        assertEquals(0, light(quad()), "none, as most have");
        assertEquals(0xFF, light(QuadTransformers.applyingLightmap(15, 15).process(quad())));
        assertEquals(0xFA, light(QuadTransformers.applyingLightmap(10, 15).process(quad())));
        assertEquals(0x03, light(QuadTransformers.applyingLightmap(3, 0).process(quad())));
    }

    @Test
    void aQuadLitAtOneEndHasItsMean() {
        BakedQuad quad = quad();
        int full = QuadTransformers.applyingLightmap(12, 0).process(quad()).getVertices()[6];
        quad.getVertices()[6] = full;
        quad.getVertices()[VERTEX_INTS + 6] = full;
        assertEquals(6, light(quad));
    }
}
