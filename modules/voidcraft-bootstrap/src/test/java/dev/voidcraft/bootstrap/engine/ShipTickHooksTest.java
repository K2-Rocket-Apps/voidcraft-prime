package dev.voidcraft.bootstrap.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Guard the four sides of the tick, including the paths that return before the simulation runs. */
class ShipTickHooksTest {

    private static final String BOOTSTRAP = "dev/voidcraft/bootstrap/VoidcraftBootstrap";
    private static final String ENGINE = "dev/voidcraft/bootstrap/engine/ShipEngine";

    private static MethodNode read(String name) throws IOException {
        try (InputStream in = ShipTickHooksTest.class.getClassLoader().getResourceAsStream(BOOTSTRAP + ".class")) {
            ClassNode node = new ClassNode();
            new ClassReader(Objects.requireNonNull(in)).accept(node, ClassReader.SKIP_DEBUG);
            return node.methods.stream().filter(method -> name.equals(method.name)).findFirst().orElseThrow();
        }
    }

    private static List<MethodInsnNode> calls(MethodNode method) {
        List<MethodInsnNode> calls = new ArrayList<>();
        for (AbstractInsnNode node : method.instructions) {
            if (node instanceof MethodInsnNode call) {
                calls.add(call);
            }
        }
        return calls;
    }

    private static void first(String method, String hook) throws IOException {
        MethodInsnNode call = calls(read(method)).get(0);
        assertEquals(ENGINE, call.owner);
        assertEquals(hook, call.name);
    }

    @Test
    void opensAndTicksShipLevelsBeforeAnyEarlyReturn() throws IOException {
        first("startTick", "tickOpened");
        first("runEndTick", "tickWorlds");
    }

    private static void inFinally(String methodName, String inner, String hook) throws IOException {
        MethodNode method = read(methodName);
        List<MethodInsnNode> calls = calls(method);
        MethodInsnNode run = calls.stream().filter(call -> BOOTSTRAP.equals(call.owner) && inner.equals(call.name))
                .findFirst().orElseThrow();
        int at = method.instructions.indexOf(run);
        var guarded = method.tryCatchBlocks.stream().filter(block -> block.type == null
                && method.instructions.indexOf(block.start) <= at && at < method.instructions.indexOf(block.end))
                .findFirst().orElseThrow();
        int handler = method.instructions.indexOf(guarded.handler);
        List<Integer> sites = calls.stream().filter(call -> ENGINE.equals(call.owner) && hook.equals(call.name))
                .map(method.instructions::indexOf).toList();
        assertEquals(2, sites.size(), hook + " must run on both the normal exit and the exceptional exit");
        assertTrue(at < sites.get(0) && sites.get(0) < handler && handler < sites.get(1));
    }

    @Test
    void publishesSeatsAndPosesEvenOnASkippedTick() throws IOException {
        inFinally("startTick", "runStartTick", "tickReady");
    }

    @Test
    void sealsAfterAllEndOfTickChangesEvenOnASkippedTick() throws IOException {
        inFinally("endTick", "runEndTick", "tickSealed");
        assertTrue(calls(read("endTick")).stream().anyMatch(call -> call.name.equals("steppedThisTick")));
    }
}
