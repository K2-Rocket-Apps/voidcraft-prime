package dev.voidcraft.client.warp;

import dev.voidcraft.client.warp.WarpOutsideConductor.Card;
import dev.voidcraft.client.warp.WarpOutsideConductor.Frame;

/**
 * Hands one ship going to warp to the {@code warp_cubes} and {@code warp_cards} shaders: every uniform they have, by
 * name, once a draw. The lists are here, apart from the drawing, so that a test can hold them against the shaders' own
 * files without a graphics card.
 */
public final class OutsideUniforms {

    /** Samples through a box of light, and with fast graphics. */
    public static final int STEPS = 12;
    public static final int FAST_STEPS = 6;

    /** Nearer than this to the eye the shot lights nothing, metres: the room a viewer stands in keeps its own light. */
    private static final float NEAR = 7;

    private OutsideUniforms() {
    }

    /**
     * What {@code warp_cubes} needs.
     *
     * @param frame the picture
     * @param view how it lies in this view
     * @param sunlight the star's light, linear RGB
     * @param to where the uniforms go
     */
    public static void cubes(Frame frame, OutsideView view, float[] sunlight, BoreUniforms.Sink to) {
        to.number("uT", frame.seconds);
        to.number("uBuild", frame.built);
        to.number("uLock", frame.locked);
        to.number("uArr", frame.arriving);
        to.number("uCalm", frame.calm);
        to.number("uEmg", frame.distress);
        to.number("uFade", frame.fade);
        to.numbers("uSize", frame.size);
        to.numbers("uSunD", view.sun);
        to.numbers("uSunC", sunlight);
        to.numbers("uColF", frame.shotColour);
        to.numbers("uColG", frame.grooves);
        to.numbers("uColS", frame.shade);
        to.numbers("uColC", frame.cooled);
        to.number("uGlow", frame.glow);
        to.number("uShot", frame.shot);
        to.number("uPixW", view.pixel);
        to.numbers("uDoor", frame.door);
        view(view, to);
    }

    /**
     * What {@code warp_cards} needs.
     *
     * @param card one shape of light
     * @param view how its ship lies in this view
     * @param steps {@link #STEPS} or {@link #FAST_STEPS}
     * @param to where the uniforms go
     */
    public static void card(Card card, OutsideView view, int steps, BoreUniforms.Sink to) {
        to.whole("uKind", card.kind);
        to.numbers("uB0", card.from);
        to.numbers("uB1", card.to);
        to.numbers("uCol", card.colour);
        to.numbers("uA", card.amounts);
        to.numbers("uRight", view.right);
        to.numbers("uUp", view.up);
        to.whole("uSteps", steps);
        view(view, to);
    }

    /**
     * What {@code warp_shine} needs: the shot's light on whatever is near her.
     *
     * @param frame the picture
     * @param view how it lies in this view
     * @param width the picture's width, pixels
     * @param height its height
     * @param to where the uniforms go
     */
    public static void shine(Frame frame, OutsideView view, int width, int height, BoreUniforms.Sink to) {
        to.numbers("uPixel", new float[] {1f / width, 1f / height});
        to.numbers("uBackX", view.backX);
        to.numbers("uBackY", view.backY);
        to.numbers("uBackW", view.backW);
        to.numbers("uLight", frame.light);
        to.numbers("uLightAt", new float[] {0, 0, frame.lightAt, frame.lightReach});
        to.numbers("uNear", new float[] {NEAR / frame.scale, 2 * NEAR / frame.scale});
        view(view, to);
    }

    private static void view(OutsideView view, BoreUniforms.Sink to) {
        to.numbers("uEye", view.eye);
        to.numbers("uRowX", view.rowX);
        to.numbers("uRowY", view.rowY);
        to.numbers("uRowW", view.rowW);
        to.numbers("uDepth", view.depth);
    }
}
