package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Whoever the server itself puts off her (stranded when she is lost, overboard on her lane, taken elsewhere, died or
 * left, joined in an empty slot) leaves every placement watch before the move is made: in each of those places
 * {@code WarpRuntime} hands the move to {@code putOff} and makes no move of its own. A unit test cannot run
 * {@code WarpRuntime} (it needs a running server), so this reads its compiled code: it is a wiring check of the real
 * methods, not a run of them. {@code WarpLifetimeTest} drives {@code WarpPlacementWatch.putOff} itself, and the live
 * {@code digwarp} case drove the overboard path end to end (review, 2026-12-28).
 */
class WarpPutOffWiringTest {

    private static final String RUNTIME = "dev/voidcraft/bootstrap/warp/WarpRuntime";
    private static final String PUT_OFF = "putOff(Ljava/util/UUID;Ljava/lang/String;Ljava/lang/String;"
            + "Ljava/lang/Runnable;)V";

    /** One {@code putOff} call: the reason it gives, and the move it hands over. */
    private record PutOff(String why, Handle move) { }

    private static ClassNode runtime() throws IOException {
        try (InputStream in = WarpPutOffWiringTest.class.getClassLoader().getResourceAsStream(RUNTIME + ".class")) {
            assertNotNull(in, RUNTIME);
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, 0);
            return node;
        }
    }

    private static MethodNode method(ClassNode owner, String name) {
        List<MethodNode> found = owner.methods.stream().filter(m -> m.name.equals(name)).toList();
        assertEquals(1, found.size(), name);
        return found.get(0);
    }

    @Test
    void mobsAndVehiclesTurnWithTheDeckAsWellAsMovingWithIt() throws IOException {
        List<String> calls = new ArrayList<>();
        for (AbstractInsnNode node : method(runtime(), "placeRiders").instructions) {
            if (node instanceof MethodInsnNode call) {
                calls.add(call.name);
            }
        }
        assertTrue(calls.containsAll(List.of("teleportTo", "carriedLook", "setYRot", "setXRot", "setYHeadRot",
                "setYBodyRot")), calls::toString);
    }

    private static List<PutOff> putOffs(MethodNode method) {
        List<PutOff> calls = new ArrayList<>();
        String why = null;
        Handle move = null;
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof LdcInsnNode ldc && ldc.cst instanceof String text) {
                why = text;
            } else if (insn instanceof InvokeDynamicInsnNode indy && indy.desc.endsWith("Ljava/lang/Runnable;")) {
                move = (Handle) indy.bsmArgs[1];
            } else if (insn instanceof MethodInsnNode call && call.owner.equals(RUNTIME)
                    && (call.name + call.desc).equals(PUT_OFF)) {
                calls.add(new PutOff(why, move));
                why = null;
                move = null;
            }
        }
        return calls;
    }

    private static List<String> moves(MethodNode method) {
        List<String> moves = new ArrayList<>();
        for (AbstractInsnNode insn : method.instructions) {
            if (insn instanceof MethodInsnNode call && call.name.equals("teleportTo")) {
                moves.add(call.owner + "." + call.name + call.desc);
            }
        }
        return moves;
    }

    /** Every move of a method is inside a {@code putOff}, and every one of its reasons named here hands a move over. */
    private static void handsEveryMoveToPutOff(String name, String why, int calls, boolean moving) throws IOException {
        ClassNode runtime = runtime();
        MethodNode method = method(runtime, name);
        assertEquals(List.of(), moves(method), name + " moves nobody itself: every move goes through putOff");
        List<PutOff> putOffs = putOffs(method).stream().filter(p -> why.equals(p.why())).toList();
        assertEquals(calls, putOffs.size(), () -> name + " puts off " + why + ": " + putOffs(method));
        for (PutOff putOff : putOffs) {
            assertNotNull(putOff.move(), name + " hands putOff its move");
            assertEquals(RUNTIME, putOff.move().getOwner());
            MethodNode lambda = method(runtime, putOff.move().getName());
            assertEquals(moving, !moves(lambda).isEmpty(),
                    () -> name + "'s " + why + " move " + lambda.name + ": " + moves(lambda));
        }
    }

    @Test
    void oneStrandedWhenSheIsLostLeavesEveryWatchBeforeTheyArePutOnHerLane() throws IOException {
        handsEveryMoveToPutOff("strand", "stranded", 2, true);
    }

    @Test
    void oneOverboardLeavesEveryWatchBeforeTheyArePutOnHerLane() throws IOException {
        handsEveryMoveToPutOff("fallOut", "overboard", 2, true);
    }

    @Test
    void oneTakenElsewhereOrWhoDiedOrLeftTheDimensionLeavesEveryWatch() throws IOException {
        handsEveryMoveToPutOff("checkBubbles", "taken", 1, false);
        handsEveryMoveToPutOff("checkBubbles", "left", 1, false);
    }

    @Test
    void oneWhoJoinsInAnEmptySlotLeavesEveryWatchBeforeTheyArePutOut() throws IOException {
        handsEveryMoveToPutOff("lookAtJoined", "joined in an empty slot", 1, true);
    }

    @Test
    void putOffLeavesTheWatchesBeforeItRunsTheMove() throws IOException {
        List<String> calls = new ArrayList<>();
        for (AbstractInsnNode insn : method(runtime(), "putOff").instructions) {
            if (insn instanceof MethodInsnNode call) {
                calls.add(call.owner + "." + call.name);
            }
        }
        assertTrue(calls.contains("dev/voidcraft/bootstrap/warp/WarpPlacementWatch.putOff"), calls::toString);
        assertTrue(calls.stream().noneMatch(call -> call.endsWith("java/lang/Runnable.run")),
                () -> "the move is run by the watch, after it leaves: " + calls);
    }
}
