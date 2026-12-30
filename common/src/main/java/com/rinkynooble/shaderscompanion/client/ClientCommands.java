package com.rinkynooble.shaderscompanion.client;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.rinkynooble.shaderscompanion.client.cloud.Clouds;
import com.rinkynooble.shaderscompanion.client.far.FarLink;
import com.rinkynooble.shaderscompanion.client.far.FarStore;
import com.rinkynooble.shaderscompanion.client.far.FarTerrain;
import com.rinkynooble.shaderscompanion.client.fog.Fog;
import com.rinkynooble.shaderscompanion.client.game.ClientCalls;
import com.rinkynooble.shaderscompanion.client.heat.Heat;
import com.rinkynooble.shaderscompanion.client.lamps.Lamps;
import com.rinkynooble.shaderscompanion.client.pack.Feature;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.client.view.LampView;
import com.rinkynooble.shaderscompanion.client.view.ViewPictures;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

/**
 * {@code /shaderscompanion debug} shows the cube faces in a corner, {@code status} prints the state, {@code dump} saves
 * the views as pictures, and {@code on} and {@code off} start and stop all drawing. {@code clouds status}, {@code clouds
 * reload} (config/shaderscompanion-clouds.json) and {@code clouds dump} (the clouds' textures as pictures) are the
 * companion clouds', {@code fog status}, {@code reload}, {@code dump} and {@code flow} (shows the air's movement around
 * you in the corner, the same again hides it) the fog's; {@code fog rotors} turns the wind of helicopters' rotors off and
 * on, to compare. {@code heat status} says how hot it is here, {@code heat reload} reads the user's hot blocks again.
 * {@code lights status} lists the lamps that shine, {@code lights reload} reads config/shaderscompanion-lights.json again.
 * {@code lod map <level> [radius]}
 * saves a map of the far store's level around you, {@code lod stats} prints its sizes and {@code lod import [radius]}
 * (singleplayer) adds the world's saved chunks within that many chunks of you to it, {@code lod import stop} stops
 * that. {@code far reset} offers to delete this world's far terrain in the current dimension and build it again,
 * {@code far reset confirm} (within 30 seconds) does it. {@code far on} and {@code far off} turn the far terrain on or off with the far store,
 * {@code far mode auto|companion|off} says whose far terrain is drawn (the setting farTerrain); {@code far show} draws it
 * in a debug view where the screen shows sky while the shader pack doesn't draw it itself, {@code far show alone} draws
 * it alone, {@code far hide} stops that; {@code far mesh on|off}, {@code far stats} and {@code far meshmap <level>
 * [radius]} check the far meshes.
 *
 * @param <S> the loader's command source for client commands
 */
public final class ClientCommands<S> {
    /** {@code lod import} without a radius: 256 chunks (4,096 blocks) each way. */
    private static final int IMPORT_RADIUS = 256;
    /** {@code lod map} and {@code far meshmap} without a radius, in nodes. */
    private static final int MAP_RADIUS = 4;

    private final BiConsumer<S, Component> feedback;

    private ClientCommands(BiConsumer<S, Component> feedback) {
        this.feedback = feedback;
    }

    /** Registers the commands with a loader's client dispatcher; {@code feedback} prints a line in the player's chat. */
    public static <S> void register(CommandDispatcher<S> dispatcher, BiConsumer<S, Component> feedback) {
        new ClientCommands<S>(feedback).register(dispatcher);
    }

    private void register(CommandDispatcher<S> dispatcher) {
        dispatcher.register(literal("shaderscompanion")
                .then(literal("on").executes(context -> setEnabled(context.getSource(), true)))
                .then(literal("off").executes(context -> setEnabled(context.getSource(), false)))
                .then(literal("debug").executes(context -> say(context.getSource(), "Shaders Companion view " + (DebugOverlay.toggle() ? "shown" : "hidden"))))
                .then(literal("status").executes(context -> say(context.getSource(), DebugOverlay.statusLines())))
                .then(literal("dump").executes(context -> save(context.getSource(), () -> {
                    String prefix = ViewPictures.save();
                    return prefix == null ? "Nothing drawn yet" : "Saved screenshots/" + prefix + "-preview.png, -albedo.png and -distance.png";
                })))
                .then(clouds())
                .then(fog())
                .then(heat())
                .then(lights())
                .then(lod())
                .then(far()));
    }

