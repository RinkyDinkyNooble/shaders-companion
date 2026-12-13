package com.rinkynooble.shaderscompanion.compat;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/** Reading saved data whose entries may be missing or of another kind, in the words of Minecraft 1.20.1 to 1.21.1. */
public final class Nbt {
    private Nbt() {
    }

    /** "" when there is none. */
    public static String text(CompoundTag tag, String name) {
        return tag.getString(name);
    }

    /** False when there is none. */
    public static boolean flag(CompoundTag tag, String name) {
        return tag.getBoolean(name);
    }

    /** 0 when there is none. */
    public static byte number(CompoundTag tag, String name) {
        return tag.getByte(name);
    }

    public static boolean hasInt(CompoundTag tag, String name) {
        return tag.contains(name, Tag.TAG_INT);
    }

    /** Null when there is none. */
    public static CompoundTag compound(CompoundTag tag, String name) {
        return tag.contains(name, Tag.TAG_COMPOUND) ? tag.getCompound(name) : null;
    }

    /** The compounds of a list; none when there is no such list. */
    public static List<CompoundTag> compounds(CompoundTag tag, String name) {
        return tag.getList(name, Tag.TAG_COMPOUND).stream().map(CompoundTag.class::cast).toList();
    }

    /** The array itself, not a copy; null when there is none. */
    public static byte[] bytes(CompoundTag tag, String name) {
        return tag.contains(name, Tag.TAG_BYTE_ARRAY) ? tag.getByteArray(name) : null;
    }
}
