package dev.voidcraft.model.hullfield;

import java.util.Objects;

/**
 * One tick of a hull field emitter's or cloaking device's heat (ADR-0148 D7), in the per-component idiom tractor
 * emitters use: heat follows the share of its full draw a component was served, and falls a fixed amount a tick.
 */
public final class HullFieldHeatMath {

    private HullFieldHeatMath() {
    }

    /**
     * One tick of heat.
     *
     * @param heat the component's heat
     * @param drawnFraction the share of its full draw it was served this tick, {@code [0, 1]}
     * @param extraHeat heat added on top (resisting a tractor), non-negative
     * @param ladder its heat ladder
     * @return the next heat, in {@code [0, ceiling]}
     */
    public static int step(int heat, double drawnFraction, int extraHeat, HullFieldHeat ladder) {
        Objects.requireNonNull(ladder, "ladder");
        double fraction = Double.isFinite(drawnFraction) ? Math.max(0.0, Math.min(1.0, drawnFraction)) : 0.0;
        long next = (long) Math.max(0, heat)
                + Math.round(ladder.perTickAtFullDraw() * fraction)
                + Math.max(0, extraHeat)
                - ladder.coolingPerTick();
        return (int) Math.max(0L, Math.min(ladder.ceiling(), next));
    }

    /**
     * Whether a component is tripped: it trips at {@code trip} and stays tripped until under {@code warning}.
     *
     * @param heat its heat after this tick
     * @param wasTripped whether it was tripped before this tick
     * @param ladder its heat ladder
     * @return true while it must stay off
     */
    public static boolean tripped(int heat, boolean wasTripped, HullFieldHeat ladder) {
        Objects.requireNonNull(ladder, "ladder");
        if (heat >= ladder.trip()) {
            return true;
        }
        return wasTripped && heat >= ladder.warning();
    }

    /**
     * Whether a component works at reduced effect.
     *
     * @param heat its heat
     * @param ladder its heat ladder
     * @return true at or above its warning
     */
    public static boolean warm(int heat, HullFieldHeat ladder) {
        Objects.requireNonNull(ladder, "ladder");
        return heat >= ladder.warning();
    }
}
