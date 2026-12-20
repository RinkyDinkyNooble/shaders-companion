package com.rinkynooble.shaderscompanion.compat;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.Tag;

/**
 * The light of a chunk that an older game saved. Bringing the chunk up to date drops it, since the game lights the chunk
 * anew when it next loads it; the far terrain reads chunks nobody loads, and would leave them out.
 */
public final class OldLight {
    /** The data version (1.20) since which chunks store their light as they do now. */
    private static final int SAME_FORMAT_SINCE = 3451;
    private static final String LIT = "isLightOn";
    private static final String[] LAYERS = {"BlockLight", "SkyLight"};

    /** Each section's layers by its height; null when the chunk has no light to keep. */
    private final Map<Byte, Tag[]> sections;

    private OldLight(Map<Byte, Tag[]> sections) {
        this.sections = sections;
    }

    /** A saved chunk's light, before the chunk is brought up to date. */
    public static OldLight of(CompoundTag chunk) {
        if (!Nbt.flag(chunk, LIT) || NbtUtils.getDataVersion(chunk) < SAME_FORMAT_SINCE) {
            return new OldLight(null);
        }
        Map<Byte, Tag[]> sections = new HashMap<>();
        for (CompoundTag section : Nbt.compounds(chunk, "sections")) {
            sections.put(Nbt.number(section, "Y"), new Tag[]{section.get(LAYERS[0]), section.get(LAYERS[1])});
        }
        return new OldLight(sections);
    }

    /** Gives the chunk its light back where the upgrade took it; returns the chunk. */
    public CompoundTag into(CompoundTag upgraded) {
        if (this.sections == null || Nbt.flag(upgraded, LIT)) {
            return upgraded;
        }
        for (CompoundTag section : Nbt.compounds(upgraded, "sections")) {
            Tag[] layers = this.sections.get(Nbt.number(section, "Y"));
            for (int i = 0; layers != null && i < LAYERS.length; i++) {
                if (layers[i] != null) {
                    section.put(LAYERS[i], layers[i]);
                }
            }
        }
        upgraded.putBoolean(LIT, true);
        return upgraded;
    }
}
