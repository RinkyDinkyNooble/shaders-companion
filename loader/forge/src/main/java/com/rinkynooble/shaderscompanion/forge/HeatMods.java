package com.rinkynooble.shaderscompanion.forge;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.material.BlockHeat;
import com.rinkynooble.shaderscompanion.client.material.HeatReader;
import com.rinkynooble.shaderscompanion.platform.Platform;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * What Cold Sweat, Ad Astra and Mekanism know of heat, for the hot air ({@link HeatReader}). The mods are optional and what is
 * asked of them is looked up by name: where one of them has changed, it is left out and the log says so once. Everything
 * asked here is there on a server's players too; what only the server knows (a machine's temperature) isn't asked. Which of
 * their machines are hot while they run is in the jar's {@code heat/blocks.txt}.
 */
final class HeatMods {
    private HeatMods() {
    }

    @FunctionalInterface
    private interface Maker {
        HeatReader make() throws ReflectiveOperationException;
    }

    /** At the client's start. */
    static void add() {
        add("cold_sweat", ColdSweat::new);
        add("ad_astra", AdAstra::new);
        add("mekanism", Mekanism::new);
    }

    private static void add(String mod, Maker maker) {
        if (!Platform.INSTANCE.isModLoaded(mod)) {
            return;
        }
        try {
            BlockHeat.add(maker.make());
        } catch (ReflectiveOperationException | LinkageError | ClassCastException e) {
            ShadersCompanion.LOGGER.info("Shaders Companion: the hot air knows nothing of {} {}: {}", mod, Platform.INSTANCE.modVersion(mod), e.toString());
        }
    }

    private static Class<?> find(String name) throws ClassNotFoundException {
        return Class.forName(name, false, HeatMods.class.getClassLoader());
    }

    /** Hands on what a method of the mod's threw. */
    private static RuntimeException thrown(Throwable e) {
        if (e instanceof Error error) {
            throw error;
        }
        return e instanceof RuntimeException runtime ? runtime : new IllegalStateException(e);
    }

    /** Biome temperatures by the hour, as the server set them, and the blocks its settings call hot (the player's own file). */
    static final class ColdSweat implements HeatReader {
        /** Degrees Celsius of its own unit. */
        private static final double UNIT = 25.0;
        /** What lava adds beside it, in degrees Celsius: hot as lava here. */
        private static final double LAVA = 16.7;

        private final MethodHandle biomeTemperature;
        private final Supplier<?> blockTemperatures;

        ColdSweat() throws ReflectiveOperationException {
            this.biomeTemperature = MethodHandles.publicLookup().findStatic(find("com.momosoftworks.coldsweat.util.world.WorldHelper"), "getBiomeTemperature",
                    MethodType.methodType(double.class, LevelAccessor.class, Holder.class));
            this.blockTemperatures = (Supplier<?>) find("com.momosoftworks.coldsweat.config.spec.WorldSettingsConfig").getField("BLOCK_TEMPERATURES").get(null);
        }

        @Override
        public String name() {
            return "Cold Sweat";
        }

        @Override
        public float outdoors(ClientLevel level, BlockPos at) {
            try {
                return (float) ((double) this.biomeTemperature.invoke((LevelAccessor) level, level.getBiome(at)) * UNIT);
            } catch (Throwable e) {
                throw thrown(e);
            }
        }

        @Override
        public List<String> blocks() {
            List<String> lines = new ArrayList<>();
            for (Object row : (List<?>) this.blockTemperatures.get()) {
                if (row instanceof List<?> values) {
                    String line = line(values);
                    if (line != null) {
                        lines.add(line);
                    }
                }
            }
            return lines;
        }

        /**
         * A row of its setting "Block Temperatures" (block or #tag, how much it adds beside it, range, unit, most, state)
         * as a line of heat.txt; null for one that cools, or that isn't understood.
         */
        static String line(List<?> row) {
            if (row.size() < 2 || !(row.get(0) instanceof String blocks) || !(row.get(1) instanceof Number adds)) {
                return null;
            }
            String unit = row.size() > 3 ? String.valueOf(row.get(3)).toLowerCase(Locale.ROOT) : "mc";
            double degrees = adds.doubleValue() * (unit.equals("f") ? 5.0 / 9.0 : unit.equals("c") ? 1.0 : UNIT);
            if (!(degrees > 0.0)) {
                return null;
            }
            String state = row.size() > 5 ? String.valueOf(row.get(5)).strip() : "";
            StringBuilder line = new StringBuilder(String.format(Locale.ROOT, "%.3f", Math.min(1.0, degrees / LAVA)));
            for (String block : blocks.split(",")) {
                line.append(' ').append(block.strip()).append(state.isEmpty() ? "" : "[" + state.replace(" ", "") + "]");
            }
            return line.toString();
        }
    }

    /** A planet's temperature, and that there is no air in orbit. */
    static final class AdAstra implements HeatReader {
        private final Object planets;
        private final MethodHandle planet;
        private final MethodHandle temperature;
        private final MethodHandle isSpace;

