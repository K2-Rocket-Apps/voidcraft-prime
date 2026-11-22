package dev.voidcraft.adapter.vs.client.camera;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * {@code RaycastRenderBoundsMixin}'s targets, pinned against the Valkyrien Skies jar this build resolves: the full
 * {@code clipIncludeShips} calls {@code VSGameUtilsKt.getShipsIntersecting} once and {@code Ship.getWorldAABB} once.
 * A pin change that moves either fails here, by name, before a fast hull's deck can quietly stop taking clicks.
 */
class VsPickBoundsContractTest {

    @Test
    @DisplayName("clipIncludeShips filters ships by getShipsIntersecting and getWorldAABB, once each")
    void theTwoFiltersAreWhereTheMixinWrapsThem() throws Exception {
        List<String> calls = new ArrayList<>();
        try (InputStream in = getClass().getClassLoader()
                .getResourceAsStream("org/valkyrienskies/mod/common/world/RaycastUtilsKt.class")) {
            assertNotNull(in, "Valkyrien Skies' RaycastUtilsKt is on the classpath");
            new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                        String[] exceptions) {
                    if (!name.equals("clipIncludeShips")) {
                        return null;
                    }
                    return new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitMethodInsn(int opcode, String owner, String method, String desc,
                                boolean isInterface) {
                            if (method.equals("getShipsIntersecting") || method.equals("getWorldAABB")) {
                                calls.add(owner + "." + method);
                            }
                        }
                    };
                }
            }, ClassReader.SKIP_FRAMES);
        }
        assertEquals(List.of("org/valkyrienskies/mod/common/VSGameUtilsKt.getShipsIntersecting",
                "org/valkyrienskies/core/api/ships/Ship.getWorldAABB"), calls);
    }
}
