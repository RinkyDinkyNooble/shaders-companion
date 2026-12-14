package com.rinkynooble.shaderscompanion.client.light;

import com.rinkynooble.shaderscompanion.client.game.LightCalls;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;

/**
 * Smooth lighting gives each corner of a face the average light of four cells in front of it: the cell the face looks into,
 * two beside that one and the one diagonal to it. A cell beside it may be a partial block (stairs, a slab) whose stored light
 * came in through its open sides; when its side toward the face's cell is closed (a stair's flat back turned to a dark room),
 * that light can't reach the face, yet Sodium (like vanilla) averages it in, so the floor, ceiling and walls along a wall of
 * stairs glow with the daylight outside. This says which of those samples to leave out ({@code AoFaceDataMixin} asks it).
 * <p>
 * The light engine has already decided which sides are closed: light passing an open side between two cells loses at most the
 * receiving cell's light block (at least 1) per step. So a cell beside the face's cell with more light than that (two steps
 * for the diagonal one) can't have shared an open side with it, and when a block that closes sides by its shape (stairs,
 * slabs, {@code useShapeForLightOcclusion}) is among the cells around the face's cell, its light is left out like a solid
 * block's: Sodium's corner blend then takes the lowest of the others in its place. Everywhere else the light is exactly
 * Sodium's (the shape test keeps out the light engine's own small gaps, measured beside lava at chunk borders).
 * <p>
 * A closed door's cell is the face's cell for the faces around the doorway (the wall's sides, the floor under the door, the
 * lintel): {@link DoorLight} gives it the light of the door's open side, and the cells beyond the door, outside, are brighter
 * than any light that crossed it. Those are left out too, or Sodium's corner blend (which counts a dark cell as an opaque one
 * and takes the others' light in its place) lights the doorway with the outside's full light.
 * <p>
 * One per chunk build thread's face data: not shared between threads.
 */
public final class CornerLight {
    /** Whether this face is checked: the fix is on and the face doesn't press against an opaque block. */
    private boolean active;
    /** Light samples read so far for this face. */
    private int samples;
    /** Block and sky light of the face's cell. */
    private int block;
    private int sky;
    /** The face's cell's light block beyond 1, or -1 until needed. */
    private int extraLoss;
    /** 1 when a block that closes sides by its shape is around the face's cell, 0 when none is, -1 until needed. */
    private int shapeNear;
    private Direction direction;
    private BlockGetter world;
    private final BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos near = new BlockPos.MutableBlockPos();

    /** A face begins that is left as Sodium lights it. */
    public void skipFace() {
        this.active = false;
    }

    /** A face begins: the cell it looks into, and that cell's block and sky light. */
    public void beginFace(BlockGetter world, int x, int y, int z, Direction direction, int block, int sky) {
        this.active = true;
        this.samples = 0;
        this.block = block;
        this.sky = sky;
        this.extraLoss = -1;
        this.shapeNear = -1;
        this.direction = direction;
        this.world = world;
        this.cell.set(x, y, z);
    }

    /** Whether the face's light samples are to be looked at ({@link #leavesOut}). */
    public boolean active() {
        return this.active;
    }

    /**
     * Whether the face's next light sample, with this block and sky light, is left out. The samples come in Sodium's order: the
     * face's cell, the four beside it, then the diagonal ones it reads (fewer when both cells between are opaque).
     */
    public boolean leavesOut(int block, int sky) {
        int sample = this.samples++;
        if (sample == 0) {
            return false;
        }
        int steps = sample <= 4 ? 1 : 2;
        int moreBlock = block - this.block;
        int moreSky = sky - this.sky;
        if (moreBlock <= steps && moreSky <= steps) {
            return false;
        }
        // Rare from here: only beside a closed side, a cell that dims light by more than 1 (tinted glass) or a gap in the
        // light engine's data
        if (this.extraLoss < 0) {
            this.extraLoss = Math.max(0, LightCalls.opacity(this.world.getBlockState(this.cell), this.world, this.cell) - 1);
        }
        int reach = steps + this.extraLoss;
        if (moreBlock <= reach && moreSky <= reach || !(DoorLight.closedDoorAt(this.cell.asLong()) || this.shapeNear())) {
            return false;
        }
        LightLeaks.closedSamples.increment();
        return true;
    }

    /** Whether a block that closes sides by its shape is one of the eight cells around the face's cell in its plane. */
    private boolean shapeNear() {
        if (this.shapeNear < 0) {
            this.shapeNear = 0;
            Direction.Axis axis = this.direction.getAxis();
            for (int a = -1; a <= 1 && this.shapeNear == 0; a++) {
                for (int b = -1; b <= 1; b++) {
                    if (a == 0 && b == 0) {
                        continue;
                    }
                    int dx = axis == Direction.Axis.X ? 0 : a;
                    int dy = axis == Direction.Axis.Y ? 0 : axis == Direction.Axis.X ? a : b;
                    int dz = axis == Direction.Axis.Z ? 0 : b;
                    this.near.setWithOffset(this.cell, dx, dy, dz);
                    if (this.world.getBlockState(this.near).useShapeForLightOcclusion()) {
                        this.shapeNear = 1;
                        break;
                    }
                }
            }
        }
        return this.shapeNear == 1;
    }
}
