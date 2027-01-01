package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.model.tractor.TractorEmitterPhase;

/**
 * What one emitter does between the server's words about it: the approved page's timings (tractor handoff, em.js) for
 * its trip and its loss of power, and no jump from one state to the next. One for each emitter in sight, asked once a
 * frame. No Minecraft in it.
 */
final class EmitterMotion {

    /** How long the page takes to open, seconds: the server says how far it is, whatever it takes. */
    private static final double OPENS = 1.8;
    /** How fast strain and heat follow what the server says, parts a second. */
    private static final double FOLLOWS = 6.0;

    private TractorEmitterPhase phase;
    private double since;
    private double last;
    private double open;
    private double openBefore;
    private double strain;
    private double heat;
    private double turned;

    /**
     * What the server says of it now.
     *
     * @param phase what it does
     * @param progress how far through that it is, 0 to 1
     * @param quick whether it is the quick start
     * @param strain 0 to 1
     * @param heat 0 to 1000
     */
    record Told(TractorEmitterPhase phase, double progress, boolean quick, double strain, double heat) {
    }

    /**
     * @param told what the server says
     * @param now the clock, seconds
     */
    GravitonPose.State at(Told told, double now) {
        boolean first = phase == null;
        if (first) {
            last = now;
            open = told.phase().open() ? 1.0 : 0.0;
            strain = told.strain();
            heat = told.heat();
        }
        double passed = Math.max(0.0, Math.min(1.0, now - last));
        last = now;
        if (told.phase() != phase) {
            phase = told.phase();
            since = now;
            openBefore = Math.min(1.0, open);
        }
        double follow = 1.0 - Math.exp(-FOLLOWS * passed);
        strain += (told.strain() - strain) * follow;
        heat += (told.heat() - heat) * follow;
        double q = now - since;
        double opened = -1.0;
        double flicker = 1.0;
        switch (phase) {
            case BOOTING -> {
                open = Math.max(openBefore, told.progress());
                opened = open * OPENS;
            }
            case READY, CHARGING, LATCHING, HOLDING, WARM -> open = Math.min(1.0, open + passed / OPENS);
            case CLOSING -> open = Math.min(openBefore, openBefore * (1.0 - told.progress()));
            case TRIPPED -> {
                open = openBefore * (q < 2.4 ? 1.0 + 0.3 * Math.exp(-q * 5.0) * Math.sin(Math.min(q * 9.0, Math.PI))
                        : 1.0 - BeamFilm.ease(2.4, 3.6, q));
                flicker = q < 0.4 && Math.floor(q * 40.0) % 2.0 == 1.0 ? 0.3 : 1.0;
            }
            case NO_POWER -> {
                open = openBefore * (1.0 - BeamFilm.ease(0.9, 2.8, q));
                flicker = q < 0.6 ? Math.floor(q * 25.0) % 2.0 == 1.0 ? 0.15 : 0.5 : 0.06;
            }
            default -> open = Math.max(0.0, open - passed / OPENS);
        }
        boolean charging = phase == TractorEmitterPhase.CHARGING;
        GravitonPose.State state = new GravitonPose.State(phase == TractorEmitterPhase.BOOTING ? 1.0 : open, opened,
                false, charging, charging ? told.progress() : 0.0, phase.beamOut(), phase == TractorEmitterPhase.WARM,
                strain, heat, phase == TractorEmitterPhase.TRIPPED ? q : -1.0, phase == TractorEmitterPhase.NO_POWER,
                flicker);
        turned += passed * GravitonPose.spin(state);
        return state;
    }

    /** How far its ring has turned, radians. */
    double turned() {
        return turned;
    }

    /** The same with its lights held still, for a viewer who asked for no flashes. */
    static GravitonPose.State calm(GravitonPose.State s) {
        return new GravitonPose.State(s.open(), s.sinceOpened(), s.quick(), s.charging(), s.charge(), s.beam(),
                s.warm(), s.strain(), s.heat(), s.sinceTripped(), s.noPower(), s.noPower() ? 0.06 : 1.0);
    }
}
