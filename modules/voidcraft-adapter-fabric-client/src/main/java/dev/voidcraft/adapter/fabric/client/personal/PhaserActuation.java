package dev.voidcraft.adapter.fabric.client.personal;

/** Analytical actuator travel in mesh units. All time samples include the partial client tick. */
record PhaserActuation(double slide, double open, double turn, double flash) {
    static PhaserActuation sample(double age, double energy, double heat, double tripped, boolean rifle) {
        double t = Math.max(0, age);
        double impact = Math.min(1, energy) * smooth(t / .8);
        double travel = impact * (1 - smooth((t - .8) / (rifle ? 6 : 4)));
        double pressure = impact * (1 - smooth((t - 2) / 6));
        double vent = Math.max(Math.max(.48 * pressure, smooth(tripped)), smooth((heat - .25) / .65));
        // Sixfold symmetry returns the rotor to its rest orientation after the shot.
        double turn = 60 * smooth(t / (rifle ? 8 : 6));
        return new PhaserActuation((rifle ? .84 : .63) * travel, vent, turn, impact * Math.exp(-t / 2.7));
    }

    private static double smooth(double t) {
        double u = Math.max(0, Math.min(1, t));
        return u * u * (3 - 2 * u);
    }
}
