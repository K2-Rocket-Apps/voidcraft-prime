package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.mixin.GameRendererFlakKickMixin;
import dev.voidcraft.adapter.fabric.client.mixin.GameRendererFovMixin;
import dev.voidcraft.adapter.fabric.client.mixin.LightTextureWarpMixin;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderer;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * The places the warp reaches into the game, held against the game's own code. A hook that is packed, named right and
 * called once in the source may still never run: {@code GameRenderer.bobHurt} leaves by an early way out in every
 * frame the player is not being hurt, and a hook before its last way out alone never moved the view.
 */
class WarpHooksTest {

    /** A method's calls and ways out, in the order they stand. */
    private static List<String> body(Class<?> owner, String method) throws IOException {
        List<String> found = new ArrayList<>();
        String file = "/" + owner.getName().replace('.', '/') + ".class";
        try (InputStream in = owner.getResourceAsStream(file)) {
            assertNotNull(in, file);
            new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                        String[] exceptions) {
                    return !name.equals(method) ? null : new MethodVisitor(Opcodes.ASM9) {
                        @Override
                        public void visitMethodInsn(int opcode, String target, String called, String desc,
                                boolean isInterface) {
                            found.add(target.substring(target.lastIndexOf('/') + 1) + "." + called);
                        }

                        @Override
                        public void visitInsn(int opcode) {
                            if (opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN) {
                                found.add("return");
                            }
                        }
                    };
                }
            }, ClassReader.SKIP_FRAMES);
        }
        assertTrue(found.contains("return"), owner.getSimpleName() + " has a method " + method);
        return found;
    }

    /** The one method of a mixin that injects into the named method of the game. */
    private static Method injecting(Class<?> mixin, String target) {
        List<Method> found = new ArrayList<>();
        for (Method method : mixin.getDeclaredMethods()) {
            Inject inject = method.getAnnotation(Inject.class);
            if (inject != null && List.of(inject.method()).contains(target)) {
                found.add(method);
            }
        }
        assertEquals(1, found.size(), mixin.getSimpleName() + " injects once into " + target);
        return found.get(0);
    }

    /** Whether it runs whichever way the game's method is left. */
    private static void runsEveryTime(Class<?> game, Class<?> mixin, String target, String... calls)
            throws IOException {
        Method hook = injecting(mixin, target);
        int waysOut = (int) body(game, target).stream().filter("return"::equals).count();
        String at = hook.getAnnotation(Inject.class).at()[0].value();
        // By Mixin's own words: TAIL is before the last way out, RETURN before each, HEAD before anything.
        int reached = switch (at) {
            case "HEAD", "RETURN" -> waysOut;
            case "TAIL" -> 1;
            default -> 0;
        };
        assertEquals(waysOut, reached, target + " can be left in " + waysOut + " ways, and at " + at
                + " the hook stands in " + reached);
        List<String> made = body(mixin, hook.getName());
        for (String call : calls) {
            assertTrue(made.contains(call), hook.getName() + " calls " + call + ": " + made);
        }
    }

    @Test
    @DisplayName("the view shakes in every frame the warp shakes it, not only while the player is being hurt")
    void theShake() throws IOException {
        runsEveryTime(GameRenderer.class, GameRendererFlakKickMixin.class, "bobHurt", "WarpClient.shakeView",
                "WarpOutsideRenderer.shakeView");
        assertTrue(body(GameRenderer.class, "renderLevel").contains("GameRenderer.bobHurt"),
                "the game tilts the world's picture there");
    }

    @Test
    @DisplayName("the view widens and narrows whichever way the game decides it")
    void theFieldOfView() throws IOException {
        runsEveryTime(GameRenderer.class, GameRendererFovMixin.class, "getFov", "WarpClient.kickView");
    }

    @Test
    @DisplayName("every texel of the light map passes the warp")
    void theLightMap() throws IOException {
        List<Method> hooks = new ArrayList<>();
        for (Method method : LightTextureWarpMixin.class.getDeclaredMethods()) {
            if (method.isAnnotationPresent(ModifyArg.class)) {
                hooks.add(method);
            }
        }
        assertEquals(1, hooks.size());
        ModifyArg to = hooks.get(0).getAnnotation(ModifyArg.class);
        assertEquals(List.of("updateLightTexture"), List.of(to.method()));
        assertEquals(2, to.index(), "the colour");
        List<String> game = body(LightTexture.class, "updateLightTexture");
        assertEquals(1, game.stream().filter("NativeImage.setPixelRGBA"::equals).count(), "the one place it writes");
        assertTrue(body(LightTextureWarpMixin.class, hooks.get(0).getName()).contains("WarpClient.lightTexel"));
        runsEveryTime(LightTexture.class, LightTextureWarpMixin.class, "<init>", "WarpClient.lightMap");
    }

    /** The room is lit by the jump in the frame it comes; a viewscreen's picture is taken at the end of that frame. */
    @Test
    @DisplayName("the viewscreens are told of the sky at the end of a frame, before their pictures are taken")
    void theViewscreens() throws IOException {
        List<List<String>> ends = new ArrayList<>();
        for (Method method : ViewscreenRenderer.class.getDeclaredMethods()) {
            if (method.getName().startsWith("$jacoco")) {
                continue; // the coverage agent's, which the class file does not have
            }
            List<String> calls = body(ViewscreenRenderer.class, method.getName());
            if (calls.contains("ViewscreenRenderTargets.finishFrame")) {
                ends.add(calls);
            }
        }
        assertEquals(1, ends.size());
        int told = ends.get(0).indexOf("ViewscreenRenderTargets.sky");
        assertTrue(told >= 0 && told < ends.get(0).indexOf("ViewscreenRenderTargets.finishFrame"), ends.toString());
        assertTrue(ends.get(0).contains("WarpClient.frame"), ends.toString());
    }
}
