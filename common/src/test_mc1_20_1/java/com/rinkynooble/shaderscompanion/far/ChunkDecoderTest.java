package com.rinkynooble.shaderscompanion.far;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.mojang.serialization.Lifecycle;
import com.rinkynooble.shaderscompanion.TestGame;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Saved chunks made by hand: a dimension of 8 sections, from section 0 up. */
class ChunkDecoderTest {
    private static ChunkDecoder decoder;

    @BeforeAll
    static void registries() {
        TestGame.start();
        MappedRegistry<Biome> biomes = new MappedRegistry<>(Registries.BIOME, Lifecycle.stable());
        for (var key : List.of(Biomes.PLAINS, Biomes.DESERT, Biomes.FOREST)) {
            Registry.register(biomes, key, new Biome.BiomeBuilder().hasPrecipitation(false).temperature(1).downfall(0)
                    .specialEffects(new BiomeSpecialEffects.Builder().fogColor(0).waterColor(0).waterFogColor(0).skyColor(0).build())
                    .mobSpawnSettings(MobSpawnSettings.EMPTY).generationSettings(BiomeGenerationSettings.EMPTY).build());
        }
        biomes.freeze();
        decoder = new ChunkDecoder(0, 8, true, biomes);
    }

    private static CompoundTag chunk(String status, CompoundTag... sections) {
        CompoundTag chunk = new CompoundTag();
        chunk.putString("Status", status);
        ListTag list = new ListTag();
        list.addAll(Arrays.asList(sections));
        chunk.put("sections", list);
        return chunk;
    }

    private static CompoundTag litByTheGame(CompoundTag chunk) {
        chunk.putBoolean("isLightOn", true);
        return chunk;
    }

    /** As Starlight saves a chunk it has lit. */
    private static CompoundTag litByStarlight(CompoundTag chunk) {
        chunk.putBoolean("isLightOn", false);
        chunk.putInt("starlight.light_version", 9);
        return chunk;
    }

    private static CompoundTag section(int y, String block) {
        CompoundTag section = new CompoundTag();
        section.putByte("Y", (byte) y);
        CompoundTag state = new CompoundTag();
        state.putString("Name", block);
        ListTag palette = new ListTag();
        palette.add(state);
        CompoundTag states = new CompoundTag();
        states.put("palette", palette);
        section.put("block_states", states);
        return section;
    }

    private static CompoundTag withSky(CompoundTag section, int light) {
        byte[] data = new byte[2048];
        Arrays.fill(data, (byte) (light << 4 | light));
        section.putByteArray("SkyLight", data);
        return section;
    }

    private static CapturedSection at(List<CapturedSection> sections, int y) {
        return sections.stream().filter(section -> section.y == y).findFirst().orElse(null);
    }

    private static List<CapturedSection> decode(CompoundTag chunk, int expectedErrors) {
        int[] errors = new int[1];
        List<CapturedSection> sections = decoder.decode(chunk, 3, -4, 7, errors);
        assertEquals(expectedErrors, errors[0], "errors");
        return sections;
    }

    @Test
    void whichChunksCanBeRead() {
        assertEquals(ChunkSource.Status.COMPLETE, ChunkDecoder.check(litByTheGame(chunk("minecraft:full"))));
        assertEquals(ChunkSource.Status.COMPLETE, ChunkDecoder.check(litByStarlight(chunk("minecraft:full"))));
        assertEquals(ChunkSource.Status.NOT_LIT, ChunkDecoder.check(chunk("minecraft:full")));
        assertEquals(ChunkSource.Status.NOT_FULL, ChunkDecoder.check(litByTheGame(chunk("minecraft:features"))));
        assertEquals(ChunkSource.Status.NOT_FULL, ChunkDecoder.check(litByStarlight(chunk("minecraft:light"))));
        assertEquals(ChunkSource.Status.NOT_FULL, ChunkDecoder.check(new CompoundTag()));
    }

