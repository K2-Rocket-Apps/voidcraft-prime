package dev.voidcraft.adapter.vs.networking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.valkyrienskies.core.impl.shadow.Fs;

/**
 * ADR-0146 against the classes players actually run: the core Valkyrien Skies 2.4.11's mod jar ships, in which the
 * ship-data delta pass and the encoder's body are inlined into the server ship world's {@code Et.i()} (the standalone
 * core artifact on the build classpath keeps them apart in {@code ER.h()} and {@code Fs.a()}; a live run never entered
 * either). Every assumption {@code VsShipDeltaFanOutMixin} makes is pinned here, so a pin change that moves one fails a
 * build rather than a two-player server.
 */
class VsShipDeltaFanOutContractTest {

    private static final String SHADOW = "org/valkyrienskies/core/impl/shadow/";
    private static final String CODEC_DIFF = "INVOKEINTERFACE " + SHADOW
            + "Fq.a(Ljava/lang/Object;Ljava/lang/Object;Lio/netty/buffer/ByteBuf;)Lio/netty/buffer/ByteBuf;";
    private static final String READ_MEMORY = "GETFIELD " + SHADOW + "Fs.b:Ljava/lang/Object;";
    private static final String STORE_MEMORY = "PUTFIELD " + SHADOW + "Fs.b:Ljava/lang/Object;";
    private static final String SHIPS_ENCODER = "GETFIELD " + SHADOW + "Es.d:L" + SHADOW + "Fs;";
    private static final String NEW_BUFFER = "INVOKESTATIC io/netty/buffer/Unpooled.buffer()Lio/netty/buffer/ByteBuf;";
    private static final String SEND = "INVOKEVIRTUAL " + SHADOW + "Fd.a(Lio/netty/buffer/ByteBuf;"
            + "Lorg/valkyrienskies/core/internal/world/VsiPlayer;)V";

    /** The class file as the Valkyrien Skies mod jar ships it (not the standalone core artifact). */
    private static InputStream fromTheModJar(String internalName) throws IOException {
        List<URL> copies = Collections.list(Fs.class.getClassLoader().getResources(internalName + ".class"));
        for (URL copy : copies) {
            if (copy.toString().contains("valkyrienskies-120-fabric")) {
                return copy.openStream();
            }
        }
        throw new AssertionError(internalName + " is not in the Valkyrien Skies mod jar on the test classpath: " + copies);
    }

    /** Per method name and descriptor: its calls, field accesses, labels and jumps, in order. */
    private static Map<String, List<String>> read(String internalName) throws IOException {
        Map<String, List<String>> bodies = new HashMap<>();
        try (InputStream in = fromTheModJar(internalName)) {
            new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                        String[] exceptions) {
                    List<String> body = new ArrayList<>();
                    bodies.put(name + descriptor, body);
                    Map<Label, Integer> labels = new HashMap<>();
                    return new MethodVisitor(Opcodes.ASM9) {
                        private int id(Label label) {
                            return labels.computeIfAbsent(label, ignored -> labels.size());
                        }

                        @Override
                        public void visitLabel(Label label) {
                            body.add("LABEL " + id(label));
                        }

                        @Override
                        public void visitJumpInsn(int opcode, Label label) {
                            body.add("JUMP " + id(label));
                        }

                        @Override
                        public void visitFieldInsn(int opcode, String owner, String field, String fieldDescriptor) {
                            body.add((opcode == Opcodes.PUTFIELD ? "PUTFIELD " : "GETFIELD ") + owner + "." + field
                                    + ":" + fieldDescriptor);
                        }

                        @Override
                        public void visitMethodInsn(int opcode, String owner, String method, String methodDescriptor,
                                boolean isInterface) {
                            String kind = switch (opcode) {
                                case Opcodes.INVOKEVIRTUAL -> "INVOKEVIRTUAL";
                                case Opcodes.INVOKEINTERFACE -> "INVOKEINTERFACE";
                                case Opcodes.INVOKESTATIC -> "INVOKESTATIC";
                                default -> "INVOKESPECIAL";
                            };
                            body.add(kind + " " + owner + "." + method + methodDescriptor);
                        }
                    };
                }
            }, 0);
        }
        return bodies;
    }

    private static long count(List<String> body, String instruction) {
        return body.stream().filter(instruction::equals).count();
    }

    @Test
    void theNetworkPassDiffsEachTrackedShipOncePerPlayerWithTheShipsOwnEncoderAndStoresTheNewTree()
            throws IOException {
        List<String> pass = read(SHADOW + "Et").get("i()V");
        assertNotNull(pass, "Et.i()V, the server ship world's network pass, exists");
        assertEquals(1, count(pass, CODEC_DIFF), "one codec diff: the call the mixin wraps (required, so it must match)");
        assertEquals(1, count(pass, STORE_MEMORY), "one store of the encoder's memory");
        assertEquals(1, count(pass, SEND), "one send of a player's buffer");
        int diff = pass.indexOf(CODEC_DIFF);
        int store = pass.indexOf(STORE_MEMORY);
        int send = pass.indexOf(SEND);
        assertTrue(pass.subList(0, diff).contains(SHIPS_ENCODER), "the encoder is the ship's own (ShipObjectServer.d)");
        assertTrue(pass.subList(pass.lastIndexOf(SHIPS_ENCODER), diff).contains(READ_MEMORY),
                "the diff's old tree is the encoder's memory, read in the pass");
        assertTrue(diff < store && store < send, "diff, then the memory moves to the new tree, then the send");
        int buffer = pass.subList(0, diff).lastIndexOf(NEW_BUFFER);
        assertTrue(buffer >= 0, "each player's buffer is made before the ships are encoded into it");
        // The buffer, the diff and the send repeat: after the send, a jump returns to a label before the buffer.
        boolean repeats = false;
        for (int i = 0; i < buffer && !repeats; i++) {
            if (pass.get(i).startsWith("LABEL ")
                    && pass.subList(send, pass.size()).contains("JUMP " + pass.get(i).substring("LABEL ".length()))) {
                repeats = true;
            }
        }
        assertTrue(repeats, "the pass repeats, once per player, around the buffer, the diff and the send");
    }

    @Test
    void everyShipsEncoderSharesOneCodecSoTheFanOutKeysOnTreesNotCodecs() throws IOException {
        Map<String, List<String>> ship = read(SHADOW + "Es");
        List<String> constructor = ship.entrySet().stream().filter(e -> e.getKey().startsWith("<init>("))
                .map(Map.Entry::getValue).filter(body -> body.contains("PUTFIELD " + SHADOW + "Es.d:L" + SHADOW
                        + "Fs;"))
                .findFirst().orElse(null);
        assertNotNull(constructor, "ShipObjectServer's constructor makes her encoder");
        assertTrue(constructor.contains("INVOKESTATIC " + SHADOW + "Eq$a.a()L" + SHADOW + "Ft;"),
                "the codec handed to each encoder comes from one shared accessor: " + constructor);
    }

    @Test
    void theEncodersMemoryIsAPublicWritableObjectField() throws NoSuchFieldException {
        Field memory = Fs.class.getField("b");
        assertEquals(Object.class, memory.getType());
        assertTrue(Modifier.isPublic(memory.getModifiers()) && !Modifier.isFinal(memory.getModifiers())
                && !Modifier.isStatic(memory.getModifiers()));
    }
}
