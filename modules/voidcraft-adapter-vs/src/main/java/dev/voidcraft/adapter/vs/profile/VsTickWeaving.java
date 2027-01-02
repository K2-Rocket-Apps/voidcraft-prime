package dev.voidcraft.adapter.vs.profile;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Puts the tick overlay's marks into a game class after Valkyrien Skies 2's mixins are in it: a call to
 * {@link VsServerWork#engineEnter} right before each call to one of the engine's named hooks and one to
 * {@link VsServerWork#engineLeave} right after it, and, in the one method that calls an edge hook,
 * {@link VsServerWork#tickOpened} before its first instruction and {@link VsServerWork#tickClosed} before each of its
 * returns. It does not matter in which order the mixins were applied: the marks go round the calls wherever they are.
 *
 * <p>A hook is a method another mixin merged into the class: Mixin marks it {@code @MixinMerged} with the mixin's
 * name, and the handler's own name ends in the mixin method's. Every place is found before anything is changed, and a
 * class in which no hook is found, or whose edge hooks are in two methods, is left exactly as it was: the engine's time
 * is then Minecraft's.
 */
public final class VsTickWeaving {

    /** The engine's mixin on {@code MinecraftServer}: {@code preTick}, {@code preConnectionTick}, {@code postTick}. */
    public static final String SERVER_MIXIN = "org.valkyrienskies.mod.mixin.server.MixinMinecraftServer";
    /** The engine's mixin on {@code ServerLevel}: {@code postTick}, at the tail of the level's tick. */
    public static final String LEVEL_MIXIN = "org.valkyrienskies.mod.mixin.server.world.MixinServerLevel";
    /** Fabric's fork puts the mod's id in a handler's name. */
    private static final String MOD_IN_NAME = "$valkyrienskies$";
    private static final String MERGED = "Lorg/spongepowered/asm/mixin/transformer/meta/MixinMerged;";
    private static final String HOOKS = VsServerWork.class.getName().replace('.', '/');

    private VsTickWeaving() {
    }

    /**
     * What was woven into one class.
     *
     * @param calls the engine's hook calls now marked, each as {@code method>handler}
     * @param edged the method given the tick's edges, or empty
     * @param order every handler call and mark in the edged method, in order, for the contract test
     * @param problem why nothing was woven, or empty
     */
    public record Woven(List<String> calls, String edged, List<String> order, String problem) {
        public Woven {
            calls = List.copyOf(calls);
            order = List.copyOf(order);
        }
    }

    /**
     * @param target the class, with the engine's mixins already applied
     * @param mixin the engine's mixin whose hooks are marked
     * @param hooks the names of that mixin's methods to mark
     * @param edges those of {@code hooks} whose method is the server's whole tick; empty for none
     * @return what was done
     */
    public static Woven weave(ClassNode target, String mixin, Set<String> hooks, Set<String> edges) {
        var found = new ArrayList<Site>();
        var names = new ArrayList<String>();
        MethodNode edged = null;
        for (MethodNode method : target.methods) {
            for (AbstractInsnNode insn : method.instructions) {
                if (!(insn instanceof MethodInsnNode call) || !call.owner.equals(target.name)) {
                    continue;
                }
                String hook = hookOf(target, call, mixin, hooks);
                if (hook == null) {
                    continue;
                }
                found.add(new Site(method, call));
                names.add(method.name + ">" + call.name);
                if (edges.contains(hook)) {
                    if (edged != null && edged != method) {
                        return new Woven(List.of(), "", List.of(), "edge hooks in both " + edged.name + " and "
                                + method.name);
                    }
                    edged = method;
                }
            }
        }
        if (found.isEmpty()) {
            return new Woven(List.of(), "", List.of(), "no call to " + mixin + " " + hooks + " in " + target.name);
        }
        for (Site site : found) {
            site.method.instructions.insertBefore(site.call, mark("engineEnter"));
            site.method.instructions.insert(site.call, mark("engineLeave"));
        }
        if (edged != null) {
            var returns = new ArrayList<AbstractInsnNode>();
            for (AbstractInsnNode insn : edged.instructions) {
                if (insn.getOpcode() >= Opcodes.IRETURN && insn.getOpcode() <= Opcodes.RETURN) {
                    returns.add(insn);
                }
            }
            for (AbstractInsnNode exit : returns) {
                edged.instructions.insertBefore(exit, mark("tickClosed"));
            }
            // Before the first instruction, label included: a jump back to it does not open the tick again.
            edged.instructions.insert(mark("tickOpened"));
        }
        return new Woven(names, edged == null ? "" : edged.name, edged == null ? List.of() : order(edged), "");
    }

    private record Site(MethodNode method, MethodInsnNode call) { }

    /** The hook this call reaches, or null when it is not one of the engine's named hooks. */
    private static String hookOf(ClassNode target, MethodInsnNode call, String mixin, Set<String> hooks) {
        for (MethodNode method : target.methods) {
            if (!method.name.equals(call.name) || !method.desc.equals(call.desc)) {
                continue;
            }
            String from = mergedFrom(method);
            for (String hook : hooks) {
                if (method.name.endsWith("$" + hook) && method.name.startsWith("handler$")
                        && (mixin.equals(from) || from == null && method.name.contains(MOD_IN_NAME))) {
                    return hook;
                }
            }
        }
        return null;
    }

    /** The mixin that merged this method into its class, or null when Mixin did not say. */
    private static String mergedFrom(MethodNode method) {
        for (List<AnnotationNode> annotations : List.of(nullToEmpty(method.visibleAnnotations),
                nullToEmpty(method.invisibleAnnotations))) {
            for (AnnotationNode annotation : annotations) {
                if (MERGED.equals(annotation.desc) && annotation.values != null) {
                    for (int i = 0; i + 1 < annotation.values.size(); i += 2) {
                        if ("mixin".equals(annotation.values.get(i))) {
                            return String.valueOf(annotation.values.get(i + 1));
                        }
                    }
                }
            }
        }
        return null;
    }

    private static List<AnnotationNode> nullToEmpty(List<AnnotationNode> annotations) {
        return annotations == null ? List.of() : annotations;
    }

    private static InsnList mark(String name) {
        var list = new InsnList();
        list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, name, "()V", false));
        return list;
    }

    /** Every mark, handler call and return in the method, in order. */
    private static List<String> order(MethodNode method) {
        var out = new ArrayList<String>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode call && (call.owner.equals(HOOKS) || call.name.startsWith("handler$"))) {
                out.add(call.name);
            } else if (insn instanceof InsnNode && insn.getOpcode() >= Opcodes.IRETURN
                    && insn.getOpcode() <= Opcodes.RETURN) {
                out.add("return");
            }
        }
        return out;
    }
}
