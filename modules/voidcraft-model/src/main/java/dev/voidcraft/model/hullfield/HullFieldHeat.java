package dev.voidcraft.model.hullfield;

/**
 * The heat ladder of a hull field emitter or a cloaking device (ADR-0148), in the per-component idiom tractor
 * emitters use ({@code TractorPowerHeatMath}): heat rises with the share of its full draw a component is served,
 * falls by a fixed amount every tick, and the ladder decides what the component may still do.
 *
 * <p>Every class is tuned so that drawing its full power never heats it by itself: its draw's heat is at most what it
 * sheds. What heats a component is what the system adds on top ({@code HullFieldSystem}): an emitter overcharged at
 * power level 4 while it restores charge, the energy its plating absorbs, and the tractor force it resists; a cloaking
 * device driven above its clean load. Sustained punishment trips it; ordinary running does not.
 *
 * <p>Heat is an integer in {@code [0, ceiling]}. At or above {@link #warning()} a component works at reduced effect
 * (slower regeneration, less stealth stability). At {@link #trip()} it shuts itself off and stays off until it has
 * cooled back under {@link #warning()}.
 *
 * @param perTickAtFullDraw heat gained in a tick served its whole full draw
 * @param coolingPerTick heat shed every tick
 * @param warning the reduced-effect threshold
 * @param trip the shut-off threshold
 * @param ceiling the most heat a component can hold
 */
public record HullFieldHeat(int perTickAtFullDraw, int coolingPerTick, int warning, int trip, int ceiling) {

    public HullFieldHeat {
        if (perTickAtFullDraw < 0 || coolingPerTick < 0) {
            throw new IllegalArgumentException("heat rates must not be negative");
        }
        if (!(0 < warning && warning < trip && trip <= ceiling)) {
            throw new IllegalArgumentException(
                    "heat thresholds must satisfy 0 < warning < trip <= ceiling, got "
                            + warning + "/" + trip + "/" + ceiling);
        }
    }
}
