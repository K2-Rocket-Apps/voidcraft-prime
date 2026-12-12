package dev.voidcraft.adapter.fabric.client.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import java.util.Objects;
import net.minecraft.client.Minecraft;

/**
 * Which world render is running right now: the player's own ({@link Kind#MAIN}) or a nested one into
 * a Voidcraft-owned target ({@link Kind#SECONDARY}, the viewscreen's exterior pass today), and the
 * size of the target it draws into.
 *
 * <p>ADR-0060 D4 names this pass kind as the first thing every world-render hook must be able to
 * ask. It is the one place the question is answered: the viewscreen enters and leaves it around its
 * nested {@code LevelRenderer.renderLevel}, the client mixins read it to keep that nested pass off the
 * main framebuffer, and a world-effect renderer reads it where it needs the height of what it is
 * drawing into rather than the height of the window.
 *
 * <p>Render thread only. A secondary pass never nests inside another: entering while one is active
 * is refused rather than silently stacked, because the main-target redirect would then point at the
 * wrong image.
 */
public final class RenderPass {

    /** The two kinds of world render ADR-0060 D4 distinguishes. */
    public enum Kind {

        /** The player's own view into Minecraft's main framebuffer. */
        MAIN,

        /** A nested world render into a Voidcraft-owned target, such as a viewscreen's. */
        SECONDARY
    }

    private static RenderTarget secondaryTarget;

    private RenderPass() {
    }

    /** @return which world render is running */
    public static Kind kind() {
        return secondaryTarget == null ? Kind.MAIN : Kind.SECONDARY;
    }

    /** @return whether a nested render into a Voidcraft-owned target is running */
    public static boolean secondary() {
        return secondaryTarget != null;
    }

    /**
     * The target a secondary pass draws into, which {@code Minecraft.getMainRenderTarget} answers with
     * for the duration of that pass (see the client mixins).
     *
     * @return the active secondary target, or null during the main render
     */
    public static RenderTarget secondaryTarget() {
        return secondaryTarget;
    }

    /**
     * The height, in real pixels, of the image the current world render draws into: the secondary
     * target's during a nested pass, the window's framebuffer otherwise. A hook that sizes something in
     * screen pixels reads this, so a viewscreen is not drawn as though it were the whole window.
     *
     * @return pixels, positive
     */
    public static int viewportHeightPixels() {
        RenderTarget target = secondaryTarget;
        if (target != null) {
            return target.viewHeight;
        }
        return Minecraft.getInstance().getWindow().getHeight();
    }

    /**
     * Marks a secondary pass as running into a target.
     *
     * @param target the Voidcraft-owned target the nested pass draws into
     * @throws IllegalStateException if a secondary pass is already running
     */
    public static void enterSecondary(RenderTarget target) {
        Objects.requireNonNull(target, "target");
        if (secondaryTarget != null) {
            throw new IllegalStateException("a secondary world render is already running");
        }
        secondaryTarget = target;
    }

    /** Ends the running secondary pass; the main render is current again. */
    public static void exitSecondary() {
        secondaryTarget = null;
    }
}
