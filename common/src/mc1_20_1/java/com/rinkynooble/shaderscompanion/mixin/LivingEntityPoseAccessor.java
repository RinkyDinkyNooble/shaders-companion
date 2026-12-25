package com.rinkynooble.shaderscompanion.mixin;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Swimming and gliding of distant entities, which never tick: Minecraft works both out in the entity's tick. */
@Mixin(LivingEntity.class)
public interface LivingEntityPoseAccessor {
    @Accessor("fallFlyTicks")
    void shaderscompanion$setFallFlyTicks(int ticks);

    @Invoker("updateSwimAmount")
    void shaderscompanion$updateSwimAmount();
}
