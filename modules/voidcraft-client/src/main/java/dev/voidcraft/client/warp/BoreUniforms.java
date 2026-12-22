package dev.voidcraft.client.warp;

/**
 * Hands one frame of Boreshot to the {@code warp_sky} shader: every uniform it has, by name, once. The list is here,
 * apart from the drawing, so that a test can hold it against the shader's own files without a graphics card.
 */
public final class BoreUniforms {

    /** Where the numbers go. An array is only lent: copy it before returning. */
    public interface Sink {

        /** A whole number. */
        void whole(String name, int value);

        /** A number. */
        void number(String name, float value);

        /** Two, three or four numbers. */
        void numbers(String name, float[] values);

        /** A 3 by 3 matrix, column by column. */
        void matrix(String name, float[] columns);
    }

    private BoreUniforms() {
    }

    /**
     * @param frame what the conductor says
     * @param view this picture's view
     * @param look how the picture is drawn
     * @param to where the uniforms go
     */
    public static void write(WarpConductor.Frame frame, BoreView view, WarpSkyLook look, Sink to) {
        to.matrix("uRays", view.rays);
        to.number("uPix", view.pixel);
        to.whole("uSteps", look.steps());
        to.number("uFast", look.fast() ? 1 : 0);
        to.whole("uK0", frame.row);
        to.number("uZf", frame.rowShare);
        to.number("uLz", frame.rowLength);
        to.number("uR", frame.halfWidth);
        to.number("uOpen", frame.thrownOpen);
        to.numbers("uWave", frame.wave);
        to.number("uPlace", frame.placed);
        to.whole("uEnd", frame.lastRow);
        to.number("uGap", frame.gap);
        to.number("uRoll", frame.roll);
        to.number("uTime", frame.time);
        to.number("uCalm", frame.calm);
        to.number("uEmg", frame.distress);
        to.number("uFog", frame.fog);
        to.number("uDeep", frame.deep);
        to.number("uVoid", frame.blackout);
        to.numbers("uColF", frame.ahead);
        to.numbers("uColG", frame.grooves);
        to.numbers("uColS", frame.abeam);
        to.numbers("uColA", frame.astern);
        to.number("uMuz", frame.muzzle);
        to.number("uHalo", frame.halo);
        to.number("uCore", frame.core);
        to.number("uMuzS", frame.muzzleSize);
        to.numbers("uAim", frame.aim);
        to.number("uGrv", frame.grooveLight);
        to.number("uPulse", frame.pulse);
        to.number("uLit", frame.litRow);
        to.number("uHeat", frame.heat);
        to.number("uTrace", frame.tracers);
        to.number("uTraceT", frame.tracerTravel);
        to.number("uFlash", frame.flash);
        to.numbers("uFront", frame.front);
        to.number("uRim", frame.rim);
        to.number("uExpo", frame.exposure);
        to.number("uAlpha", frame.alpha);
        to.number("uDebris", frame.debris);
        to.number("uDebrisT", frame.debrisFlight);
    }
}
