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

    }
}
