package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

/** ADR-0171 Amendment 8: drawing the bore and lighting her rooms makes nothing that has to be collected afterwards. */
class WarpFrameObjectsTest {

    /** What runs in every frame of a warp, by class; a buffer is made anew when the window has another size. */
    private static final Map<Class<?>, Set<String>> EACH_FRAME = Map.of(
            WarpClient.class, Set.of("frame", "drawSky", "shakeView", "kickView", "skyShut", "now"),
            WarpSkyPass.class, Set.of("draw", "pointAlong", "smoothed", "square", "plain"),
            WarpRoomPass.class, Set.of("begin", "end", "render", "apply", "wanted", "upload"));
    private static final Set<String> ONCE = Set.of("TextureTarget", "DynamicTexture", "NativeImage");

    @Test
    @DisplayName("no frame of a warp makes an object")
    void nothing() throws IOException {
        Set<String> made = new TreeSet<>();
        for (Map.Entry<Class<?>, Set<String>> each : EACH_FRAME.entrySet()) {
            Set<String> found = new TreeSet<>();
            for (MethodNode method : read(each.getKey()).methods) {
                if (!each.getValue().contains(method.name)) {
                    continue;
                }
                found.add(method.name);
                for (AbstractInsnNode at : method.instructions) {
                    String what = at.getOpcode() == Opcodes.NEWARRAY ? "an array"
                            : at.getOpcode() == Opcodes.NEW || at.getOpcode() == Opcodes.ANEWARRAY
                            ? ((TypeInsnNode) at).desc.replaceAll(".*/", "") : null;
                    if (what != null && !ONCE.contains(what)) {
                        made.add(each.getKey().getSimpleName() + "." + method.name + " makes " + what);
                    }
                }
            }
            assertEquals(new TreeSet<>(each.getValue()), found, "the names this test knows them by");
        }
        assertEquals(Set.of(), made);
    }

    private static ClassNode read(Class<?> owner) throws IOException {
        try (InputStream in = owner.getResourceAsStream(owner.getSimpleName() + ".class")) {
            assertNotNull(in);
            ClassNode node = new ClassNode();
            new ClassReader(in).accept(node, ClassReader.SKIP_FRAMES);
            return node;
        }
    }
}
