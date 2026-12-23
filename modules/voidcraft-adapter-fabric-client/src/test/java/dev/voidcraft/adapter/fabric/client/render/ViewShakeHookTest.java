package dev.voidcraft.adapter.fabric.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Every shake of the view (the flak cannon's, a crash's, a ship's that goes to warp near by, the warp's aboard) goes
 * through one hook in the game's own hurt tilt, {@code GameRenderer.bobHurt}. That method gives up early for a player
 * who is not being hurt, so where in it the hook stands decides whether anybody ever feels a shake.
 */
class ViewShakeHookTest {

    private static final String MIXIN = "/dev/voidcraft/adapter/fabric/client/mixin/GameRendererFlakKickMixin.class";
    private static final String GAME = "/net/minecraft/client/renderer/GameRenderer.class";

    @Test
    @DisplayName("the view is shaken once a frame whichever way the game leaves its hurt tilt")
    void hurtOrNot() throws IOException {
        MethodNode tilt = read(GAME).methods.stream().filter(method -> method.name.equals("bobHurt")).findFirst()
                .orElseThrow();
        Set<AbstractInsnNode> hooks = hooks(tilt, where());
        assertEquals(Set.of(1), timesPassed(tilt, hooks),
                "how often each way through bobHurt passes the hook at " + where() + "; 0 is a player who is not hurt");
    }

    /** The place the mixin asks for. */
    private static String where() throws IOException {
        for (MethodNode method : read(MIXIN).methods) {
            for (AnnotationNode inject : method.visibleAnnotations == null ? List.<AnnotationNode>of()
                    : method.visibleAnnotations) {
                if (inject.desc.endsWith("/Inject;") && value(inject, "method").equals(List.of("bobHurt"))) {
                    return (String) value((AnnotationNode) ((List<?>) value(inject, "at")).get(0), "value");
                }
            }
        }
        throw new AssertionError("nothing hooks into bobHurt");
    }

    private static Object value(AnnotationNode annotation, String name) {
        return annotation.values.get(annotation.values.indexOf(name) + 1);
    }

    /** The instructions Mixin puts the call before, for a place that names no other method. */
    private static Set<AbstractInsnNode> hooks(MethodNode method, String at) {
        List<AbstractInsnNode> ends = new ArrayList<>();
        for (AbstractInsnNode each : method.instructions) {
            if (each.getOpcode() == Opcodes.RETURN) {
                ends.add(each);
            }
        }
        return switch (at) {
            case "HEAD" -> Set.of(method.instructions.getFirst());
            case "RETURN" -> new HashSet<>(ends);
            case "TAIL" -> Set.of(ends.get(ends.size() - 1));
            default -> throw new AssertionError("this test does not know " + at);
        };
    }

    /** How often a hook is passed, for every way from the method's first instruction to one of its ends. */
    private static Set<Integer> timesPassed(MethodNode method, Set<AbstractInsnNode> hooks) {
        record Step(AbstractInsnNode at, int passed) { }
        Set<Integer> found = new TreeSet<>();
        Set<Step> been = new HashSet<>();
        Deque<Step> open = new ArrayDeque<>(List.of(new Step(method.instructions.getFirst(), 0)));
        while (!open.isEmpty()) {
            Step step = open.pop();
            if (!been.add(step)) {
                continue;
            }
            int passed = Math.min(9, step.passed() + (hooks.contains(step.at()) ? 1 : 0));
            if (step.at().getOpcode() == Opcodes.RETURN) {
                found.add(passed);
                continue;
            }
            if (step.at() instanceof JumpInsnNode jump) {
                open.push(new Step(jump.label, passed));
            }
            if (step.at().getOpcode() != Opcodes.GOTO) {
                open.push(new Step(step.at().getNext(), passed));
            }
        }
        return found;
    }

    private static ClassNode read(String file) throws IOException {
        try (InputStream in = ViewShakeHookTest.class.getResourceAsStream(file)) {
            assertNotNull(in, file);
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, ClassReader.SKIP_FRAMES);
            return node;
        }
    }
}
