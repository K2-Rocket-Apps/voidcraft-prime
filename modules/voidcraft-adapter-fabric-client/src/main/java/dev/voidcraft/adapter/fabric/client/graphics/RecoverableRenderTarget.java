package dev.voidcraft.adapter.fabric.client.graphics;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.IntBuffer;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;

/** Allocates in stages so a failed framebuffer creation can release partially created GL objects. */
public final class RecoverableRenderTarget extends RenderTarget {
    private RecoverableRenderTarget() {
        super(true);
    }

    /** Destroys a target while preserving the surrounding rendering pass. */
    public static void destroy(RenderTarget target) {
        State state = State.capture().without(target);
        try {
            target.destroyBuffers();
        } finally {
            state.restore();
        }
    }

    public static RenderTarget create(int width, int height) {
        RenderSystem.assertOnRenderThread();
        State state = State.capture();
        RecoverableRenderTarget target = new RecoverableRenderTarget();
        try {
            target.resize(width, height, Minecraft.ON_OSX);
            return target;
        } catch (RuntimeException | OutOfMemoryError failure) {
            try {
                target.destroyBuffers();
            } catch (RuntimeException | OutOfMemoryError cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        } finally {
            state.restore();
        }
    }

    private record State(int draw, int read, int x, int y, int width, int height, int texture, boolean depth,
            boolean depthWrite, double clearDepth, float red, float green, float blue, float alpha) {
        static State capture() {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                IntBuffer viewport = stack.mallocInt(4);
                GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
                java.nio.FloatBuffer clear = stack.mallocFloat(4);
                GL11.glGetFloatv(GL11.GL_COLOR_CLEAR_VALUE, clear);
                return new State(GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING),
                        GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING), viewport.get(0), viewport.get(1),
                        viewport.get(2), viewport.get(3), GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D),
                        GL11.glIsEnabled(GL11.GL_DEPTH_TEST), GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK),
                        GL11.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE),
                        clear.get(0), clear.get(1), clear.get(2), clear.get(3));
            }
        }

        State without(RenderTarget target) {
            int framebuffer = target.frameBufferId;
            int color = target.getColorTextureId();
            int depthTexture = target.getDepthTextureId();
            return new State(draw == framebuffer ? 0 : draw, read == framebuffer ? 0 : read, x, y, width, height,
                    texture == color || texture == depthTexture ? 0 : texture, depth, depthWrite, clearDepth,
                    red, green, blue, alpha);
        }

        void restore() {
            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
            RenderSystem.viewport(x, y, width, height);
            GlStateManager._bindTexture(texture);
            RenderSystem.depthMask(depthWrite);
            RenderSystem.clearDepth(clearDepth);
            RenderSystem.clearColor(red, green, blue, alpha);
            if (depth) {
                RenderSystem.enableDepthTest();
            } else {
                RenderSystem.disableDepthTest();
            }
        }
    }
}
