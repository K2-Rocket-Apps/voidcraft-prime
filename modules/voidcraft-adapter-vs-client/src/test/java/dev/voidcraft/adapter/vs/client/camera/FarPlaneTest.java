package dev.voidcraft.adapter.vs.client.camera;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** The bridge vanished round the player while another ship they had seen go was in her corridor (2026-12-28). */
class FarPlaneTest {

    /** A corridor's distance from where a ship left: x and z both 5.6 million blocks out. */
    private static final float CORRIDOR = 7_900_000f;

    @Test
    @DisplayName("with a loaded ship in her corridor, what is round the player is still in view")
    void theBridgeIsSeenWhileAnotherShipIsAtWarp() {
        assertEquals(views(), seen(FarPlane.within(CORRIDOR)));
        assertEquals(views(), seen(FarPlane.within(Float.POSITIVE_INFINITY)));
    }

    @Test
    @DisplayName("without the limit nothing at all is in view: the fault this is for")
    void withoutTheLimitNothingIsSeen() {
        assertEquals(0, seen(CORRIDOR));
    }

    @Test
    @DisplayName("an ordinary view, and one that reaches a ship nearby, end where they did")
    void ordinaryViewsAreLeftAlone() {
        assertEquals(1024f, FarPlane.within(1024f));
        assertEquals(20_000f, FarPlane.within(20_000f));
    }

    @Test
    @DisplayName("the mixin is loaded, and applies after Valkyrien Skies' own change to getDepthFar")
    void theMixinHasTheLastWord() throws Exception {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("voidcraft.vs.client.mixins.json")) {
            assertNotNull(in);
            assertTrue(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
                    .contains("\"GameRendererFarPlaneMixin\""));
        }
        Read theirs = read("org/valkyrienskies/mod/mixin/client/renderer/MixinGameRenderer.class");
        Read ours = read("dev/voidcraft/adapter/vs/client/mixin/GameRendererFarPlaneMixin.class");
        assertTrue(theirs.methods.contains("includeShipsIn"), "Valkyrien Skies still widens the view for its ships");
        assertTrue(ours.priority > theirs.priority, ours.priority + " is not after " + theirs.priority);
        assertFalse(ours.methods.isEmpty());
    }

    private static final int YAWS = 24;
    private static final int PITCHES = 7;

    private static int views() {
        return YAWS * PITCHES;
    }

    /** In how many directions a player with this view sees a block ten metres straight ahead of them. */
    private static int seen(float far) {
        int seen = 0;
        for (int yaw = 0; yaw < YAWS; yaw++) {
            for (int pitch = 0; pitch < PITCHES; pitch++) {
                float y = (float) Math.toRadians(yaw * 15 + 1);
                float p = (float) Math.toRadians(pitch * 25 - 75);
                Matrix4f view = new Matrix4f().setPerspective((float) Math.toRadians(70), 16f / 9, 0.05f, far)
                        .rotateX(p).rotateY(y);
                Vector3f at = new Vector3f(0, 0, -10).rotateX(-p).rotateY(-y);
                if (new FrustumIntersection(view).testAab(at.x - 0.5f, at.y - 0.5f, at.z - 0.5f, at.x + 0.5f,
                        at.y + 0.5f, at.z + 0.5f)) {
                    seen++;
                }
            }
        }
        return seen;
    }

    private static final class Read {
        /** Mixin's own default. */
        int priority = 1000;
        final List<String> methods = new ArrayList<>();
    }

    private static Read read(String path) throws Exception {
        Read read = new Read();
        try (InputStream in = FarPlaneTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, path);
            new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                    return !descriptor.endsWith("/Mixin;") ? null : new AnnotationVisitor(Opcodes.ASM9) {
                        @Override
                        public void visit(String name, Object value) {
                            if (name.equals("priority")) {
                                read.priority = (Integer) value;
                            }
                        }
                    };
                }

                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                        String[] exceptions) {
                    if (!name.startsWith("<")) {
                        read.methods.add(name);
                    }
                    return null;
                }
            }, ClassReader.SKIP_CODE);
        }
        return read;
    }
}
