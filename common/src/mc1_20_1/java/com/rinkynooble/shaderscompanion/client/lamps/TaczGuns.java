package com.rinkynooble.shaderscompanion.client.lamps;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.platform.Platform;
import com.tacz.guns.api.TimelessAPI;
import com.tacz.guns.api.item.IAttachment;
import com.tacz.guns.api.item.IGun;
import com.tacz.guns.api.item.attachment.AttachmentType;
import com.tacz.guns.client.resource.GunDisplayInstance;
import com.tacz.guns.client.resource.pojo.display.gun.MuzzleFlash;
import com.tacz.guns.resource.modifier.custom.SilenceModifier;
import it.unimi.dsi.fastutil.Pair;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/** What the lamps ask of TaCZ on Minecraft 1.20.1: what is in a gun's laser slot, and its muzzle flash. Used only while TaCZ is there. */
public final class TaczGuns {
    private TaczGuns() {
    }

    /** At the client's start. */
    public static void add() {
        if (Platform.INSTANCE.isModLoaded("tacz")) {
            HeldLamps.gunLamp = TaczGuns::attachmentOrNone;
            HeldLamps.knownAttachment = TaczGuns::known;
        }
    }

    private static boolean known(String id) {
        try {
            return Tacz.known(id);
        } catch (LinkageError e) {
            return true;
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

    /** A gun is fired: it lights up what is around, if TaCZ shows a muzzle flash for it. */
    public static void shot(LivingEntity shooter, ItemStack stack) {
        float size = Tacz.flash(stack);
        if (size > 0.0F) {
            Flashes.shot(shooter, Tacz.gun(stack), size);
        }
    }

    /** Apart from the rest, so that its classes are looked for only where TaCZ is there. */
    private static final class Tacz {
        /** The scale most of TaCZ's guns give their flash (their display files: 0.4 to 2). */
        private static final float USUAL_FLASH = 0.75F;
        private static final float SMALLEST_FLASH = 0.6F;
        private static final float LARGEST_FLASH = 1.6F;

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

        static boolean known(String id) {
            return TimelessAPI.getCommonAttachmentIndex(new ResourceLocation(id)).isPresent();
        }

        static String gun(ItemStack stack) {
            IGun gun = IGun.getIGunOrNull(stack);
            return gun == null ? "" : String.valueOf(gun.getGunId(stack));
        }

        /** How large a gun's muzzle flash is, 1 for a usual one; 0 for one with a silencer or without a flash (as TaCZ's MuzzleFlashRender has it). */
        static float flash(ItemStack stack) {
            IGun gun = IGun.getIGunOrNull(stack);
            MuzzleFlash flash = TimelessAPI.getGunDisplay(stack).map(GunDisplayInstance::getMuzzleFlash).orElse(null);
            if (gun == null || flash == null || silenced(gun.getAttachmentId(stack, AttachmentType.MUZZLE)) || silenced(gun.getBuiltInAttachmentId(stack, AttachmentType.MUZZLE))) {
                return 0.0F;
            }
            return Math.max(SMALLEST_FLASH, Math.min(LARGEST_FLASH, flash.getScale() / USUAL_FLASH));
        }

        private static boolean silenced(ResourceLocation muzzle) {
            return muzzle != null && TimelessAPI.getCommonAttachmentIndex(muzzle)
                    .map(index -> index.getData().getModifier().get(SilenceModifier.ID))
                    .map(modifier -> modifier.getValue() instanceof Pair<?, ?> silence && Boolean.TRUE.equals(silence.right()))
                    .orElse(false);
        }
    }
}
