package com.rinkynooble.shaderscompanion.compat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;

/** What is kept of a saved chunk's light while the chunk is brought up to date. */
class OldLightTest {
    private static final int OF_1_20_1 = 3465;
    private static final int OF_1_19_4 = 3337;

    private static byte[] layer(int value) {
        byte[] light = new byte[2048];
        Arrays.fill(light, (byte) value);
        return light;
    }

    private static CompoundTag section(int y, byte[] block, byte[] sky) {
        CompoundTag section = new CompoundTag();
        section.putByte("Y", (byte) y);
        if (block != null) {
            section.putByteArray("BlockLight", block);
        }
        if (sky != null) {
            section.putByteArray("SkyLight", sky);
        }
        return section;
    }

    private static CompoundTag chunk(int version, boolean lit, CompoundTag... sections) {
        CompoundTag chunk = new CompoundTag();
        chunk.putInt("DataVersion", version);
        if (lit) {
            chunk.putBoolean("isLightOn", true);
        }
        ListTag list = new ListTag();
        list.addAll(Arrays.asList(sections));
        chunk.put("sections", list);
        return chunk;
    }

    /** What the game's upgrade leaves of two sections: no light, and here the other way round. */
    private static CompoundTag upgraded() {
        return chunk(4671, false, section(1, null, null), section(-4, null, null));
    }

    @Test
    void theLightComesBackToItsSections() {
        CompoundTag saved = chunk(OF_1_20_1, true, section(-4, layer(3), null), section(1, layer(5), layer(7)));
        CompoundTag chunk = OldLight.of(saved).into(upgraded());
        assertTrue(Nbt.flag(chunk, "isLightOn"));
        CompoundTag high = Nbt.compounds(chunk, "sections").get(0);
        assertArrayEquals(layer(5), Nbt.bytes(high, "BlockLight"));
        assertArrayEquals(layer(7), Nbt.bytes(high, "SkyLight"));
        CompoundTag low = Nbt.compounds(chunk, "sections").get(1);
        assertArrayEquals(layer(3), Nbt.bytes(low, "BlockLight"));
        assertNull(Nbt.bytes(low, "SkyLight"));
    }

    @Test
    void aChunkThatWasntLitStaysUnlit() {
        CompoundTag chunk = OldLight.of(chunk(OF_1_20_1, false, section(1, layer(5), layer(7)))).into(upgraded());
        assertFalse(Nbt.flag(chunk, "isLightOn"));
        assertNull(Nbt.bytes(Nbt.compounds(chunk, "sections").get(0), "SkyLight"));
    }

    @Test
    void lightOfAnOlderFormatIsLeft() {
        assertFalse(Nbt.flag(OldLight.of(chunk(OF_1_19_4, true, section(1, layer(5), layer(7)))).into(upgraded()), "isLightOn"));
    }

    @Test
    void lightTheUpgradeKeptIsntTouched() {
        CompoundTag kept = chunk(4671, true, section(1, layer(9), layer(9)));
        CompoundTag chunk = OldLight.of(chunk(OF_1_20_1, true, section(1, layer(5), layer(7)))).into(kept);
        assertArrayEquals(layer(9), Nbt.bytes(Nbt.compounds(chunk, "sections").get(0), "SkyLight"));
    }
}
