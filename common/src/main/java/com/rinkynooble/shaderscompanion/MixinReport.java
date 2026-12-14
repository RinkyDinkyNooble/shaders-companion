package com.rinkynooble.shaderscompanion;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * The one log line per applied mixin ("Patched GameRenderer: 1 of 1 changes applied."): how many of the mixin's
 * injectors found their target. The mixins don't require their targets (a missing one must not stop the game), so a
 * Minecraft, Iris or Sodium update that moves a target shows here as a count below the total rather than as a crash.
 * An injector counts as applied when the patched class calls its handler. Accessor mixins have no injectors and log
 * nothing. Called by the mixin plugins after each mixin is applied (kept outside the mixin packages, which Mixin
 * doesn't let other classes load from). MixinExtras applies some of its injectors (WrapOperation among them) only once
 * every mixin of the class is in, after the plugins hear of it: a class is therefore checked once the same thread
 * patches another class, or a second later ({@link #flush}, from the client and server ticks), when its class node is
 * final.
 * <p>
 * The status command's line ({@link #status}) adds what the log can't show: the mixins a plugin let apply
 * ({@link #expect}) that were never applied, because their target class wasn't loaded yet or an update removed it
 * (Mixin itself only warns once, at launch, for a target it can't find), and the changes not applied so far.
 */
public final class MixinReport {
    private record Pending(String target, ClassNode targetClass, String mixin, List<String> handlers, Thread thread, long added) {
    }

    private static final long SETTLED_NANOS = 1_000_000_000L;
    private static final List<Pending> pending = new ArrayList<>();
    private static volatile boolean anyPending;
    /** Per mixin and target ("Mixin into Target", simple names): whether it was applied. */
    private static final Map<String, Boolean> mixins = new LinkedHashMap<>();
    /** Changes that found no target ("Target.handler (Mixin)"), and the count of those that did. */
    private static final List<String> notApplied = new ArrayList<>();
    private static int changesApplied;

    private static final Set<String> INJECTORS = Set.of(
            "Lorg/spongepowered/asm/mixin/injection/Inject;",
            "Lorg/spongepowered/asm/mixin/injection/Redirect;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArg;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;",
            "Lcom/llamalad7/mixinextras/injector/wrapoperation/WrapOperation;",
            "Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;",
            "Lcom/llamalad7/mixinextras/injector/ModifyReturnValue;",
            "Lcom/llamalad7/mixinextras/injector/ModifyExpressionValue;",
            "Lcom/llamalad7/mixinextras/injector/ModifyReceiver;",
            "Lcom/llamalad7/mixinextras/injector/WrapWithCondition;",
            // MixinExtras puts this in place of the injector's own annotation on a handler with sugar (@Local and the like)
            "Lcom/llamalad7/mixinextras/sugar/impl/SugarWrapper;");

    private MixinReport() {
    }

    /** A mixin plugin lets this mixin apply to this class (it is reported as not applied until it is). */
    public static synchronized void expect(String targetClassName, String mixinClassName) {
        mixins.putIfAbsent(key(mixinClassName, targetClassName), Boolean.FALSE);
    }

    /**
     * A mixin and its target by their simple names. Mixin names a target given as text with slashes before it applies the
     * mixin (as the refmap has it) and with dots after.
     */
    static String key(String mixinClassName, String targetClassName) {
        return simpleName(mixinClassName) + " into " + simpleName(targetClassName);
    }

    private static String simpleName(String className) {
        return className.substring(Math.max(className.lastIndexOf('.'), className.lastIndexOf('/')) + 1);
    }

    public static synchronized void log(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        mixins.put(key(mixinClassName, targetClassName), Boolean.TRUE);
        // The classes this thread patched before this one are complete now
        long now = System.nanoTime();
        pending.removeIf(entry -> {
            if (entry.targetClass() != targetClass && (entry.thread() == Thread.currentThread() || now - entry.added() > SETTLED_NANOS)) {
                report(entry);
                return true;
            }
            return false;
        });
        String mixin = simpleName(mixinClassName);
        String target = simpleName(targetClassName);
        List<String> handlers = new ArrayList<>();
        try {
            for (MethodNode method : mixinInfo.getClassNode(0).methods) {
                if (isInjector(method)) {
                    handlers.add(method.name);
                }
            }
        } catch (RuntimeException e) {
            ShadersCompanion.LOGGER.info("Shaders Companion: applied {} to {}", mixin, targetClassName);
            return;
        }
        if (handlers.isEmpty()) {
            return;
        }
        pending.add(new Pending(target, targetClass, mixin, handlers, Thread.currentThread(), System.nanoTime()));
        anyPending = true;
    }

    /** Reports the classes patched more than a second ago and not reported yet (client and server ticks; cheap when there are none). */
    public static void flush() {
        if (!anyPending) {
            return;
        }
        synchronized (MixinReport.class) {
            long now = System.nanoTime();
            pending.removeIf(entry -> {
                if (now - entry.added() > SETTLED_NANOS) {
                    report(entry);
                    return true;
                }
                return false;
            });
            anyPending = !pending.isEmpty();
        }
    }

    private static void report(Pending entry) {
        String target = entry.target();
        String mixin = entry.mixin();
        List<String> handlers = entry.handlers();
        ClassNode targetClass = entry.targetClass();
        int applied = 0;
        List<String> missing = new ArrayList<>();
        for (String handler : handlers) {
            if (called(targetClass, handler)) {
                applied++;
            } else {
                missing.add(handler);
            }
        }
        changesApplied += applied;
        for (String handler : missing) {
            notApplied.add(target + "." + handler + " (" + mixin + ")");
        }
        if (missing.isEmpty()) {
            ShadersCompanion.LOGGER.info("Patched {}: {} of {} changes applied ({}).", target, applied, handlers.size(), mixin);
        } else {
            ShadersCompanion.LOGGER.warn("Patched {}: {} of {} changes applied ({}; not applied: {}).", target, applied, handlers.size(), mixin, missing);
        }
    }

    /**
     * The status command's line: how many mixins are applied, then the ones not applied (yet) and the changes that
     * found no target, if any (main thread; reports the classes that have settled first).
     */
    public static String status() {
        flush();
        synchronized (MixinReport.class) {
            List<String> waiting = new ArrayList<>();
            int applied = 0;
            for (Map.Entry<String, Boolean> entry : mixins.entrySet()) {
                if (entry.getValue()) {
                    applied++;
                } else {
                    waiting.add(entry.getKey());
                }
            }
            StringBuilder line = new StringBuilder(String.format("%d of %d mixins applied (%d changes)", applied, mixins.size(), changesApplied));
            if (!waiting.isEmpty()) {
                line.append("; not applied (their class isn't loaded yet, or an update moved it): ").append(String.join(", ", waiting));
            }
            if (!notApplied.isEmpty()) {
                line.append("; changes that found no target (see the log): ").append(String.join(", ", notApplied));
            }
            return line.toString();
        }
    }

    private static boolean isInjector(MethodNode method) {
        for (List<AnnotationNode> annotations : new List[]{method.visibleAnnotations, method.invisibleAnnotations}) {
            if (annotations != null) {
                for (AnnotationNode annotation : annotations) {
                    if (INJECTORS.contains(annotation.desc)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Whether a method of the patched class calls the handler (merged under its own name, or Mixin's prefixed one). */
    private static boolean called(ClassNode targetClass, String handler) {
        String suffix = "$" + handler;
        for (MethodNode method : targetClass.methods) {
            if (method.instructions == null) {
                continue;
            }
            for (AbstractInsnNode insn : method.instructions) {
                if (insn instanceof MethodInsnNode call && call.owner.equals(targetClass.name) && !call.name.equals(method.name)
                        && (call.name.equals(handler) || call.name.endsWith(suffix))) {
                    return true;
                }
            }
        }
        return false;
    }
}