        AdAstra() throws ReflectiveOperationException {
            Class<?> api = find("earth.terrarium.adastra.api.planets.PlanetApi");
            Class<?> record = find("earth.terrarium.adastra.api.planets.Planet");
            this.planets = api.getField("API").get(null);
            this.planet = MethodHandles.publicLookup().findVirtual(api, "getPlanet", MethodType.methodType(record, Level.class));
            this.temperature = MethodHandles.publicLookup().findVirtual(record, "temperature", MethodType.methodType(short.class));
            this.isSpace = MethodHandles.publicLookup().findVirtual(record, "isSpace", MethodType.methodType(boolean.class));
        }

        @Override
        public String name() {
            return "Ad Astra";
        }

        private Object planet(ClientLevel level) {
            // The overworld is one of its planets, with 15 degrees in every biome
            if (level.dimension() == Level.OVERWORLD) {
                return null;
            }
            try {
                return this.planet.invoke(this.planets, (Level) level);
            } catch (Throwable e) {
                throw thrown(e);
            }
        }

        @Override
        public float outdoors(ClientLevel level, BlockPos at) {
            Object here = this.planet(level);
            try {
                return here == null ? Float.NaN : (short) this.temperature.invoke(here);
            } catch (Throwable e) {
                throw thrown(e);
            }
        }

        @Override
        public boolean airless(ClientLevel level) {
            Object here = this.planet(level);
            try {
                return here != null && (boolean) this.isSpace.invoke(here);
            } catch (Throwable e) {
                throw thrown(e);
            }
        }
    }

    /**
     * Its reactors while they burn and its boiler while it is hot. A player's game knows no temperature of them, but whether a
     * reactor burns, and that the boiler's superheating elements are active from 100 degrees on.
     */
    static final class Mekanism implements HeatReader {
        private static final float FISSION = 0.45F;
        private static final float FUSION = 0.7F;
        private static final float BOILER = 0.35F;
        private static final BooleanProperty ACTIVE = BooleanProperty.create("active");

        private final Class<?> tile;
        private final Method isMaster;
        private final Method multiblock;
        private final Method isFormed;
        private final Method minPos;
        private final Method maxPos;
        private final Class<?> boiler;

        Mekanism() throws ReflectiveOperationException {
            Class<?> data = find("mekanism.common.lib.multiblock.MultiblockData");
            this.tile = find("mekanism.common.tile.prefab.TileEntityMultiblock");
            this.isMaster = this.tile.getMethod("isMaster");
            this.multiblock = this.tile.getMethod("getMultiblock");
            this.isFormed = data.getMethod("isFormed");
            this.minPos = data.getMethod("getMinPos");
            this.maxPos = data.getMethod("getMaxPos");
            this.boiler = find("mekanism.common.content.boiler.BoilerMultiblockData");
        }

        @Override
        public String name() {
            return "Mekanism";
        }

        @Override
        public void structures(ClientLevel level, BlockPos around, int reach, Consumer<Structure> found) {
            try {
                for (int z = around.getZ() - reach >> 4; z <= around.getZ() + reach >> 4; z++) {
                    for (int x = around.getX() - reach >> 4; x <= around.getX() + reach >> 4; x++) {
                        LevelChunk chunk = level.getChunkSource().getChunk(x, z, false);
                        if (chunk == null) {
                            continue;
                        }
                        for (BlockEntity entity : chunk.getBlockEntities().values()) {
                            if (this.tile.isInstance(entity) && (boolean) this.isMaster.invoke(entity)) {
                                this.structure(level, this.multiblock.invoke(entity), found);
                            }
                        }
                    }
                }
            } catch (ReflectiveOperationException e) {
                throw thrown(e.getCause() == null ? e : e.getCause());
            }
        }

        private void structure(ClientLevel level, Object data, Consumer<Structure> found) throws ReflectiveOperationException {
            float heat = switch (data.getClass().getSimpleName()) {
                case "FissionReactorMultiblockData" -> FISSION;
                case "FusionReactorMultiblockData" -> FUSION;
                default -> this.boiler.isInstance(data) ? BOILER : 0.0F;
            };
            if (heat == 0.0F || !(boolean) this.isFormed.invoke(data)) {
                return;
            }
            BlockPos min = (BlockPos) this.minPos.invoke(data);
            BlockPos max = (BlockPos) this.maxPos.invoke(data);
            boolean hot = this.boiler.isInstance(data) ? boils(level, min, max) : (boolean) data.getClass().getMethod("isBurning").invoke(data);
            if (hot) {
                found.accept(new Structure(min, max, heat));
            }
        }

        /** Whether one of the boiler's superheating elements is active: they are all or none. */
        private static boolean boils(ClientLevel level, BlockPos min, BlockPos max) {
            for (BlockPos at : BlockPos.betweenClosed(min.offset(1, 1, 1), max.offset(-1, -1, -1))) {
                BlockState state = level.getBlockState(at);
                if (!state.isAir() && state.getBlock().getDescriptionId().equals("block.mekanism.superheating_element")) {
                    return state.hasProperty(ACTIVE) && state.getValue(ACTIVE);
                }
            }
            return false;
        }
    }
}
