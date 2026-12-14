package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.fog.Fog;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells the fog of explosions the server reports (TNT, creepers, TaCZ's grenades and rockets): they blow it apart. At the
 * head, before the explosion's own particle ({@link ExplosionParticleMixin}); the network thread's call is ignored.
 */
@Mixin(ClientPacketListener.class)
public abstract class ExplosionPacketMixin {
    @Inject(method = "handleExplosion", at = @At("HEAD"))
    private void shaderscompanion$explosion(ClientboundExplodePacket packet, CallbackInfo ci) {
        Fog.explosion(packet.center().x, packet.center().y, packet.center().z, packet.radius());
    }
}