    private LiteralArgumentBuilder<S> clouds() {
        return literal("clouds")
                .then(literal("status").executes(context -> say(context.getSource(), Clouds.statusLines().toArray(String[]::new))))
                .then(literal("reload").executes(context -> say(context.getSource(), Clouds.reload())))
                .then(literal("dump").executes(context -> save(context.getSource(),
                        () -> "Saved screenshots/" + Clouds.dump() + "-map.png, -noise.png, -shape.png, -detail.png and -disturb.png (those there are)")));
    }

    private LiteralArgumentBuilder<S> heat() {
        return literal("heat")
                .then(literal("status").executes(context -> say(context.getSource(), Heat.statusLines().toArray(String[]::new))))
                .then(literal("reload").executes(context -> say(context.getSource(), Heat.reload())));
    }

    private LiteralArgumentBuilder<S> lights() {
        return literal("lights")
                .then(literal("status").executes(context -> say(context.getSource(), LampView.statusLines().toArray(String[]::new))))
                .then(literal("reload").executes(context -> say(context.getSource(), Lamps.reload())));
    }

    private LiteralArgumentBuilder<S> fog() {
        return literal("fog")
                .then(literal("status").executes(context -> say(context.getSource(), Fog.statusLines().toArray(String[]::new))))
                .then(literal("reload").executes(context -> say(context.getSource(), Fog.reload())))
                .then(literal("flow").executes(context -> say(context.getSource(), Fog.toggleFlowView())))
                .then(literal("rotors").executes(context -> say(context.getSource(), Fog.toggleRotors())))
                .then(literal("dump").executes(context -> save(context.getSource(), () -> "Saved screenshots/" + Fog.dump()
                        + " (red: how much fog, green: how thick, blue: the ground's height) and the same with -rain (blue: rain falls there, white: snow, sand: it stays dry)")));
    }

    private LiteralArgumentBuilder<S> lod() {
        return literal("lod")
                .then(literal("map")
                        .then(argument("level", IntegerArgumentType.integer(0, 6))
                                .executes(context -> lodMap(context.getSource(), IntegerArgumentType.getInteger(context, "level"), MAP_RADIUS))
                                .then(argument("radius", IntegerArgumentType.integer(0, 32))
                                        .executes(context -> lodMap(context.getSource(), IntegerArgumentType.getInteger(context, "level"),
                                                IntegerArgumentType.getInteger(context, "radius"))))))
                .then(literal("stats").executes(context -> reply(context.getSource(), FarStore.stats())))
                .then(literal("import")
                        .executes(context -> say(context.getSource(), FarStore.startImport(IMPORT_RADIUS)))
                        .then(literal("stop").executes(context -> say(context.getSource(), FarStore.stopImport())))
                        .then(argument("radius", IntegerArgumentType.integer(1, 2048))
                                .executes(context -> say(context.getSource(), FarStore.startImport(IntegerArgumentType.getInteger(context, "radius"))))));
    }

