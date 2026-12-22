package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** What {@code ChunkMapUnloadPaceMixin} takes for granted about the game's {@code ChunkMap.processUnloads}. */
class ChunkMapUnloadPaceContractTest {

    @Test
    @DisplayName("it takes chunks up from toDrop while its one iterator has more, and puts them in pendingUnloads")
    void takingUp() throws IOException {
        MethodNode unloads = processUnloads();
        MethodInsnNode more = only(unloads, "it/unimi/dsi/fastutil/longs/LongIterator", "hasNext");
        assertEquals("()Z", more.desc);
        FieldInsnNode from = (FieldInsnNode) only(unloads, "it/unimi/dsi/fastutil/longs/LongSet", "iterator")
                .getPrevious();
        assertEquals("toDrop", from.name);
        MethodInsnNode put = only(unloads, "it/unimi/dsi/fastutil/longs/Long2ObjectLinkedOpenHashMap", "put");
        AbstractInsnNode before = put;
        while (!(before instanceof FieldInsnNode)) {
            before = before.getPrevious();
        }
        assertEquals("pendingUnloads", ((FieldInsnNode) before).name);
    }

    @Test
    @DisplayName("its one Math.max is how many it saves whatever the time: all that wait above the limit")
    void savingWhateverTheTime() throws IOException {
        MethodInsnNode max = only(processUnloads(), "java/lang/Math", "max");
        assertEquals("(II)I", max.desc);
        assertEquals(Opcodes.ISUB, max.getPrevious().getOpcode());
        assertEquals(ChunkUnloadPace.MOST_WAITING, ((IntInsnNode) max.getPrevious().getPrevious()).operand);
        assertTrue(max.getPrevious().getPrevious().getPrevious() instanceof MethodInsnNode size
                && size.name.equals("size") && ((FieldInsnNode) size.getPrevious()).name.equals("unloadQueue"));
    }

    private static MethodInsnNode only(MethodNode method, String owner, String name) {
        List<MethodInsnNode> calls = StreamSupport.stream(method.instructions.spliterator(), false)
                .filter(MethodInsnNode.class::isInstance).map(MethodInsnNode.class::cast)
                .filter(call -> call.owner.equals(owner) && call.name.equals(name)).toList();
        assertEquals(1, calls.size(), owner + "." + name);
        return calls.get(0);
    }

    private static MethodNode processUnloads() throws IOException {
        try (var input = ChunkMapUnloadPaceContractTest.class.getResourceAsStream(
                "/net/minecraft/server/level/ChunkMap.class")) {
            assertNotNull(input);
            var type = new ClassNode();
            new ClassReader(input).accept(type, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return type.methods.stream().filter(method -> method.name.equals("processUnloads")).findFirst()
                    .orElseThrow();
        }
    }
}
