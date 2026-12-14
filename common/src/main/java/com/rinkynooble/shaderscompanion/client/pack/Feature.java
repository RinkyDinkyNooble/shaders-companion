package com.rinkynooble.shaderscompanion.client.pack;

import com.rinkynooble.shaderscompanion.ShadersCompanion;
import com.rinkynooble.shaderscompanion.client.settings.Config;
import com.rinkynooble.shaderscompanion.config.ConfigSpec;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Minecraft;

/**
 * One thing the mod draws or keeps for shader packs, and what all of them have in common: when it runs, whether the pack
 * may read it, and what happens when it fails. A feature makes one of these, gives each frame's work to {@link #frame}
 * (work outside the frame, or with conditions of its own, to {@link #run}) and calls {@link #link} when it marks its
 * textures as usable.
 * <p>
 * Its {@code unlink} is the way back: it marks the textures as unusable, so the pack does without them, and lets go of
 * the world and of the memory the feature can make again. It runs when the feature is off or nobody reads it, when its
 * work throws, and for every feature when the client's world unloads, so it must do no harm when there is nothing to undo
 * or when the work stopped half way.
 * <p>
 * Work that throws stops only its own feature: the error is logged, the player is told once, and it is tried again
 * ({@link Retry}), at once in a new world, with a newly loaded shader pack, or on {@code /shaderscompanion on}.
 * Render thread only.
 */
public final class Feature {
    /** Work that may throw. */
    @FunctionalInterface
    public interface Work {
        void run() throws Exception;
    }

    /** Shows the player a line in the chat (set at the client's start; the tests have their own). */
    public static Consumer<String> chat = line -> {
    };
    /** The shader pack in use, a new object each time one is loaded (the tests have their own). */
    static Supplier<Object> pack = () -> Iris.getCurrentPack().orElse(null);

    /** Why no feature runs now, or null (the tests have their own): no world, the mod turned off, no shader pack. */
    public static Supplier<String> offForAll = () -> Minecraft.getInstance().level == null ? "no world loaded"
            : !Config.ENABLED.get() ? "turned off (/shaderscompanion on, or enabled in the config)"
            : !IrisApi.getInstance().isShaderPackInUse() ? "no shader pack in use" : null;

    /** Features can be made on a chunk build thread, which is the first to ask some of them something. */
    private static final List<Feature> ALL = new CopyOnWriteArrayList<>();

    private final String name;
    private final ConfigSpec.BooleanValue setting;
    private final TextureDemand demand;
    private final Runnable unlink;
    private final Retry retry = new Retry();
    private boolean linked;
    /** An unlink threw: the pack may still find the textures marked as usable. */
    private boolean unlinkFailed;
    private String off = "not started";
    private String error;
    /** The shader pack in use at the last error: another one, or the same loaded again with other options, may do better. */
    private Object failedWith;
    private boolean told;

    /**
     * A feature that runs while its setting is on (null: no setting of its own) and the shader pack reads its textures.
     *
     * @param name what the player knows it as, for the chat and the log
     */
    public Feature(String name, ConfigSpec.BooleanValue setting, TextureDemand demand, Runnable unlink) {
        this.name = name;
        this.setting = setting;
        this.demand = demand;
        this.unlink = unlink;
        ALL.add(this);
    }

    /** A feature that decides itself when it runs, with {@link #run} and {@link #stop}. */
    public Feature(String name, Runnable unlink) {
        this(name, null, null, unlink);
    }

    /** Does a frame's work, or unlinks the feature while it has none to do. Whether the work was done. */
    public boolean frame(Work work) {
        String why = offForAll.get();
        if (why == null && this.setting != null && !this.setting.get()) {
            why = "turned off in the config (" + this.setting.name() + ")";
        }
        if (why != null) {
            this.demand.reset();
        } else if (!this.demand.update()) {
            why = "the shader pack doesn't read it";
        }
        if (why != null) {
            this.stop(why);
            return false;
        }
        return this.run(work);
    }

    /** Does the work unless the feature waits after an error. Whether the work was done. */
    public boolean run(Work work) {
        if (this.failing()) {
            this.unlinkIfNeeded();
            return false;
        }
        try {
            work.run();
            return true;
        } catch (Throwable t) {
            this.fail(t);
            return false;
        }
    }

    /** Whether the feature waits after an error, or gave up. */
    public boolean failing() {
        if (this.failedWith != null && this.failedWith != pack.get()) {
            this.failedWith = null;
            this.retry.hurry();
        }
        return !this.retry.due(System.nanoTime());
    }

    /** The feature has nothing to do now, and why (for the status line): unlinks it. */
    public void stop(String why) {
        this.off = why;
        this.unlinkIfNeeded();
    }

    /** The feature's textures are marked as usable from here on. */
    public void link() {
        this.linked = true;
    }

    /** Whether the pack may read the feature's textures. */
    public boolean linked() {
        return this.linked;
    }

    /** The feature's work failed: {@link #run} calls this; a feature's worker thread has the render thread call it. */
    public void fail(Throwable t) {
        long now = System.nanoTime();
        this.retry.failed(now);
        boolean again = t.toString().equals(this.error);
        this.error = t.toString();
        this.failedWith = pack.get();
        if (again) {
            ShadersCompanion.LOGGER.error("Shaders Companion: {} {}", this.name, this.off());
        } else {
            ShadersCompanion.LOGGER.error("Shaders Companion: {} {}", this.name, this.off(), t);
        }
        this.unlink();
        if (!this.told) {
            this.told = true;
            chat.accept("Shaders Companion: " + this.name + " stopped after an error, and the shader pack does without it for now. It is tried again by itself a few times;"
                    + " /shaderscompanion on tries at once. The error is in logs/latest.log.");
        }
    }

    /** Why the feature isn't there, for the status line; null while it is. */
    public String off() {
        long now = System.nanoTime();
        if (this.retry.gaveUp()) {
            return "stopped after " + Retry.TRIES + " errors, the last: " + this.error + " (/shaderscompanion on tries again)";
        }
        if (!this.retry.due(now)) {
            return "stopped after an error: " + this.error + " (tried again in " + this.retry.secondsLeft(now) + " s)";
        }
        return this.linked ? null : this.off;
    }

    private void unlinkIfNeeded() {
        if (this.linked || this.unlinkFailed) {
            this.unlink();
        }
    }

    private void unlink() {
        this.linked = false;
        try {
            this.unlink.run();
            this.unlinkFailed = false;
        } catch (Throwable t) {
            // Tried again next frame
            if (!this.unlinkFailed) {
                this.unlinkFailed = true;
                ShadersCompanion.LOGGER.error("Shaders Companion: taking back {} failed", this.name, t);
            }
        }
    }

    /** The client's world unloads: every feature lets it go, and one that waits after an error runs in the next world. */
    public static void worldUnloaded() {
        for (Feature feature : ALL) {
            feature.off = "no world loaded";
            feature.unlink();
            feature.retry.hurry();
        }
    }

    /** {@code /shaderscompanion on}: every feature that failed starts over, and says so again if it fails again. */
    public static void turnedOn() {
        for (Feature feature : ALL) {
            feature.startOver();
        }
    }

    /** The player turns this feature on: as if it had never failed. */
    public void startOver() {
        this.retry.startOver();
        this.error = null;
        this.told = false;
    }
}
