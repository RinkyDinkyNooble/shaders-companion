package com.rinkynooble.shaderscompanion.client.fog;

import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.gl.Program;
import com.rinkynooble.shaderscompanion.client.world.AirSources;
import com.rinkynooble.shaderscompanion.client.world.Movers;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * What pushes the air of the fog's flow ({@link FogFlow}) in this step: entities along their way, and what blows air another
 * way ({@link AirSources}), in the same {@link #MOST} places of the shader. Render thread only.
 */
final class FogMovers {
    /** Both kinds together (fog_flow.csh has as many places); blowing ones leave the other half to what moves. */
    static final int MOST = 16;
    static final int MOST_SOURCES = 8;
    /** Slower things don't count, and faster ones have been teleported (blocks a second). */
    private static final double SLOWEST = 1.0;
    private static final double FASTEST = 400.0;
    /** From which speed on what moves parts the fog, and from which on the most (blocks a second). */
    private static final float PARTS_FROM = 2.0F;
    private static final float PARTS_MOST = 14.0F;
    /** How many blocks behind the player, past the end of its wake, the fog is parted while seen through its own eyes. */
    private static final double BEHIND_EYES = 3.0;
    /** Half the height of the disc a source blows out of, in blocks: so thick that a step of the flow can't jump it. */
    private static final float DISC = 0.75F;

    private int count;
    private int sources;
    private final float[] at = new float[MOST * 4];
    private final float[] half = new float[MOST * 4];
    private final float[] speed = new float[MOST * 4];

    /**
     * What moves or blows in the window, riders left to what they ride: in a crowd those that push the air most from where
     * the camera is, what the player rides always among them.
     */
    void gather(ClientLevel level, AABB window, Vec3 camera, float partialTick) {
        this.clear();
        List<Entity> moving = new ArrayList<>();
        List<Entity> flying = new ArrayList<>();
        List<AirSources.Source> blowing = new ArrayList<>();
        for (Entity entity : level.entitiesForRendering()) {
            if (entity.isPassenger() || entity.isSpectator()) {
                continue;
            }
            AirSources.Source source = AirSources.of(entity, partialTick);
            if (source != null) {
                flying.add(entity);
                if (window.inflate(source.radius()).contains(source.at())) {
                    blowing.add(source);
                }
            }
            double fast = push(velocity(entity), source != null).length();
            if (fast >= SLOWEST && fast <= FASTEST && entity.getBoundingBox().intersects(window)) {
                moving.add(entity);
            }
        }
        blowing = Movers.strongest(blowing, MOST_SOURCES, camera);
        Entity viewer = Minecraft.getInstance().getCameraEntity();
        Entity seenFrom = viewer == null || ClientCalls.camera().isDetached() ? null : viewer.getRootVehicle();
        Vec3 corner = new Vec3(window.minX, window.minY, window.minZ);
        for (Entity entity : Movers.strongest(moving, MOST - blowing.size(), viewer, camera)) {
            Vec3 velocity = velocity(entity);
            // Where it is drawn this frame: its box is the tick's
            AABB box = entity.getBoundingBox().move(velocity.scale(0.05 * (partialTick - 1.0)).subtract(corner));
            this.add(box, push(velocity, flying.contains(entity)), entity == seenFrom);
        }
        // After the bodies: where a rotor and what hangs under it overlap, the shader takes the later one
        for (AirSources.Source source : blowing) {
            this.add(source, corner);
        }
    }

    void clear() {
        this.count = 0;
        this.sources = 0;
        Arrays.fill(this.at, 0.0F);
    }

    /** Blocks a second over the last tick. */
    private static Vec3 velocity(Entity entity) {
        return new Vec3((entity.getX() - entity.xo) * 20.0, (entity.getY() - entity.yo) * 20.0, (entity.getZ() - entity.zo) * 20.0);
    }

    /** How a body pushes the air as it moves: under its own running rotor only sideways, as up and down the rotor's wind is stronger. */
    static Vec3 push(Vec3 velocity, boolean underRotor) {
        return underRotor ? new Vec3(velocity.x, 0.0, velocity.z) : velocity;
    }

    /** A body, its box in the window's cells. */
    void add(AABB box, Vec3 push, boolean seenFrom) {
        int i = this.count++ * 4;
        double fast = push.length();
        // The faster it goes, the wider the air it takes along
        float wide = (float) Math.min(1.5, fast * 0.05);
        this.half[i] = (float) box.getXsize() * 0.5F + wide;
        this.half[i + 1] = (float) box.getYsize() * 0.5F + 0.5F * wide;
        this.half[i + 2] = (float) box.getZsize() * 0.5F + wide;
        this.speed[i] = (float) push.x;
        this.speed[i + 1] = (float) push.y;
        this.speed[i + 2] = (float) push.z;
        Vec3 middle = box.getCenter();
        if (seenFrom) {
            // Seen from inside, the wake starts behind the eyes: the fog the player moves into stays around them
            // (within of fog_flow.csh reaches to 4/3 of the half box and half a block)
            double reach = (Math.max(this.half[i], Math.max(this.half[i + 1], this.half[i + 2])) + 0.5) * 4.0 / 3.0 + BEHIND_EYES;
            middle = middle.subtract(push.scale(reach / fast));
        }
        float parts = Mth.clamp(((float) fast - PARTS_FROM) / (PARTS_MOST - PARTS_FROM), 0.0F, 1.0F);
        this.at[i] = (float) middle.x;
        this.at[i + 1] = (float) middle.y;
        this.at[i + 2] = (float) middle.z;
        this.at[i + 3] = 0.5F * parts * parts;
    }

    /** What blows air, in a window with this lowest corner: a flat shape, blowing in full over two thirds of the disc's radius. */
    void add(AirSources.Source source, Vec3 corner) {
        int i = this.count++ * 4;
        this.sources++;
        this.half[i] = this.half[i + 2] = Math.max(0.0F, (float) source.radius() * 0.8F - 0.5F);
        this.half[i + 1] = DISC;
        this.speed[i] = (float) (source.way().x * source.speed());
        this.speed[i + 1] = (float) (source.way().y * source.speed());
        this.speed[i + 2] = (float) (source.way().z * source.speed());
        this.at[i] = (float) (source.at().x - corner.x);
        this.at[i + 1] = (float) (source.at().y - corner.y);
        this.at[i + 2] = (float) (source.at().z - corner.z);
        this.at[i + 3] = (float) source.parts();
    }

    void uniforms(Program program) {
        program.set("u_Movers", this.count);
        program.setVectors("u_MoverAt", this.at);
        program.setVectors("u_MoverHalf", this.half);
        program.setVectors("u_MoverSpeed", this.speed);
    }

    /** A place's four numbers, then its half box's, then its speed's. */
    float[] place(int i) {
        float[] all = new float[12];
        System.arraycopy(this.at, i * 4, all, 0, 4);
        System.arraycopy(this.half, i * 4, all, 4, 4);
        System.arraycopy(this.speed, i * 4, all, 8, 4);
        return all;
    }

    String status() {
        return this.count - this.sources + " things moving in it, " + this.sources + " rotors blowing";
    }
}