    @Test
    void theSkyLightAChunkDoesntSave() {
        // Stone at section 2; section 3 above it lit 9; what lies two above and higher is open sky
        List<CapturedSection> sections = decode(litByTheGame(chunk("minecraft:full", section(2, "minecraft:stone"), withSky(section(3, "minecraft:air"), 9))), 0);
        assertEquals(8, sections.size());
        assertEquals(Blocks.STONE.defaultBlockState(), at(sections, 2).state(77));
        assertEquals(0, at(sections, 2).sky(1, 1, 1), "kept for it, and left out as it is 0 throughout");
        assertEquals(9, at(sections, 3).sky(1, 1, 1));
        assertEquals(15, at(sections, 5).sky(1, 1, 1));
        assertEquals(0, at(sections, 1).sky(1, 1, 1));
        assertEquals(0, at(sections, 0).sky(1, 1, 1), "from the dark section above it");
        assertEquals(3, at(sections, 2).x);
        assertEquals(-4, at(sections, 2).z);
        assertEquals(7, at(sections, 2).generation);
    }

    @Test
    void starlightSaysWhichSectionsAreDark() {
        // Section 6 is far above any block of this chunk, but next to a neighbour's: Starlight keeps its light, all 0
        CompoundTag dark = section(6, "minecraft:air");
        dark.putInt("starlight.skylight_state", 1);
        List<CapturedSection> sections = decode(litByStarlight(chunk("minecraft:full", section(2, "minecraft:stone"), dark)), 0);
        assertEquals(0, at(sections, 6).sky(1, 1, 1));
        assertEquals(0, at(sections, 5).sky(1, 1, 1));
        assertEquals(15, at(sections, 7).sky(1, 1, 1));
    }

    @Test
    void aBlockNoModHasAnyMoreIsAir() {
        List<CapturedSection> sections = decode(litByTheGame(chunk("minecraft:full", section(2, "gonemod:machine"), section(3, "minecraft:dirt"))), 0);
        assertEquals(8, sections.size());
        assertEquals(false, at(sections, 2).hasBlocks());
        assertEquals(Blocks.DIRT.defaultBlockState(), at(sections, 3).state(0));
    }

    @Test
    void brokenSectionsCostOnlyThemselves() {
        // Biomes pointing past their palette of 3
        CompoundTag biomes = section(2, "minecraft:stone");
        ListTag palette = new ListTag();
        for (String biome : new String[]{"minecraft:plains", "minecraft:desert", "minecraft:forest"}) {
            palette.add(StringTag.valueOf(biome));
        }
        CompoundTag container = new CompoundTag();
        container.put("palette", palette);
        container.putLongArray("data", new long[]{-1L, -1L});
        biomes.put("biomes", container);
        // Blocks without the indices their palette of two needs
        CompoundTag blocks = section(3, "minecraft:stone");
        CompoundTag second = new CompoundTag();
        second.putString("Name", "minecraft:dirt");
        blocks.getCompound("block_states").getList("palette", 10).add(second);
        List<CapturedSection> sections = decode(litByTheGame(chunk("minecraft:full", biomes, blocks, section(4, "minecraft:dirt"))), 2);
        assertEquals(6, sections.size());
        assertEquals(null, at(sections, 2));
        assertEquals(null, at(sections, 3));
        assertEquals(Blocks.DIRT.defaultBlockState(), at(sections, 4).state(4095));
    }

    @Test
    void blocksPointingPastTheirPaletteThrowWhenTheyAreRead() {
        CompoundTag blocks = section(2, "minecraft:stone");
        CompoundTag second = new CompoundTag();
        second.putString("Name", "minecraft:dirt");
        CompoundTag states = blocks.getCompound("block_states");
        states.getList("palette", 10).add(second);
        long[] data = new long[256];
        Arrays.fill(data, 0x5555555555555555L);
        states.putLongArray("data", data);
        CapturedSection broken = at(decode(litByTheGame(chunk("minecraft:full", blocks)), 0), 2);
        assertThrows(RuntimeException.class, () -> broken.state(0));
    }
}
