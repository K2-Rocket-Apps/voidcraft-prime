package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;

class VsHeldUseReachContractTest {
    @Test
    void thePinnedNativeHandlerKeepsItsLateEightMetreLimitAfterTheWrappedDistance() throws IOException {
        try (var input = getClass().getResourceAsStream(
                "/net/minecraft/server/network/ServerGamePacketListenerImpl.class")) {
            assertNotNull(input);
            var type = new ClassNode();
            new ClassReader(input).accept(type, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            var handler = type.methods.stream().filter(m -> m.name.equals("handleUseItemOn")).findFirst()
                    .orElseThrow();
            int calls = 0;
            for (var instruction : handler.instructions) {
                if (instruction instanceof MethodInsnNode call
                        && call.owner.equals("net/minecraft/server/level/ServerPlayer")
                        && call.name.equals("distanceToSqr") && call.desc.equals("(DDD)D")) {
                    calls++;
                    var bound = (LdcInsnNode) instruction.getNext();
                    assertEquals(64.0, bound.cst);
                    assertEquals(Opcodes.DCMPG, bound.getNext().getOpcode());
                    assertEquals(Opcodes.IFGE, bound.getNext().getNext().getOpcode());
                }
            }
            assertEquals(1, calls, "the required mixin must wrap exactly the pinned late distance check");
        }
    }
}
