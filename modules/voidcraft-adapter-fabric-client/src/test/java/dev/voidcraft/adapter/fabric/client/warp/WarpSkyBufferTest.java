package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.pipeline.RenderTarget;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * When the bore's own picture-sized buffer is freed. The game's way of freeing one leaves the window bound to draw
 * into, so freed while the level is being drawn it takes every block of that frame away; and kept for good it is a
 * window's worth of memory nobody uses.
 */
class WarpSkyBufferTest {

    /** A buffer that only counts; making one asks the graphics card nothing. */
    private static final class Counted extends RenderTarget {

        private int freed;

        Counted() {
            super(false);
        }

        @Override
        public void destroyBuffers() {
            freed++;
        }
    }

    @AfterEach
    void nothingKept() {
        WarpSkyPass.picture = null;
    }

    @Test
    @DisplayName("nothing that draws the sky frees a buffer, but the one place that binds the picture again after it")
    void noneIsFreedInTheMiddleOfAFrame() throws IOException {
        Map<String, MethodNode> methods = new TreeMap<>();
        for (Class<?> owner : List.of(WarpClient.class, WarpSkyPass.class)) {
            for (MethodNode method : read(owner).methods) {
                methods.put(owner.getSimpleName() + "." + method.name, method);
            }
        }
        Map<String, String> reached = new TreeMap<>(Map.of("WarpClient.drawSky", "WarpClient.drawSky"));
        Deque<String> open = new ArrayDeque<>(reached.keySet());
        List<String> frees = new ArrayList<>();
        while (!open.isEmpty()) {
            String at = open.pop();
            List<String> calls = calls(methods.get(at));
            if (calls.contains("RenderTarget.destroyBuffers")) {
                frees.add(reached.get(at));
            }
            for (String call : calls) {
                if (methods.containsKey(call) && !reached.containsKey(call) && !at.endsWith(".smoothed")) {
                    reached.put(call, reached.get(at) + " > " + call);
                    open.push(call);
                }
            }
        }
        assertEquals(List.of(), frees, "the blocks of this frame would be drawn into the window, under the picture");

        List<String> smoothed = calls(methods.get("WarpSkyPass.smoothed"));
        assertTrue(smoothed.lastIndexOf("GlStateManager._glBindFramebuffer") > smoothed.lastIndexOf(
                "WarpSkyPass.release"), "for another window size it is made anew, and the picture bound after it");
    }

    @Test
    @DisplayName("a buffer nobody has drawn into for a while is freed at a tick, whatever the player went on to")
    void anIdleOneIsFreed() {
        Counted buffer = new Counted();
        WarpSkyPass.picture = buffer;
        for (int frame = 0; frame < 200; frame++) {
            WarpSkyPass.idle = 0;
            WarpSkyPass.tick();
        }
        assertEquals(0, buffer.freed, "in use");
        for (int tick = 0; tick < WarpSkyPass.KEPT_TICKS; tick++) {
            WarpSkyPass.tick();
        }
        assertEquals(1, buffer.freed, "two seconds in the overworld, or after the warp");
        assertNull(WarpSkyPass.picture);
        WarpSkyPass.tick();
        assertEquals(1, buffer.freed, "once");
    }

    private static List<String> calls(MethodNode method) {
        assertNotNull(method);
        List<String> found = new ArrayList<>();
        for (AbstractInsnNode each : method.instructions) {
            if (each instanceof MethodInsnNode call && call.getOpcode() != Opcodes.INVOKEINTERFACE) {
                found.add(call.owner.substring(call.owner.lastIndexOf('/') + 1) + "." + call.name);
            }
        }
        return found;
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
