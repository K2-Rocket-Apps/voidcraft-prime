package dev.voidcraft.adapter.vs.client.ships;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.valkyrienskies.core.api.world.ClientShipWorld;

/**
 * ADR-0145 against the pinned Valkyrien Skies core: {@code ShipObjectClientWorldRemoveMixin} assumes that
 * {@code removeShip(long)} removes the id from the loaded-ship set, that {@code getAllShips()} reads that same set, and
 * that the class is a {@link ClientShipWorld}. Read from the jar's bytecode, by the class's name, so nothing here
 * compiles against the implementation class.
 */
class VsClientShipRemoveContractTest {

    private static final String WORLD = "org/valkyrienskies/core/impl/game/ships/ShipObjectClientWorld";
    private static final Map<String, List<String>> BODIES = new HashMap<>();
    private static final List<String> INTERFACES = new ArrayList<>();

    @BeforeAll
    static void readThePinnedClass() throws IOException {
        try (InputStream in = ClientShipWorld.class.getClassLoader().getResourceAsStream(WORLD + ".class")) {
            assertNotNull(in, "the pinned client ship world is on the test classpath");
            new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public void visit(int version, int access, String name, String signature, String superName,
                        String[] interfaces) {
                    INTERFACES.addAll(List.of(interfaces));
                }

                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                        String[] exceptions) {
                    List<String> body = new ArrayList<>();
                    BODIES.put(name + descriptor, body);
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitFieldInsn(int opcode, String owner, String field, String fieldDescriptor) {
                            body.add("FIELD " + field);
                        }

                        @Override
                        public void visitMethodInsn(int opcode, String owner, String method, String methodDescriptor,
                                boolean isInterface) {
                            String parameters = methodDescriptor.substring(0, methodDescriptor.indexOf(')') + 1);
                            body.add("CALL " + method + parameters);
                        }
                    };
                }
            }, 0);
        }
    }

    @Test
    void removeShipRemovesTheIdFromTheLoadedShips() {
        List<String> body = BODIES.get("removeShip(J)V");
        assertNotNull(body, "removeShip(long) exists: " + BODIES.keySet());
        assertEquals("FIELD _loadedShips", body.get(0), "removeShip reads the loaded-ship set first: " + body);
        assertEquals("CALL remove(J)", body.get(1), "and removes the id from it: " + body);
    }

    @Test
    void getAllShipsIsThatSameSet() {
        List<String> all = BODIES.entrySet().stream()
                .filter(entry -> entry.getKey().startsWith("getAllShips()Lorg/valkyrienskies/core/internal/"))
                .map(Map.Entry::getValue).findFirst().orElseThrow();
        assertEquals(List.of("CALL getLoadedShips()"), all, "getAllShips answers the loaded ships");
        List<String> loaded = BODIES.entrySet().stream()
                .filter(entry -> entry.getKey().startsWith("getLoadedShips()Lorg/valkyrienskies/core/internal/"))
                .map(Map.Entry::getValue).findFirst().orElseThrow();
        assertEquals(List.of("FIELD _loadedShips"), loaded, "getLoadedShips answers _loadedShips");
    }

    @Test
    void theWorldIsAClientShipWorld() throws ClassNotFoundException {
        Class<?> world = Class.forName(WORLD.replace('/', '.'), false, ClientShipWorld.class.getClassLoader());
        assertTrue(ClientShipWorld.class.isAssignableFrom(world), "implements " + INTERFACES);
    }
}
