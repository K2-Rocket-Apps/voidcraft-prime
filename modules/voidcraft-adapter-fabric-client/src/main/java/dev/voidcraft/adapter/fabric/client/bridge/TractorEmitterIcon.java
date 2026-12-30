package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.model.tractor.TractorEmitterPhase;

/**
 * A Graviton emitter from above, small: its plate, its four arms, its ring and its core, as it stands in each state.
 * The state shows in the shape, so that it is told apart without its colour.
 */
final class TractorEmitterIcon {

    static final int COLD = 0x5E8CA8;
    static final int BLUE = 0x6BB8FF;
    static final int WHITE = 0xE6F4FF;
    static final int READY = 0x6CFFA8;
    static final int WARM = 0xB792FF;
    static final int AMBER = 0xFFA33C;
    static final int RED = 0xFF5040;
    static final int DEAD = 0x56646E;

    private static final double TURN = 2.0 * Math.PI;
    /** Under this many units it is a dot in a row, with only what tells the states apart. */
    private static final double SMALL = 8.0;

    private TractorEmitterIcon() {
    }

    /**
     * @param phase what it does
     * @param progress how far through that, 0 to 1
     * @param strain 0 to 1
     * @param heat 0 to 1
     */
    record Look(TractorEmitterPhase phase, double progress, double strain, double heat) {
    }

    /** The colour of a state: its ring's, its word's and its beam's. */
    static int colour(TractorEmitterPhase phase, double strain) {
        return switch (phase) {
            case COLD, CLOSING -> COLD;
            case BOOTING, CHARGING, LATCHING -> BLUE;
            case READY -> READY;
            case HOLDING -> strain >= 0.75 ? RED : strain >= 0.5 ? AMBER : BLUE;
            case WARM -> WARM;
            case TRIPPED -> RED;
            case NO_POWER, OFFLINE -> DEAD;
        };
    }

    private static double open(Look look) {
        return switch (look.phase()) {
            case BOOTING -> look.progress();
            case CLOSING -> 1.0 - look.progress();
            case READY, CHARGING, LATCHING, HOLDING, WARM, TRIPPED -> 1.0;
            case NO_POWER -> 0.35;
            case COLD, OFFLINE -> 0.0;
        };
    }

    /**
     * @param r how far it reaches from its middle, units; nothing is drawn further out
     * @param t the clock, seconds
     * @param calm whether it holds still
     */
    static void draw(HoloInk ink, double x, double y, double r, Look look, double t, boolean calm) {
        double now = calm ? 0.0 : t;
        TractorEmitterPhase phase = look.phase();
        int colour = colour(phase, look.strain());
        boolean dead = phase == TractorEmitterPhase.OFFLINE || phase == TractorEmitterPhase.NO_POWER;
        double open = open(look);
        double ring = r * 0.93;
        ink.additive();
        if (r >= SMALL) {
            body(ink, x, y, r, colour, open, dead);
        } else if (open > 0.0) {
            ink.bloom(x, y, r * (0.4 + 0.5 * open), colour, dead ? 0.15 : 0.5);
        }
        switch (phase) {
            case OFFLINE -> {
                ink.ring(x, y, ring, colour, 0.35, 0.6);
                ink.line(x - ring * 0.7, y + ring * 0.7, x + ring * 0.7, y - ring * 0.7, colour, 0.9, 0.9);
            }
            case COLD -> ink.ring(x, y, ring, colour, 0.4, 0.6);
            case NO_POWER -> {
                for (int i = 0; i < 6; i++) {
                    ink.arc(x, y, ring, i * TURN / 6.0, (i + 0.5) * TURN / 6.0, colour, 0.7, 0.7);
                }
            }
            case BOOTING, CLOSING -> progress(ink, x, y, ring, open, colour, 1.0);
            case READY -> {
                ink.ring(x, y, ring, colour, 0.9, 0.9);
                ink.ring(x, y, ring * 0.45, colour, 0.8, 0.7);
            }
            case CHARGING -> {
                progress(ink, x, y, ring, look.progress(), WHITE, 1.4);
                double in = fraction(now * 1.6);
                for (int i = 0; i < 4; i++) {
                    double a = (i + 0.5) * TURN / 4.0;
                    double from = ring * (0.85 - 0.45 * in);
                    double to = from - ring * 0.18;
                    ink.line(x + Math.cos(a) * from, y + Math.sin(a) * from, x + Math.cos(a) * to,
                            y + Math.sin(a) * to, WHITE, 0.4 + 0.6 * in, 0.8);
                }
                ink.bloom(x, y, r * (0.3 + 0.5 * look.progress()), WHITE, 0.5 + 0.5 * look.progress());
            }
            case LATCHING -> {
                beam(ink, x, y, r, colour, now);
                progress(ink, x, y, ring, look.progress(), colour, 1.4);
            }
            case HOLDING -> {
                beam(ink, x, y, r, colour, now);
                ink.ring(x, y, ring, colour, 0.35, 0.7);
                if (look.strain() > 0.0) {
                    progress(ink, x, y, ring, look.strain(), colour, 1.8);
                }
            }
            case WARM -> {
                // What is left of the window runs out against the clock.
                ink.arc(x, y, ring, -TURN / 4.0 - TURN * (1.0 - look.progress()), -TURN / 4.0, colour, 1.0, 1.2);
                ink.bloom(x, y, r * 0.45, colour, 0.7);
            }
            case TRIPPED -> {
                double puff = fraction(now * 0.7);
                ink.ring(x, y, ring, colour, 0.8, 0.9);
                double a = r * 0.34;
                ink.line(x - a, y - a, x + a, y + a, colour, 1.0, 1.1);
                ink.line(x - a, y + a, x + a, y - a, colour, 1.0, 1.1);
                if (r >= SMALL) {
                    ink.ring(x, y, ring * (0.45 + 0.5 * puff), AMBER, 0.5 * (1.0 - puff), 1.0);
                }
            }
        }
        if (r >= SMALL && open > 0.6 && !dead && phase != TractorEmitterPhase.TRIPPED) {
            double turned = now * (phase == TractorEmitterPhase.CHARGING ? 9.0 : phase.beamOut() ? 5.0 : 1.2);
            for (int i = 0; i < 3; i++) {
                ink.arc(x, y, r * 0.29, turned + i * TURN / 3.0, turned + (i + 0.62) * TURN / 3.0, WHITE, 0.75, 0.7);
            }
        }
    }