    private LiteralArgumentBuilder<S> far() {
        return literal("far")
                .then(literal("server")
                        .executes(context -> say(context.getSource(), "Server far terrain: " + FarLink.status()))
                        .then(literal("allow").executes(context -> say(context.getSource(), FarLink.choose(true))))
                        .then(literal("deny").executes(context -> say(context.getSource(), FarLink.choose(false)))))
                .then(literal("reset")
                        .executes(context -> askFarReset(context.getSource()))
                        .then(literal("confirm").executes(context -> replyLine(context.getSource(), FarStore.confirmReset()))))
                .then(literal("on").executes(context -> say(context.getSource(), FarTerrain.setFarTerrain(true))))
                .then(literal("off").executes(context -> say(context.getSource(), FarTerrain.setFarTerrain(false))))
                .then(literal("mode")
                        .then(literal("auto").executes(context -> say(context.getSource(), FarTerrain.setFarTerrainMode("auto"))))
                        .then(literal("companion").executes(context -> say(context.getSource(), FarTerrain.setFarTerrainMode("companion"))))
                        .then(literal("off").executes(context -> say(context.getSource(), FarTerrain.setFarTerrainMode("off")))))
                .then(literal("show")
                        .executes(context -> say(context.getSource(), FarTerrain.setDebugView(true, false)))
                        .then(literal("alone").executes(context -> say(context.getSource(), FarTerrain.setDebugView(true, true)))))
                .then(literal("hide").executes(context -> say(context.getSource(), FarTerrain.setDebugView(false, false))))
                .then(literal("mesh")
                        .then(literal("on").executes(context -> say(context.getSource(), FarTerrain.setMeshing(true))))
                        .then(literal("off").executes(context -> say(context.getSource(), FarTerrain.setMeshing(false)))))
                .then(literal("stats").executes(context -> reply(context.getSource(), FarTerrain.terrainStats())))
                .then(literal("meshmap")
                        .then(argument("level", IntegerArgumentType.integer(0, 6))
                                .executes(context -> reply(context.getSource(), FarTerrain.meshMapAroundCamera(IntegerArgumentType.getInteger(context, "level"), MAP_RADIUS)))
                                .then(argument("radius", IntegerArgumentType.integer(0, 32))
                                        .executes(context -> reply(context.getSource(), FarTerrain.meshMapAroundCamera(IntegerArgumentType.getInteger(context, "level"),
                                                IntegerArgumentType.getInteger(context, "radius")))))));
    }

    private LiteralArgumentBuilder<S> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    private <T> RequiredArgumentBuilder<S, T> argument(String name, ArgumentType<T> type) {
        return RequiredArgumentBuilder.argument(name, type);
    }

    private int say(S source, String... lines) {
        for (String line : lines) {
            this.feedback.accept(source, Component.literal(line));
        }
        return 1;
    }

    /** Saves pictures and says where, or why that failed. */
    private int save(S source, Callable<String> dump) {
        String message;
        try {
            message = dump.call();
        } catch (Exception e) {
            message = "Saving failed: " + e;
        }
        return say(source, message);
    }

    /** The far store's map of a level, radius nodes around you, written by its worker; the chat says when it is saved. */
    private int lodMap(S source, int level, int radius) {
        return replyLine(source, FarStore.mapAroundCamera(level, radius));
    }

    /**
     * {@code far reset}: what it would delete, then the confirmation it waits for, with a link that runs it (the reset
     * happens only on {@code far reset confirm}).
     */
    private int askFarReset(S source) {
        CompletableFuture<String> question = FarStore.askReset();
        if (question == null) {
            return say(source, FarStore.resetUnavailable());
        }
        question.whenComplete((line, error) -> Minecraft.getInstance().execute(() -> {
            if (error != null) {
                say(source, "Failed: " + error);
                return;
            }
            say(source, line);
            String confirm = "/shaderscompanion far reset confirm";
            Component link = Component.literal("[reset it]").withStyle(ClientCalls.runs(Style.EMPTY.withColor(ChatFormatting.AQUA), confirm));
            this.feedback.accept(source, Component.literal("Type " + confirm + " within 30 seconds to go ahead. ").append(link));
        }));
        return 1;
    }

    /** Sends a line to the chat once it is ready (on the main thread). */
    private int replyLine(S source, CompletableFuture<String> line) {
        return reply(source, line.thenApply(text -> new String[]{text}));
    }

    /** Sends lines to the chat once the far store's worker has them (on the main thread). */
    private int reply(S source, CompletableFuture<String[]> lines) {
        lines.whenComplete((result, error) -> Minecraft.getInstance().execute(() -> say(source, error != null ? new String[]{"Failed: " + error} : result)));
        return 1;
    }

    /** Turns all of the mod's drawing on or off, now and in the config file; on also starts what stopped after errors again. */
    private int setEnabled(S source, boolean enabled) {
        Config.ENABLED.set(enabled);
        Config.ENABLED.save();
        if (enabled) {
            Feature.turnedOn();
        }
        return say(source, enabled
                ? "Shaders Companion on: the extra views are drawn while the shader pack reads them"
                : "Shaders Companion off: no extra views are drawn, and reflections fall back to the shader pack's own");
    }
}
