package com.rinkynooble.shaderscompanion.client.lamps;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.platform.Platform;
import com.tacz.guns.api.item.IAttachment;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/** What the lamps ask of TaCZ on Minecraft 1.20.1: what is in a gun's laser slot. Used only while TaCZ is there. */
public final class TaczGuns {
    private TaczGuns() {
    }

    /** At the client's start. */
    public static void add() {
        if (Platform.INSTANCE.isModLoaded("tacz")) {
            HeldLamps.gunLamp = TaczGuns::attachmentOrNone;
        }
    }

    private static String attachmentOrNone(ItemStack stack) {
        try {
            return Tacz.attachment(stack);
        } catch (LinkageError e) {
            HeldLamps.gunLamp = gun -> null;
            ShadersCompanion.LOGGER.warn("Shaders Companion: TaCZ {} doesn't say what is on its guns, so none of them shines", Platform.INSTANCE.modVersion("tacz"), e);
            return null;
        }
    }

    /** Whether a gun, or an attachment of one, is drawn in somebody's hands. */
    public static boolean held(ItemDisplayContext context) {
        return context.firstPerson() || context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
    }

    /** Whether this is an attachment that shines by the lights file, or a gun with one in its laser slot. */
    public static boolean shines(ItemStack stack) {
        String id = Tacz.attachment(stack);
        return id != null && LampConfig.FILE.get().attachments().containsKey(id);
    }

    /** Apart from the rest, so that its classes are looked for only where TaCZ is there. */
    private static final class Tacz {
        /** The attachment's id: the stack's own, or the one in a gun's laser slot (fitted, else built in); null for none. */
        static String attachment(ItemStack stack) {
            IAttachment attachment = IAttachment.getIAttachmentOrNull(stack);
            if (attachment != null) {
                return String.valueOf(attachment.getAttachmentId(stack));
            }
            IGun gun = IGun.getIGunOrNull(stack);
            if (gun == null) {
                return null;
            }
            ResourceLocation fitted = gun.getAttachmentId(stack, AttachmentType.LASER);
            if (fitted == null || fitted.getPath().equals("empty")) {
                fitted = gun.getBuiltInAttachmentId(stack, AttachmentType.LASER);
            }
            return fitted == null ? null : fitted.toString();
        }
    }
}
