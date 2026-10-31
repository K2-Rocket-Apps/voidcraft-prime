package dev.voidcraft.adapter.vs.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import org.valkyrienskies.mod.common.util.MinecraftPlayer;
import org.valkyrienskies.mod.mixinducks.world.entity.PlayerDuck;

/**
 * ADR-0145 against the pinned Valkyrien Skies 2.4.11 jar on the test classpath: every assumption
 * {@code MinecraftPlayerIdentityMixin} makes about {@code MinecraftPlayer}'s bytecode. A pin change that breaks one
 * fails here, in a build, rather than on a server with two players.
 */
class VsPlayerWrapperContractTest {

    /** Per method name and descriptor, every field it reads or writes and every method it calls, as "OP owner.name". */
    private static final Map<String, List<String>> BODIES = new HashMap<>();
    private static final String OWNER = MinecraftPlayer.class.getName().replace('.', '/');

    @BeforeAll
    static void readThePinnedClass() throws IOException {
        try (InputStream in = MinecraftPlayer.class.getClassLoader().getResourceAsStream(OWNER + ".class")) {
            assertNotNull(in, "the pinned MinecraftPlayer class is on the test classpath");
            new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                        String[] exceptions) {
                    List<String> body = new ArrayList<>();
                    BODIES.put(name + descriptor, body);
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitFieldInsn(int opcode, String owner, String field, String fieldDescriptor) {
                            body.add((opcode == Opcodes.PUTFIELD ? "PUT " : "GET ") + owner + "." + field);
                        }

                        @Override
                        public void visitMethodInsn(int opcode, String owner, String method, String methodDescriptor,
                                boolean isInterface) {
                            body.add("CALL " + owner + "." + method);
                        }
                    };
                }
            }, 0);
        }
    }

    private static List<String> body(String nameAndDescriptor) {
        List<String> body = BODIES.get(nameAndDescriptor);
        assertNotNull(body,
                () -> "MinecraftPlayer." + nameAndDescriptor + " exists in the pinned jar; has " + BODIES.keySet());
        return body;
    }

    @Test
    void theWrapperCopiesItsEntitysUuidOnceWhenItIsBuilt() {
        // The premise of the bug: the identity is fixed at construction, from an entity whose UUID vanilla has not yet
        // replaced with the profile's. If a pin stops doing this, ADR-0145's settle step should be revisited.
        List<String> constructor = BODIES.entrySet().stream()
                .filter(entry -> entry.getKey().startsWith("<init>"))
                .map(Map.Entry::getValue).findFirst().orElseThrow();
        assertTrue(constructor.contains("PUT " + OWNER + ".uuid"), "the constructor stores uuid: " + constructor);
        assertFalse(constructor.stream().anyMatch(op -> op.endsWith(".getUuid") || op.endsWith(".hashCode")
                || op.endsWith(".equals")), "nothing asks the wrapper's identity while it is built: " + constructor);
    }

    @Test
    void identityIsReadOnlyThroughGetUuid() {
        assertTrue(body("hashCode()I").contains("CALL " + OWNER + ".getUuid"));
        assertTrue(body("equals(Ljava/lang/Object;)Z").contains("CALL " + OWNER + ".getUuid"));
        BODIES.forEach((method, ops) -> {
            if (!method.startsWith("<init>") && !method.startsWith("getUuid")) {
                assertFalse(ops.contains("GET " + OWNER + ".uuid"), method + " reads uuid around getUuid");
            }
        });
        assertEquals(List.of("GET " + OWNER + ".uuid"), body("getUuid()Ljava/util/UUID;"));
    }

    @Test
    void theEntityIsReachedOnlyThroughTheTwoMethodsTheMixinAnswers() {
        BODIES.forEach((method, ops) -> {
            if (ops.contains("GET " + OWNER + ".playerEntityReference")) {
                // Exact names: getPlayerState also starts with "getPlayer", and must go through getPlayer().
                assertTrue(method.startsWith("getPlayer()") || method.startsWith("getPlayerEntityReference()")
                        || method.startsWith("<init>"), method + " reads the entity reference directly");
            }
        });
        body("getPlayerEntityReference()Ljava/lang/ref/WeakReference;");
        String getPlayer = BODIES.keySet().stream().filter(key -> key.startsWith("getPlayer()")).findFirst()
                .orElseThrow();
        // Every other entity question calls getPlayer(), which the mixin answers from the newest wrapper.
        for (String asker : new String[] {"getDimension()", "getPosition(", "getPlayerState()", "isAdmin()"}) {
            String method = BODIES.keySet().stream().filter(key -> key.startsWith(asker)).findFirst().orElseThrow();
            assertTrue(body(method).contains("CALL " + OWNER + ".getPlayer"), method + " asks getPlayer()");
        }
        assertFalse(body(getPlayer).contains("CALL " + OWNER + ".getUuid"), "getPlayer() asks no identity");
    }

    @Test
    void forceWatchedShipsAreReadOnlyThroughTheirGetter() {
        body("getForceWatchingShips()Ljava/util/HashSet;");
        BODIES.forEach((method, ops) -> {
            if (ops.contains("GET " + OWNER + ".forceWatchingShips")) {
                assertTrue(method.startsWith("getForceWatchingShips()Ljava/util/HashSet;"),
                        method + " reads forceWatchingShips directly");
            }
        });
    }

    @Test
    void theDuckHandsOutTheWrapper() throws NoSuchMethodException {
        assertEquals(MinecraftPlayer.class, PlayerDuck.class.getMethod("vs_getPlayer").getReturnType());
    }
}
