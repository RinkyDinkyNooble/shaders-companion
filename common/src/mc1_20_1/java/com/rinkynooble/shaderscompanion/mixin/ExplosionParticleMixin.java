package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.Fog;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Tells the fog of explosions by the game's explosion particles, for mods that send their explosions in messages of their
 * own (Superb Warfare's shells, rockets and mines): those draw these particles, and no explosion packet comes.
 */
@Mixin(ParticleEngine.class)
public abstract class ExplosionParticleMixin {
    @Inject(method = "createParticle", at = @At("HEAD"))
    private void shaderscompanion$explosion(ParticleOptions options, double x, double y, double z, double dx, double dy, double dz,
                                            CallbackInfoReturnable<Particle> cir) {
        if (options == ParticleTypes.EXPLOSION || options == ParticleTypes.EXPLOSION_EMITTER) {
            boolean puff = options == ParticleTypes.EXPLOSION;
            Fog.explosion(x, y, z, puff ? 2.0F : 4.0F, puff);
        }
    }
}
