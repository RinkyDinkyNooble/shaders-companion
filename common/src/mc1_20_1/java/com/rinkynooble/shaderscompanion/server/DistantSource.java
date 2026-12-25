package com.rinkynooble.shaderscompanion.server;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.far.entity.DistantNet;
import com.rinkynooble.shaderscompanion.far.entity.EntityParts;
import com.rinkynooble.shaderscompanion.mixin.SynchedEntityDataAccessor;
import io.netty.buffer.Unpooled;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.dimension.DimensionType;

/** One of the server's entities, read for the players who see it from afar ({@link DistantTurns}), in the words of Minecraft 1.20.1. */
final class DistantSource implements DistantTurns.Source {
    private static final EquipmentSlot[] SLOTS = EquipmentSlot.values();
    /** Synced data that can't be written, told once each. */
    private static final Set<String> unwritable = new HashSet<>();

    /** Other mods' code threw while one was read: such types are left alone until the server stops. */
    static final Set<EntityType<?>> failed = new HashSet<>();

    private final Entity entity;
    private final ServerLevel level;
    private final EntityParts parts;
    private final ItemStack[] worn = new ItemStack[DistantNet.SLOTS];
    private final byte[][] gear = new byte[DistantNet.SLOTS][];

    DistantSource(Entity entity) {
        this.entity = entity;
        this.level = (ServerLevel) entity.level();
        this.parts = EntityParts.of(entity);
        Arrays.fill(this.worn, ItemStack.EMPTY);
        Arrays.fill(this.gear, new byte[0]);
    }

    /** Asks other mods' code, which must not stop the server's tick: when it throws, the entity counts as gone. */
    private <T> T ask(Supplier<T> question, T otherwise) {
        if (failed.contains(this.entity.getType())) {
            return otherwise;
        }
        try {
            return question.get();
        } catch (RuntimeException | LinkageError e) {
            failed.add(this.entity.getType());
            ShadersCompanion.LOGGER.warn("Shaders Companion distant entities: {} can't be read and is no longer shown from afar", EntityType.getKey(this.entity.getType()), e);
            return otherwise;
        }
    }

    @Override
    public int id() {
        return this.entity.getId();
    }

    @Override
    public UUID uuid() {
        return this.entity.getUUID();
    }

    @Override
    public int type() {
        return BuiltInRegistries.ENTITY_TYPE.getId(this.entity.getType());
    }

    @Override
    public boolean player() {
        return this.entity instanceof Player;
    }

    @Override
    public double x() {
        return this.entity.getX();
    }

    @Override
    public double y() {
        return this.entity.getY();
    }

    @Override
    public double z() {
        return this.entity.getZ();
    }

    @Override
    public DistantNet.Place place() {
        BlockPos eyes = BlockPos.containing(this.entity.getEyePosition());
        return DistantNet.Place.of(this.entity.getX(), this.entity.getY(), this.entity.getZ(), this.entity.getYRot(), this.entity.getXRot(), this.entity.getYHeadRot(),
                this.level.getBrightness(LightLayer.BLOCK, eyes), this.level.getBrightness(LightLayer.SKY, eyes), this.entity.getRootVehicle().onGround());
    }

    @Override
    public int vehicle() {
        Entity vehicle = this.entity.getVehicle();
        return vehicle == null ? DistantNet.NONE : vehicle.getId();
    }

    @Override
    public int seat() {
        Entity vehicle = this.entity.getVehicle();
        EntityParts seats = vehicle == null ? null : EntityParts.of(vehicle);
        return seats == null ? 0 : this.ask(() -> seats.seat(vehicle, this.entity), 0);
    }

    @Override
    public float[] parts() {
        return this.parts == null ? null : this.ask(() -> this.parts.read(this.entity), null);
    }

    /** Its item stacks as Minecraft sends them; one with more data than fits goes without it. */
    @Override
    public byte[][] gear() {
        return this.ask(this::dressed, this.gear.clone());
    }

