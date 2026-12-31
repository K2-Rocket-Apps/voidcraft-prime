package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Every number the tractor's shaders take is a float. Handing one of them whole numbers compiles, picks the game's
 * {@code set(int, int)}, and throws at the first frame that draws it: the whole look then falls back to plain beams.
 */
class ShaderInputsTest {

    @Test
    void noShaderInputIsEverGivenWholeNumbers() throws IOException {
        List<String> whole = new ArrayList<>();
        int[] all = {0};
        for (Class<?> painter : List.of(BeamPainter.class, EmitterPainter.class)) {
            String name = painter.getSimpleName();
            try (InputStream in = painter.getResourceAsStream(name + ".class")) {
                new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override
                    public MethodVisitor visitMethod(int access, String method, String type, String signature,
                            String[] exceptions) {
                        return new MethodVisitor(Opcodes.ASM9) {
                            @Override
                            public void visitMethodInsn(int opcode, String owner, String called, String takes,
                                    boolean onInterface) {
                                if (owner.startsWith("com/mojang/blaze3d/shaders/") && takes.endsWith(")V")) {
                                    all[0]++;
                                    if (takes.startsWith("(I")) {
                                        whole.add(name + "." + method + takes);
                                    }
                                }
                            }
                        };
                    }
                }, 0);
            }
        }
        assertTrue(all[0] > 20, "the painters set their inputs somewhere else now: " + all[0]);
        assertEquals(List.of(), whole);
    }

    /** Without it a shader keeps its default, night: by day the beam then burns white. */
    @Test
    void everyPainterTellsItsShadersHowBrightTheDayIs() throws IOException {
        for (Class<?> painter : List.of(BeamPainter.class, EmitterPainter.class)) {
            List<String> told = new ArrayList<>();
            try (InputStream in = painter.getResourceAsStream(painter.getSimpleName() + ".class")) {
                new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
                    @Override
                    public MethodVisitor visitMethod(int access, String method, String type, String signature,
                            String[] exceptions) {
                        return new MethodVisitor(Opcodes.ASM9) {
                            private Object named;

                            @Override
                            public void visitLdcInsn(Object value) {
                                named = value;
                            }

                            @Override
                            public void visitMethodInsn(int opcode, String owner, String called, String takes,
                                    boolean onInterface) {
                                if (owner.endsWith("/LightLayer") && called.equals("day") && "Day".equals(named)) {
                                    told.add(method);
                                }
                            }
                        };
                    }
                }, 0);
            }
            assertEquals(1, told.size(), painter.getSimpleName() + " sets Day in " + told);
        }
    }
}
