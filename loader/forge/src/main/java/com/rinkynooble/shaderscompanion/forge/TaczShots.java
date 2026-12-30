package com.rinkynooble.shaderscompanion.forge;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.lamps.TaczGuns;
import com.rinkynooble.shaderscompanion.platform.Platform;
import com.tacz.guns.api.event.common.GunFireEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fml.LogicalSide;

/**
 * Hears the shots of TaCZ's guns, for the light of their muzzle flashes ({@link TaczGuns#shot}): one event a round, the
 * player's own at once, everyone else's when the server tells of them.
 */
final class TaczShots {
    private static boolean broken;
    private static boolean failed;

    private TaczShots() {
    }

    /** At the client's start. */
    static void add() {
        if (Platform.INSTANCE.isModLoaded("tacz")) {
            try {
                Listener.add();
            } catch (LinkageError e) {
                give(e);
            }
        }
    }

    private static void give(LinkageError e) {
        broken = true;
        ShadersCompanion.LOGGER.warn("Shaders Companion: TaCZ {} doesn't say when its guns fire, so their flashes light nothing", Platform.INSTANCE.modVersion("tacz"), e);
    }

    /** Apart from the rest, so that TaCZ's classes are looked for only where it is there. */
    private static final class Listener {
        static void add() {
            // After those that may take the shot back
            MinecraftForge.EVENT_BUS.addListener(EventPriority.LOWEST, false, GunFireEvent.class, Listener::fired);
        }

        private static void fired(GunFireEvent event) {
            if (broken || event.getLogicalSide() != LogicalSide.CLIENT || event.getShooter() == null) {
                return;
            }
            try {
                TaczGuns.shot(event.getShooter(), event.getGunItemStack());
            } catch (LinkageError e) {
                give(e);
            } catch (RuntimeException e) {
                // TaCZ plays the shot's sound and animation after this: an odd gun mustn't lose them for its light
                if (!failed) {
                    failed = true;
                    ShadersCompanion.LOGGER.warn("Shaders Companion: no light for the shot of {} (logged once)", event.getGunItemStack(), e);
                }
            }
        }
    }
}
