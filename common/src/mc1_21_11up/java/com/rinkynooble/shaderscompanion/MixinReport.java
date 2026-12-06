package com.rinkynooble.shaderscompanion;

import java.util.ArrayList;
import java.util.List;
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
 */
public final class MixinReport {
    private record Pending(String target, ClassNode targetClass, String mixin, List<String> handlers, Thread thread, long added) {
    }

    private static final long SETTLED_NANOS = 1_000_000_000L;
    private static final List<Pending> pending = new ArrayList<>();
    private static volatile boolean anyPending;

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

    public static synchronized void log(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
        // The classes this thread patched before this one are complete now
        long now = System.nanoTime();
        pending.removeIf(entry -> {
            if (entry.targetClass() != targetClass && (entry.thread() == Thread.currentThread() || now - entry.added() > SETTLED_NANOS)) {
                report(entry);
                return true;
            }
            return false;
        });
        String mixin = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        String target = targetClassName.substring(targetClassName.lastIndexOf('.') + 1);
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
        if (missing.isEmpty()) {
            ShadersCompanion.LOGGER.info("Patched {}: {} of {} changes applied ({}).", target, applied, handlers.size(), mixin);
        } else {
            ShadersCompanion.LOGGER.warn("Patched {}: {} of {} changes applied ({}; not applied: {}).", target, applied, handlers.size(), mixin, missing);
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
