package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.valkyrienskies.core.impl.game.ships.PhysShipImpl;

/** Pin the queues to the Classic implementation shipped in the actual mod jar. */
class VsContactQueueContractTest {
    @Test
    void ordinaryCallbackChecksNativeResistanceBeforeSchedulingThePreparedPair() throws IOException {
        var calls = new ArrayList<String>();
        try (var file = VsShipAdapter.class.getResourceAsStream("VsShipAdapter.class")) {
            assertNotNull(file);
            new ClassReader(file).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int flags, String name, String desc, String sig, String[] errors) {
                    if (!name.equals("onPhysicsTick")) return null;
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitMethodInsn(int op, String owner, String method, String type, boolean iface) {
                            if (owner.endsWith("/VsPairDriver") || owner.endsWith("/CollisionStepRing"))
                                calls.add(method);
                        }
                    };
                }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        assertTrue(calls.contains("expire"), calls.toString());
        assertTrue(calls.indexOf("resistance") > calls.indexOf("expire"), calls.toString());
        assertTrue(calls.indexOf("schedule") > calls.indexOf("resistance"), calls.toString());
        assertEquals(1, Collections.frequency(calls, "schedule"));
    }

    @Test
    void originalDrainUsesTheObservedQueuesInOrder() throws IOException {
        var target = PhysShipImpl.class;
        var path = target.getName().replace('.', '/') + ".class";
        var mod = Collections.list(target.getClassLoader().getResources(path)).stream()
                .filter(url -> url.toString().contains("valkyrienskies-120-fabric")).findFirst().orElseThrow();
        var queues = new ArrayList<String>();
        var reads = new ArrayList<String>();
        try (var input = mod.openStream()) {
            new ClassReader(input).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public FieldVisitor visitField(int flags, String name, String desc, String signature, Object value) {
                    if (desc.equals("Ljava/util/ArrayDeque;")) {
                        assertTrue((flags & Opcodes.ACC_FINAL) != 0 && (flags & Opcodes.ACC_STATIC) == 0);
                        assertEquals("Ljava/util/ArrayDeque<Lorg/joml/Vector3dc;>;", signature);
                        queues.add(name);
                    }
                    return null;
                }

                @Override
                public MethodVisitor visitMethod(int flags, String name, String desc,
                        String signature, String[] thrown) {
                    if (!name.equals("applyQueuedForces") || !desc.equals("()V")) return null;
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitFieldInsn(int op, String owner, String field, String descriptor) {
                            if (op == Opcodes.GETFIELD && queues.contains(field)) reads.add(field);
                        }
                    };
                }
            }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        assertEquals(List.of("invForces", "invTorques", "rotForces", "rotTorques",
                "invPosForces", "invPosPositions"), queues);
        assertEquals(List.of("invForces", "invTorques", "rotForces", "rotTorques",
                "invPosForces", "invPosPositions", "invPosForces", "invPosPositions", "invPosForces"), reads);
    }

    @Test
    void hookIsRegistered() throws IOException {
        try (var file = getClass().getClassLoader().getResourceAsStream("voidcraft.mixins.json")) {
            assertNotNull(file);
            assertTrue(new String(file.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
                    .contains("\"VsContactQueueMixin\""));
        }
    }
}
