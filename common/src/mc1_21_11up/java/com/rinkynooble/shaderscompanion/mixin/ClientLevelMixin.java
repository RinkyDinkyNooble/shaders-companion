package com.rinkynooble.shaderscompanion.mixin;

import com.rinkynooble.shaderscompanion.client.far.FarStore;
import com.rinkynooble.shaderscompanion.client.lattice.Lattice;
import com.rinkynooble.shaderscompanion.client.light.DoorLight;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells the lattice, the door light and the far store where blocks changed (every client block change passes here)
 * and where chunk data arrived.
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {
    @Inject(method = "sendBlockUpdated", at = @At("HEAD"))
    private void shaderscompanion$blockChanged(BlockPos pos, BlockState oldState, BlockState newState, int flags, CallbackInfo ci) {
        Lattice.markBlock(pos);
        DoorLight.blockChanged(pos, oldState, newState);
        FarStore.blockChanged((ClientLevel) (Object) this, pos);
    }

    @Inject(method = "setSectionDirtyWithNeighbors", at = @At("HEAD"))
    private void shaderscompanion$sectionChanged(int x, int y, int z, CallbackInfo ci) {
        this.shaderscompanion$changed(x, y, z);
    }

    /**
     * Since 1.21.2 a chunk that arrives from the server marks its sections here, as one range: its own column and the
     * columns around it, from the bottom section to the top (1.21.1 marked each of its sections with its neighbours,
     * one call each). As then, the chunk's own sections are what changed; any other range is taken whole.
     */
    @Inject(method = "setSectionRangeDirty", at = @At("HEAD"))
    private void shaderscompanion$sectionsChanged(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, CallbackInfo ci) {
        if (maxX - minX == 2 && maxZ - minZ == 2) {
            minX = maxX = minX + 1;
            minZ = maxZ = minZ + 1;
        }
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = minY; y <= maxY; y++) {
                    this.shaderscompanion$changed(x, y, z);
                }
            }
        }
    }

    @Unique
    private void shaderscompanion$changed(int x, int y, int z) {
        Lattice.markSection(x, y, z);
        DoorLight.sectionChanged(x, y, z);
        FarStore.sectionChanged((ClientLevel) (Object) this, x, y, z);
    }
}
