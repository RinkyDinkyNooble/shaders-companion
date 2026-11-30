package com.rinkynooble.shaderscompanion.client;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.rinkynooble.shaderscompanion.client.far.FarStore;
import com.rinkynooble.shaderscompanion.client.far.FarTerrain;
import com.rinkynooble.shaderscompanion.client.far.FarViews;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;

/**
 * {@code /shaderscompanion debug} shows the cube faces in a corner, {@code status} prints the state, {@code dump} saves
 * the views as pictures, and {@code on} and {@code off} start and stop all drawing. {@code lod map <level> [radius]}
 * saves a map of the far store's level around you, {@code lod stats} prints its sizes and {@code lod import [radius]}
 * (singleplayer) adds the world's saved chunks within that many chunks of you to it, {@code lod import stop} stops
 * that. {@code far reset} offers to delete this world's far terrain in the current dimension and build it again,
 * {@code far reset confirm} (within 30 seconds) does it. {@code far on} and {@code far off} turn the far terrain on or off with the far store,
 * {@code far mode auto|companion|off} says whose far terrain is drawn (the setting farTerrain); {@code far show} draws it
 * in a debug view where the screen shows sky while the shader pack doesn't draw it itself, {@code far show alone} draws
 * it alone, {@code far hide} stops that; {@code far mesh on|off}, {@code far stats} and {@code far meshmap <level>
 * [radius]} are M2a's checks.
 */
public final class DebugOverlay {
    /** {@code lod import} without a radius: 256 chunks (4,096 blocks) each way. */
    private static final int IMPORT_RADIUS = 256;
    private static boolean visible;

    private DebugOverlay() {
    }

    public static void setVisible(boolean show) {
        visible = show;
    }

    /**
     * The client commands, for either loader's command source: {@code feedback} prints a line in the chat (NeoForge's
     * source sends it as a command's success, Fabric's as its feedback).
     */
    public static <S> void registerCommands(CommandDispatcher<S> dispatcher, BiConsumer<S, Component> feedback) {
        Commands<S> c = new Commands<>(feedback);
        dispatcher.register(c.literal("shaderscompanion")
                .then(c.literal("on").executes(context -> c.setEnabled(context.getSource(), true)))
                .then(c.literal("off").executes(context -> c.setEnabled(context.getSource(), false)))
                .then(c.literal("debug").executes(context -> {
                    visible = !visible;
                    c.send(context.getSource(), "Shaders Companion view " + (visible ? "shown" : "hidden"));
                    return 1;
                }))
                .then(c.literal("status").executes(context -> {
                    for (String line : statusLines()) {
                        c.send(context.getSource(), line);
                    }
                    return 1;
                }))
                .then(c.literal("dump").executes(context -> {
                    String message;
                    try {
                        String prefix = CubeDump.dump();
                        message = prefix == null ? "Nothing drawn yet" : "Saved screenshots/" + prefix + "-preview.png, -albedo.png and -distance.png";
                    } catch (Exception e) {
                        message = "Saving failed: " + e;
                    }
                    String line = message;
                    c.send(context.getSource(), line);
                    return 1;
                }))
                .then(c.literal("lod")
                        .then(c.literal("map")
                                .then(c.argument("level", IntegerArgumentType.integer(0, 6))
                                        .executes(context -> c.lodMap(context.getSource(), IntegerArgumentType.getInteger(context, "level"), 4))
                                        .then(c.argument("radius", IntegerArgumentType.integer(0, 32))
                                                .executes(context -> c.lodMap(context.getSource(), IntegerArgumentType.getInteger(context, "level"),
                                                        IntegerArgumentType.getInteger(context, "radius"))))))
                        .then(c.literal("stats").executes(context -> {
                            c.reply(context.getSource(), FarStore.stats());
                            return 1;
                        }))
                        .then(c.literal("import")
                                .executes(context -> c.say(context.getSource(), FarStore.startImport(IMPORT_RADIUS)))
                                .then(c.literal("stop").executes(context -> c.say(context.getSource(), FarStore.stopImport())))
                                .then(c.argument("radius", IntegerArgumentType.integer(1, 2048))
                                        .executes(context -> c.say(context.getSource(), FarStore.startImport(IntegerArgumentType.getInteger(context, "radius")))))))
                .then(c.literal("far")
                        .then(c.literal("server")
                                .executes(context -> c.say(context.getSource(), "Server far terrain: " + com.rinkynooble.shaderscompanion.client.far.FarLink.status()))
                                .then(c.literal("allow").executes(context -> c.say(context.getSource(), com.rinkynooble.shaderscompanion.client.far.FarLink.choose(true))))
                                .then(c.literal("deny").executes(context -> c.say(context.getSource(), com.rinkynooble.shaderscompanion.client.far.FarLink.choose(false)))))
                        .then(c.literal("reset")
                                .executes(context -> c.askFarReset(context.getSource()))
                                .then(c.literal("confirm").executes(context -> {
                                    c.replyLine(context.getSource(), FarStore.confirmReset());
                                    return 1;
                                })))
                        .then(c.literal("on").executes(context -> c.say(context.getSource(), FarTerrain.setFarTerrain(true))))
                        .then(c.literal("off").executes(context -> c.say(context.getSource(), FarTerrain.setFarTerrain(false))))
                        .then(c.literal("mode")
                                .then(c.literal("auto").executes(context -> c.say(context.getSource(), FarTerrain.setFarTerrainMode("auto"))))
                                .then(c.literal("companion").executes(context -> c.say(context.getSource(), FarTerrain.setFarTerrainMode("companion"))))
                                .then(c.literal("off").executes(context -> c.say(context.getSource(), FarTerrain.setFarTerrainMode("off")))))
                        .then(c.literal("show")
                                .executes(context -> c.say(context.getSource(), FarTerrain.setDebugView(true, false)))
                                .then(c.literal("alone").executes(context -> c.say(context.getSource(), FarTerrain.setDebugView(true, true)))))
                        .then(c.literal("hide").executes(context -> c.say(context.getSource(), FarTerrain.setDebugView(false, false))))
                        .then(c.literal("mesh")
                                .then(c.literal("on").executes(context -> c.say(context.getSource(), FarTerrain.setMeshing(true))))
                                .then(c.literal("off").executes(context -> c.say(context.getSource(), FarTerrain.setMeshing(false)))))
                        .then(c.literal("stats").executes(context -> {
                            c.reply(context.getSource(), FarTerrain.terrainStats());
                            return 1;
                        }))
                        .then(c.literal("meshmap")
                                .then(c.argument("level", IntegerArgumentType.integer(0, 6))
                                        .executes(context -> {
                                            c.reply(context.getSource(), FarTerrain.meshMapAroundCamera(IntegerArgumentType.getInteger(context, "level"), 4));
                                            return 1;
                                        })
                                        .then(c.argument("radius", IntegerArgumentType.integer(0, 32))
                                                .executes(context -> {
                                                    c.reply(context.getSource(), FarTerrain.meshMapAroundCamera(IntegerArgumentType.getInteger(context, "level"),
                                                            IntegerArgumentType.getInteger(context, "radius")));
                                                    return 1;
                                                }))))));
    }