    private byte[][] dressed() {
        if (this.entity instanceof LivingEntity living) {
            for (int slot = 0; slot < DistantNet.SLOTS; slot++) {
                ItemStack stack = living.getItemBySlot(SLOTS[slot]);
                if (!ItemStack.matches(stack, this.worn[slot])) {
                    this.worn[slot] = stack.copy();
                    this.gear[slot] = stack.isEmpty() ? new byte[0] : written(buf -> buf.writeItem(stack));
                    if (this.gear[slot].length > DistantNet.MAX_GEAR_BYTES) {
                        this.gear[slot] = written(buf -> buf.writeItem(new ItemStack(stack.getItem())));
                    }
                }
            }
        }
        return this.gear.clone();
    }

    @Override
    public Map<Integer, byte[]> items(Set<Integer> known) {
        Map<Integer, byte[]> items = new HashMap<>();
        for (SynchedEntityData.DataItem<?> item : ((SynchedEntityDataAccessor) this.entity.getEntityData()).shaderscompanion$itemsById().values()) {
            int id = item.getAccessor().getId();
            if (item.isSetToDefault() && !known.contains(id)) {
                continue;
            }
            try {
                byte[] value = written(item.value()::write);
                // The first byte is the item's number, which goes by itself
                items.put(id, Arrays.copyOfRange(value, 1, value.length));
            } catch (RuntimeException e) {
                String name = this.entity.getType() + " " + id;
                if (unwritable.add(name)) {
                    ShadersCompanion.LOGGER.warn("Shaders Companion distant entities: synced data {} can't be sent: {}", name, e.toString());
                }
            }
        }
        return items;
    }

    private static byte[] written(Consumer<FriendlyByteBuf> writer) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(64));
        try {
            writer.accept(buf);
            byte[] bytes = new byte[buf.readableBytes()];
            buf.readBytes(bytes);
            return bytes;
        } finally {
            buf.release();
        }
    }

    /** As ChunkMap's trackers work it out: the type's range, or a passenger's longer one, within the view distance. */
    @Override
    public double tracked() {
        int range = this.entity.getType().clientTrackingRange() * 16;
        for (Entity passenger : this.entity.getIndirectPassengers()) {
            range = Math.max(range, passenger.getType().clientTrackingRange() * 16);
        }
        return Math.min(this.level.getServer().getScaledTrackingDistance(range), this.level.getServer().getPlayerList().getViewDistance() * 16);
    }

    @Override
    public boolean hidden() {
        return this.ask(this::unseen, true);
    }

    private boolean unseen() {
        if (this.entity.isInvisible() || this.entity.isSpectator()) {
            return true;
        }
        Entity vehicle = this.entity.getVehicle();
        EntityParts seats = vehicle == null ? null : EntityParts.of(vehicle);
        return seats != null && seats.hides(vehicle, this.entity) || ShareConfig.DISTANT_HIDE_UNDERGROUND.get() && this.underground();
    }

    /** No sky light reaches its eyes or its top, in a world with a sky. */
    private boolean underground() {
        DimensionType type = this.level.dimensionType();
        return type.hasSkyLight() && !type.hasCeiling() && this.level.getBrightness(LightLayer.SKY, BlockPos.containing(this.entity.getEyePosition())) == 0
                && this.level.getBrightness(LightLayer.SKY, BlockPos.containing(this.entity.getX(), this.entity.getBoundingBox().maxY + 0.5, this.entity.getZ())) == 0;
    }

    @Override
    public DistantTurns.State state() {
        if (this.entity.level() != this.level || failed.contains(this.entity.getType())) {
            return DistantTurns.State.GONE;
        }
        Entity.RemovalReason reason = this.entity.getRemovalReason();
        return reason == null ? DistantTurns.State.PRESENT : reason == Entity.RemovalReason.UNLOADED_TO_CHUNK ? DistantTurns.State.UNLOADED : DistantTurns.State.GONE;
    }
}