    /** The plate, and four arms that fold in over the core or stand out round it. */
    private static void body(HoloInk ink, double x, double y, double r, int colour, double open, boolean dead) {
        double lit = dead ? 0.35 : 0.55 + 0.45 * open;
        double side = r * 0.62;
        double cut = r * 0.2;
        double[] plate = {x - side + cut, y - side, x + side - cut, y - side, x + side, y - side + cut, x + side,
            y + side - cut, x + side - cut, y + side, x - side + cut, y + side, x - side, y + side - cut, x - side,
            y - side + cut};
        ink.polygon(plate, colour, 0.1 * lit);
        for (int i = 0; i < 8; i++) {
            int j = (i + 1) % 8;
            ink.hair(plate[i * 2], plate[i * 2 + 1], plate[j * 2], plate[j * 2 + 1], colour, 0.6 * lit);
        }
        for (int i = 0; i < 4; i++) {
            double a = (i + 0.5) * TURN / 4.0;
            double c = Math.cos(a);
            double s = Math.sin(a);
            double foot = r * 0.74;
            double tip = r * (0.14 + 0.32 * open);
            double half = r * 0.075;
            ink.polygon(new double[] {x + c * foot - s * half, y + s * foot + c * half, x + c * foot + s * half,
                y + s * foot - c * half, x + c * tip + s * half * 0.6, y + s * tip - c * half * 0.6,
                x + c * tip - s * half * 0.6, y + s * tip + c * half * 0.6}, colour, 0.75 * lit);
            if (open > 0.0 && !dead) {
                ink.bloom(x + c * tip, y + s * tip, r * 0.13, WHITE, 0.8 * open);
            }
        }
        ink.bloom(x, y, r * (0.16 + 0.3 * open), colour, dead ? 0.15 : 0.35 + 0.35 * open);
    }

    /** The beam comes straight up at whoever looks: a white middle, and rings running out from it. */
    private static void beam(HoloInk ink, double x, double y, double r, int colour, double now) {
        ink.bloom(x, y, r * 0.75, colour, 0.75);
        ink.bloom(x, y, r * 0.3, WHITE, 1.0);
        for (int i = 0; i < 2; i++) {
            double out = fraction(now * 0.9 + i * 0.5);
            ink.ring(x, y, r * (0.3 + 0.6 * out), colour, 0.8 * (1.0 - out), 0.8);
        }
    }

    private static void progress(HoloInk ink, double x, double y, double r, double part, int colour, double width) {
        ink.ring(x, y, r, colour, 0.2, 0.6);
        if (part > 0.0) {
            ink.arc(x, y, r, -TURN / 4.0, -TURN / 4.0 + TURN * Math.min(1.0, part), colour, 1.0, width);
        }
    }

    private static double fraction(double number) {
        return number - Math.floor(number);
    }
}
