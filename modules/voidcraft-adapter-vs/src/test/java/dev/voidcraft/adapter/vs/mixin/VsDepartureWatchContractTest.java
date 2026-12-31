package dev.voidcraft.adapter.vs.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.valkyrienskies.core.internal.world.chunks.VsiChunkUnwatchTask;

/**
 * ADR-0171 Amendment 8 against the pinned Valkyrien Skies 2.4.11 jar on the test classpath: every assumption
 * {@code VsDepartureWatchMixin} makes about {@code ChunkManagement.tickChunkLoading}, read with javap on 2026-12-28.
 * The mixin is required, so a pin that breaks one would stop the game at boot; this fails it in a build instead.
 */
class VsDepartureWatchContractTest {

    private static final String CHUNKS = "org/valkyrienskies/mod/common/world/ChunkManagement";
    private static final String TASKS = "org/valkyrienskies/core/internal/world/chunks/VsiChunkWatchTasks";
    private static final String WORLD = "Lorg/valkyrienskies/core/internal/world/VsiServerShipWorld;";

    /** Per method name and descriptor: its access flags, then every method it calls, as "CALL owner.name". */
    private static Map<String, List<String>> read(String owner) throws IOException {
        Map<String, List<String>> bodies = new HashMap<>();
        try (InputStream in = VsiChunkUnwatchTask.class.getClassLoader().getResourceAsStream(owner + ".class")) {
            assertNotNull(in, owner + " is on the test classpath");
            new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                        String[] exceptions) {
                    List<String> body = new ArrayList<>();
                    body.add("ACCESS " + access);
                    bodies.put(name + descriptor, body);
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitMethodInsn(int opcode, String callee, String method, String methodDescriptor,
                                boolean isInterface) {
                            body.add("CALL " + callee + "." + method + methodDescriptor);
                        }
                    };
                }
            }, 0);
        }
        return bodies;
    }

    @Test
    void tickChunkLoadingTakesTheWorldAndReadsTheUnwatchTasksOnceBeforeReportingThemDone() throws IOException {
        Map<String, List<String>> bodies = read(CHUNKS);
        List<Map.Entry<String, List<String>>> ticks = bodies.entrySet().stream()
                .filter(entry -> entry.getKey().startsWith("tickChunkLoading(" + WORLD)).toList();
        assertEquals(1, ticks.size(), () -> "one tickChunkLoading(VsiServerShipWorld, ...): " + bodies.keySet());
        List<String> body = ticks.get(0).getValue();
        int access = Integer.parseInt(body.get(0).substring("ACCESS ".length()));
        assertTrue((access & Opcodes.ACC_STATIC) != 0, "static, so @Local(argsOnly = true) finds the world at 0");
        String unwatch = "CALL " + TASKS + ".component2()Ljava/util/SortedSet;";
        assertEquals(1, body.stream().filter(unwatch::equals).count(),
                () -> "the unwatch tasks are read once: " + body);
        int read = body.indexOf(unwatch);
        int done = -1;
        for (int i = 0; i < body.size(); i++) {
            if (body.get(i).contains(".setExecutedChunkWatchTasks(")) {
                done = i;
            }
        }
        assertTrue(done > read, () -> "the tasks carried out are reported after they are read: " + body);
    }

    @Test
    void anUnwatchTaskNamesItsShip() throws NoSuchMethodException {
        assertNotNull(VsiChunkUnwatchTask.class.getMethod("getShip"));
    }
}
