package com.rinkynooble.shaderscompanion.compat;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;

/** Reading saved data whose entries may be missing or of another kind, in the words of Minecraft 1.21.11 and later. */
public final class Nbt {
    private Nbt() {
    }

    /** "" when there is none. */
    public static String text(CompoundTag tag, String name) {
        return tag.getStringOr(name, "");
    }

    /** False when there is none. */
    public static boolean flag(CompoundTag tag, String name) {
        return tag.getBooleanOr(name, false);
    }

    /** 0 when there is none. */
    public static byte number(CompoundTag tag, String name) {
        return tag.getByteOr(name, (byte) 0);
    }

    public static boolean hasInt(CompoundTag tag, String name) {
        return tag.get(name) instanceof IntTag;
    }

    /** Null when there is none. */
    public static CompoundTag compound(CompoundTag tag, String name) {
        return tag.getCompound(name).orElse(null);
    }

    /** The compounds of a list; none when there is no such list. */
    public static List<CompoundTag> compounds(CompoundTag tag, String name) {
        return tag.getListOrEmpty(name).compoundStream().toList();
    }

    /** The array itself, not a copy; null when there is none. */
    public static byte[] bytes(CompoundTag tag, String name) {
        return tag.getByteArray(name).orElse(null);
    }
}
