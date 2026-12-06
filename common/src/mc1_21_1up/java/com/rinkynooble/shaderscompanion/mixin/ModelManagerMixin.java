package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.ClientInit;
import net.minecraft.client.resources.model.ModelManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The block models were baked again (a resource reload): what is worked out from them is forgotten (Forge's build had its model event). */
@Mixin(ModelManager.class)
public abstract class ModelManagerMixin {
    @Inject(method = "apply", at = @At("TAIL"))
    private void shaderscompanion$modelsBaked(CallbackInfo ci) {
        ClientInit.modelsBaked();
    }
}
