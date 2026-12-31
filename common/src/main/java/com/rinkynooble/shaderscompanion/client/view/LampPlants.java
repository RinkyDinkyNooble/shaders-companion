package com.rinkynooble.shaderscompanion.client.view;

import com.rinkynooble.shaderscompanion.client.gl.PixelTransfer;
import com.rinkynooble.shaderscompanion.client.gl.Shaders;
import com.rinkynooble.shaderscompanion.client.material.Foliage;
import com.rinkynooble.shaderscompanion.client.material.PipelineIds;
import com.rinkynooble.shaderscompanion.client.pack.CompanionTexture;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntMaps;
import java.nio.ByteBuffer;
import java.util.BitSet;
import java.util.Set;
import net.irisshaders.iris.shaderpack.materialmap.WorldRenderingSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL13C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;
import org.lwjgl.system.MemoryUtil;

/**
 * Which blocks are plants, for the lamps' shadow maps: they cast shadows on all but other plants, so {@code lamps_solid} is
 * drawn without them (API.md, "Lamps"). Which they are says {@link Foliage}, but the chunk meshes know a block by its id in the
 * shader pack alone: so this is a table of the ids foliage has, those the pack gives it and the mod's own. Should foliage come
 * without an id, its quads tell it where they stand diagonally, as crossed planes do (lamp_plants.glsl). Render thread only.
 */
final class LampPlants {
    /** Which blocks a draw of the chunk meshes takes: lamp_plants.glsl's {@code u_Plants}. */
    static final int ALL = 0;
    static final int WITHOUT = 1;
    static final int ALONE = 2;

    /** The table's texture unit while the terrain is drawn: unit 0 has the block atlas. */
    static final int UNIT = 1;
    /** The ids the table has: Oculus's chunk meshes hold them as shorts. */
    static final int IDS = 1 << 15;
    private static final int WIDTH = 256;

    private static final CompanionTexture TABLE = new CompanionTexture(null, GL30C.GL_R8, GL11C.GL_RED, GL11C.GL_UNSIGNED_BYTE, GL11C.GL_NEAREST);
    /** The shader pack's ids and the foliage the table was made from. */
    private static Object2IntMap<BlockState> madeFrom;
    private static Set<BlockState> madeFor;
    private static int count;
    /** What was bound to {@link #UNIT}. */
    private static int texture;
    private static int sampler;

    private LampPlants() {
    }

    /** What makes cube_terrain.vsh leave plants out, or all else. */
    static String defines() {
        return "#define LAMP_PLANTS " + IDS + "\n" + Shaders.source("lamp_plants.glsl");
    }

    /** Makes the table again when the shader pack's ids or the foliage are new. */
    static void update() {
        Object2IntMap<BlockState> now = WorldRenderingSettings.INSTANCE.getBlockStateIds();
        Set<BlockState> foliage = PipelineIds.foliage();
        if (now == madeFrom && foliage == madeFor && TABLE.width() > 0) {
            return;
        }
        BitSet plants = now == null ? new BitSet() : ids(now, foliage);
        TABLE.allocate(WIDTH, IDS / WIDTH);
        ByteBuffer texels = MemoryUtil.memCalloc(IDS);
        plants.stream().forEach(id -> texels.put(id, (byte) 255));
        try (PixelTransfer transfer = PixelTransfer.bind2D(TABLE.glId())) {
            GL11C.glTexSubImage2D(GL11C.GL_TEXTURE_2D, 0, 0, 0, WIDTH, IDS / WIDTH, GL11C.GL_RED, GL11C.GL_UNSIGNED_BYTE, texels);
        } finally {
            MemoryUtil.memFree(texels);
        }
        count = plants.cardinality();
        madeFrom = now;
        madeFor = foliage;
    }

    /** The ids foliage has in a pipeline's block state to id map, but for those that full cubes have as well. */
    static BitSet ids(Object2IntMap<BlockState> ids, Set<BlockState> foliage) {
        BitSet plants = new BitSet(IDS);
        for (BlockState state : foliage) {
            int id = ids.getOrDefault(state, -1);
            if (id >= 0 && id < IDS) {
                plants.set(id);
            }
        }
        Object2IntMaps.fastForEach(ids, entry -> {
            int id = entry.getIntValue();
            if (id >= 0 && plants.get(id) && !foliage.contains(entry.getKey()) && isFullCube(entry.getKey())) {
                plants.clear(id);
            }
        });
        return plants;
    }

    /** By what it stops, not its outline: a modded plant that names no outline of its own has a full block's. */
    private static boolean isFullCube(BlockState state) {
        try {
            return state.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        } catch (Throwable t) {
            // A block whose shape needs a real world: not known to be a full cube
            return false;
        }
    }

    /** Binds the table for the terrain; unit 0 is active before and after. {@link #unbind} puts back what the unit had, which is Minecraft's. */
    static void bind() {
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + UNIT);
        texture = GL11C.glGetInteger(GL11C.GL_TEXTURE_BINDING_2D);
        sampler = GL11C.glGetInteger(GL33C.GL_SAMPLER_BINDING);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, TABLE.glId());
        GL33C.glBindSampler(UNIT, 0);
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
    }

    static void unbind() {
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0 + UNIT);
        GL11C.glBindTexture(GL11C.GL_TEXTURE_2D, texture);
        GL33C.glBindSampler(UNIT, sampler);
        GL13C.glActiveTexture(GL13C.GL_TEXTURE0);
    }

    /** For the status command. */
    static String status() {
        return PipelineIds.foliageStatus() + ", by " + count + " ids";
    }
}
