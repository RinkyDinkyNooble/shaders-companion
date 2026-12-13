package com.rinkynooble.shaderscompanion.verify;

import static com.rinkynooble.shaderscompanion.verify.SceneSteps.command;
import static com.rinkynooble.shaderscompanion.verify.SceneSteps.then;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.Config;
import net.minecraft.client.Minecraft;

/**
 * -PdevScene=eyes (with -PdevEyes: Flerovium and Entity Texture Features; a resource pack with
 * {@code _e.png} textures, the user's Tissou's Zombie Pack, in run/resourcepacks and run/options.txt): a closed dark room
 * with rows of still zombies facing the camera, the first row close. Shots "shaderscompanion-eyes-&lt;-PdevTag&gt;-&lt;shaders or
 * vanilla&gt;-&lt;off or on&gt;&lt;round&gt;.png" with emissiveTextures off (Flerovium alone: no eyes glow) and on (they must), with the
 * shader pack and without, and the frame's time for each.
 */
final class EyesScene {
    private static final int FLOOR = 150;
    /** Zombies: rows of 12, {@code -PdevEyesRows} (6). */
    private static final int ROWS = Integer.getInteger("shaderscompanion.devEyesRows", 6);

    /** Off and on in turn, with the shader pack and again without: {@code -PdevEyesRounds} (6). */
    private static final int ROUNDS = Integer.getInteger("shaderscompanion.devEyesRounds", 6);

    private EyesScene() {
    }

    private static void shot(String name) {
        SceneSteps.shot("eyes", name);
        ShadersCompanion.LOGGER.info("Shaders Companion dev run, eyes {}: {}", name, DevRun.frameTiming());
    }

    static void start(Minecraft mc) {
        mc.options.hideGui = true;
        int x = (int) Math.floor(mc.player.getX());
        int z = (int) Math.floor(mc.player.getZ());
        for (String text : new String[]{"gamerule doDaylightCycle false", "gamerule doMobSpawning false", "gamerule doMobLoot false", "weather clear", "time set 18000", "difficulty normal"}) {
            command(text);
        }
        command("fill %d %d %d %d %d %d minecraft:stone hollow", x - 10, FLOOR - 1, z - 4, x + 10, FLOOR + 6, z + 24);
        command("setblock %d %d %d minecraft:lantern", x, FLOOR + 4, z + 4);
        then(20, () -> command("tp @s %.2f %d %.2f 0 8", x + 0.5, FLOOR, z + 0.5));
        then(20, () -> {
            String[] kinds = {"zombie", "zombie", "husk", "zombie", "drowned", "zombie"};
            for (int row = 0; row < ROWS; row++) {
                for (int i = 0; i < 12; i++) {
                    command("summon minecraft:%s %.2f %d %.2f {NoAI:1b,Silent:1b,PersistenceRequired:1b,IsBaby:0b,Rotation:[180f,0f]}", kinds[(row + i) % kinds.length],
                            x + 0.5 + (i - 5.5) * 1.1, FLOOR, z + 4.5 + row * 2);
                }
            }
        });
        for (boolean shaders : new boolean[]{true, false}) {
            then(60, () -> DevRun.setShaders(Minecraft.getInstance(), shaders));
            then(100, () -> { });
            for (int round = 0; round < ROUNDS; round++) {
                boolean on = round % 2 == 1;
                String name = (shaders ? "shaders" : "vanilla") + (on ? "-on" : "-off") + round / 2;
                then(5, () -> Config.EMISSIVE_TEXTURES.set(on));
                then(100, () -> shot(name));
            }
        }
        // Oculus keeps the setting for the next run
        then(5, () -> DevRun.setShaders(Minecraft.getInstance(), true));
        ShadersCompanion.LOGGER.info("Shaders Companion dev run: built the eyes scene, {} zombies", ROWS * 12);
    }

    /** A tick of the scene; true when it is done. */
    static boolean tick(Minecraft mc) {
        if (mc.player == null) {
            return false;
        }
        mc.player.setDeltaMovement(0.0, 0.0, 0.0);
        return SceneSteps.run();
    }
}