    /** Brigadier builders and chat replies for one loader's command source. */
    private record Commands<S>(BiConsumer<S, Component> feedback) {
    LiteralArgumentBuilder<S> literal(String name) {
        return LiteralArgumentBuilder.literal(name);
    }

    <T> RequiredArgumentBuilder<S, T> argument(String name, ArgumentType<T> type) {
        return RequiredArgumentBuilder.argument(name, type);
    }

    void send(S source, String line) {
        feedback.accept(source, Component.literal(line));
    }

    /** The far store's map of a level, radius nodes around you, written by its worker; the chat says when it is saved. */
    int lodMap(S source, int level, int radius) {
        reply(source, FarStore.mapAroundCamera(level, radius).thenApply(line -> new String[]{line}));
        return 1;
    }

    int say(S source, String line) {
        send(source, line);
        return 1;
    }

    /**
     * {@code far reset}: what it would delete, then the confirmation it waits for, with a link that runs it (the reset
     * happens only on {@code far reset confirm}).
     */
    int askFarReset(S source) {
        CompletableFuture<String> question = FarStore.askReset();
        if (question == null) {
            return say(source, FarStore.resetUnavailable());
        }
        question.whenComplete((line, error) -> Minecraft.getInstance().execute(() -> {
            if (error != null) {
                send(source, "Failed: " + error);
                return;
            }
            send(source, line);
            String confirm = "/shaderscompanion far reset confirm";
            Component link = Component.literal("[reset it]").withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)
                    .withClickEvent(new ClickEvent.RunCommand(confirm))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal(confirm))));
            feedback.accept(source, Component.literal("Type " + confirm + " within 30 seconds to go ahead. ").append(link));
        }));
        return 1;
    }

    /** Sends a line to the chat once it is ready (on the main thread). */
    void replyLine(S source, CompletableFuture<String> line) {
        reply(source, line.thenApply(text -> new String[]{text}));
    }

    /** Sends lines to the chat once the far store's worker has them (on the main thread). */
    void reply(S source, CompletableFuture<String[]> lines) {
        lines.whenComplete((result, error) -> Minecraft.getInstance().execute(() -> {
            for (String line : error != null ? new String[]{"Failed: " + error} : result) {
                send(source, line);
            }
        }));
    }

    /** Turns all of the mod's drawing on or off, now and in the config file. */
    int setEnabled(S source, boolean enabled) {
        Config.ENABLED.set(enabled);
        Config.ENABLED.save();
        send(source, enabled
                ? "Shaders Companion on: the extra views are drawn while the shader pack reads them"
                : "Shaders Companion off: no extra views are drawn, and reflections fall back to the shader pack's own");
        return 1;
    }
    }

    public static String[] statusLines() {
        String gpu = GpuTimer.nanos < 0 ? "n/a" : String.format("%.2f ms", GpuTimer.nanos / 1.0e6);
        return new String[]{
                "Shaders Companion: " + (!Backend.openGl() ? "off: " + Backend.why()
                        : CubeView.hookCalled ? CubeView.status : "frame hook not running (another mod may block it)"),
                String.format("Faces %d px, %d per frame; CPU %.2f ms (entities %.2f, mirror view %.2f + plane search %.2f), GPU %s", CubeView.faceSize,
                        Config.FACES_PER_FRAME.get(), CubeView.cpuNanos / 1.0e6, (CubeView.playerNanos + CubeView.collectNanos) / 1.0e6, CubeView.mirrorNanos / 1.0e6,
                        MirrorView.cpuNanos / 1.0e6, gpu),
                String.format("Last frame: %d sections, %d draws, %d quads, %d queued to build",
                        ViewRenderer.sectionsDrawn, ViewRenderer.drawCalls, ViewRenderer.quadsDrawn, CubeView.sectionsQueued),
                String.format("Entities: %d, block entities: %d (%d kept from earlier frames; %s); far terrain in the views: %s", CubeView.entitiesDrawn,
                        CubeView.blockEntitiesDrawn, CubeView.entitiesReused, CubeView.entityMemory(),
                        FarViews.drewThisFrame() ? "drawn, out to " + FarViews.range() + " blocks (Far terrain line)"
                                : !Config.FAR_TERRAIN_IN_VIEWS.get() ? "turned off in the config (farTerrainInViews)" : "not drawn (see the Far terrain line)"),
                String.format("Mirror view: %s%s", MirrorView.status, MirrorView.active() && CubeView.mirrorPlayerDrawn ? ", your player in it" : ""),
                "Rain cover: " + RainCover.status,
                "Lattice: " + Lattice.status,
                "Materials: " + Materials.status,
                "Light leak fix: " + LightLeaks.status(),
                "Closed doors: " + DoorLight.status(),
                "Far store: " + FarStore.status(),
                "Far terrain: " + FarTerrain.terrainStatus(),
                "Server far terrain: " + com.rinkynooble.shaderscompanion.client.far.FarLink.status(),
                "Bundled shader pack: " + BundledPack.status
                        + (Gl.mismatches == 0 ? "" : "; GL state out of step with Minecraft's record " + Gl.mismatches + " times (see the log)")
        };
    }

    /**
     * The debug view, drawn over the game's HUD (NeoForge's GUI layer, Fabric's HUD callback; since 26.1 the GUI is
     * extracted first and drawn later). Off OpenGL only its status lines (the textures need GL).
     */
    public static void render(GuiGraphicsExtractor graphics, DeltaTracker deltaTracker) {
        if (!visible) {
            return;
        }
        boolean gl = Backend.openGl();
        Minecraft mc = Minecraft.getInstance();
        int screenWidth = graphics.guiWidth();
        int screenHeight = graphics.guiHeight();
        Font font = mc.font;
        int textureWidth = CubeTextures.PREVIEW.width();
        int textureHeight = CubeTextures.PREVIEW.height();
        int face = Math.max(32, Math.min(screenWidth / 7, screenHeight / 5));
        int x0 = 4;
        int y0 = 4;
        graphics.fill(x0 - 2, y0 - 2, x0 + face * 3 + 2, y0 + face * 2 + 2, 0xC0101010);
        if (gl && textureWidth > 0 && OverlayTexture.CUBE_PREVIEW.copyFrom(CubeTextures.PREVIEW)) {
            // GL textures start at the bottom row, the GUI at the top, so the image is drawn flipped.
            graphics.blit(OverlayTexture.CUBE_PREVIEW.id, x0, y0, x0 + face * 3, y0 + face * 2, 0.0F, 1.0F, 1.0F, 0.0F);
        }
        for (int i = 0; i < 6; i++) {
            int column = i % 3;
            int row = 1 - i / 3;
            graphics.text(font, CubeView.FACE_NAMES[i], x0 + column * face + 3, y0 + row * face + 3, 0xFFFFFF00, true);
        }
        int mirrorWidth = CubeTextures.MIRROR_ALBEDO.width();
        int mirrorHeight = CubeTextures.MIRROR_ALBEDO.height();
        if (gl && MirrorView.active() && mirrorWidth > 1 && OverlayTexture.MIRROR.copyFrom(CubeTextures.MIRROR_ALBEDO)) {
            int w = face * 3 / 2;
            int h = Math.max(1, w * mirrorHeight / mirrorWidth);
            int x1 = x0 + face * 3 + 8;
            graphics.fill(x1 - 2, y0 - 2, x1 + w + 2, y0 + h + 2, 0xC0101010);
            graphics.blit(OverlayTexture.MIRROR.id, x1, y0, x1 + w, y0 + h, 0.0F, 1.0F, 1.0F, 0.0F);
            graphics.text(font, "mirror", x1 + 3, y0 + 3, 0xFFFFFF00, true);
        }
        int y = y0 + face * 2 + 6;
        for (String line : statusLines()) {
            graphics.text(font, line, x0, y, 0xFFFFFFFF, true);
            y += font.lineHeight + 1;
        }
    }
}
