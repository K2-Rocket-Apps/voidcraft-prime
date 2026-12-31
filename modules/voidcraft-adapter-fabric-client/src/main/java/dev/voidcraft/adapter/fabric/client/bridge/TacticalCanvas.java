package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.voidcraft.adapter.fabric.client.graphics.RecoverableRenderTarget;
import java.util.ArrayDeque;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

/** The demo samples a fractional desktop unit on an integer grid before presenting the frame. */
final class TacticalCanvas {
    record Size(int width, int height, double scale) {
    }

    static Size size(int width, int height) {
        double unit = Math.min(width / 600., height / 280.);
        double whole = Math.floor(unit + .02);
        int samples = Math.min(4, (int) Math.round(unit));
        // Keep the native path on narrow screens, whole units and when scaling would lose resolution.
        if (width <= height * 1.12 || unit < 1.34 || unit <= whole * 1.32 || samples <= unit) {
            return new Size(width, height, 1);
        }
        double scale = samples / unit;
        return new Size((int) Math.ceil(width * scale), (int) Math.ceil(height * scale), scale);
    }

    record Clip(int left, int top, int right, int bottom) {
        int width() {
            return Math.max(0, right - left);
        }

        int height() {
            return Math.max(0, bottom - top);
        }

        Clip intersect(Clip inner) {
            return new Clip(Math.max(left, inner.left), Math.max(top, inner.top),
                    Math.min(right, inner.right), Math.min(bottom, inner.bottom));
        }
    }

    private final ArrayDeque<Clip> clips = new ArrayDeque<>();
    private RenderTarget target;
    private Size failed;
    private double pixels;

    void clip(double x, double y, double w, double h) {
        Clip next = new Clip(pixel(x), pixel(y), pixel(x + w), pixel(y + h));
        clips.push(clips.isEmpty() ? next : clips.peek().intersect(next));
        applyClip();
    }

    private int pixel(double coord) {
        return (int) Math.round(coord * pixels);
    }

    void unclip() {
        clips.pop();
        applyClip();
    }

    private void applyClip() {
        if (clips.isEmpty()) {
            RenderSystem.disableScissor();
        } else {
            Clip c = clips.peek();
            RenderSystem.enableScissor(c.left(), target.height - c.bottom(), c.width(), c.height());
        }
    }

    void release() {
        if (target != null) {
            RecoverableRenderTarget.destroy(target);
            target = null;
        }
        failed = null;
    }

    boolean begin(Minecraft client, HoloPen pen) {
        RenderTarget main = client.getMainRenderTarget();
        Size size = size(main.width, main.height);
        if (target != null && (target.width != size.width() || target.height != size.height())) {
            release();
        }
        if (size.scale() == 1 || size.equals(failed) || main.width != client.getWindow().getWidth()
                || main.height != client.getWindow().getHeight()
                || GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING) != main.frameBufferId
                || GL11.glIsEnabled(GL11.GL_SCISSOR_TEST)) {
            return false;
        }
        if (target == null) {
            try {
                target = RecoverableRenderTarget.create(size.width(), size.height());
            } catch (RuntimeException | OutOfMemoryError unavailable) {
                failed = size;
                return false;
            }
        }
        target.bindWrite(true);
        // CAMERA can look through the operator's eyes. Keep the original backdrop on every page.
        copy(main, target);
        target.bindWrite(true);
        RenderSystem.depthMask(true);
        RenderSystem.clearDepth(1);
        RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX);
        pixels = size.scale() / pen.px;
        pen.canvas(this, pixels);
        return true;
    }

    void present(Minecraft client) {
        RenderTarget main = client.getMainRenderTarget();
        try {
            if (!clips.isEmpty()) {
                clips.clear();
                RenderSystem.disableScissor();
            }
            copy(target, main);
        } finally {
            main.bindWrite(true);
        }
    }

    private static void copy(RenderTarget from, RenderTarget to) {
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, from.frameBufferId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, to.frameBufferId);
        GL30.glBlitFramebuffer(0, 0, from.width, from.height, 0, 0, to.width, to.height,
                GL11.GL_COLOR_BUFFER_BIT, GL11.GL_LINEAR);
    }
}
