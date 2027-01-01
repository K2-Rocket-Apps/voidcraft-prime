package dev.voidcraft.model.tractor;

import dev.voidcraft.model.power.ThermalAlarmLevel;
import java.util.Objects;

/**
 * What an engaged tractor emitter draws, and how it heats (ADR-0072 D5).
 *
 * <p><b>Power is declared from the command, never from the force.</b> The demand is
 * {@code W = base + strengthW · s · (0.5 + 0.5·L/R)}, scaled by the class's power multiplier: the
 * crew's strength setting and the length the link had last tick. It is declared in P3 and the force
 * cap reads the share P5 served in P6, so there is no loop by which a stronger pull asks for more
 * power in the same tick that would buy a stronger pull. At the standard class this is 40–240 W: a
 * beam weapon charges at 200 W, and a sandbox reactor core gives 450 W.
 *
 * <p><b>Heat follows the delivered force.</b> An emitter gains {@code heatPerTickAtFullForce · |F|/F_max}
 * and sheds {@code heatCoolingPerTick} every tick, and its radiators shed more as it heats: from nothing more at its
 * warning to as much again just under its damage heat, and nothing more past it (tractor v2, 31 December). So any load
 * under {@code 2·cooling / heatPerTickAtFullForce} of its full force (60% at the shared behaviour) settles in the
 * warning band however long it is held, and a heavier one climbs past the damage heat and trips as before: an
 * ordinary tow, reel or push never wrecks its own emitter, a beam holding too much or fighting engines still does.
 * Past the damage threshold it loses a health point a
 * tick (committed in P8, never in the P6 solve), and at its trip it lets go as
 * {@code EMITTER_OVERHEATED} and refuses to engage until it has cooled back under its warning.
 */
public final class TractorPowerHeatMath {

    private TractorPowerHeatMath() {
    }

    /**
     * The watts an engaged emitter declares.
     *
     * @param tuning the emitter's class
     * @param strengthPermille the crew's strength setting, 0..1000
     * @param lengthMetres last tick's beam length, or zero before a latch
     * @return the demand, in whole watts, rounded up
     */
    public static int demandWatts(TractorTuning tuning, int strengthPermille, double lengthMetres) {
        Objects.requireNonNull(tuning, "tuning");
        TractorBehaviour behaviour = tuning.behaviour();
        double strength = Math.max(0, Math.min(1000, strengthPermille)) / 1000.0;
        double reach = Double.isFinite(lengthMetres)
                ? Math.max(0.0, Math.min(1.0, lengthMetres / tuning.rangeMetres()))
                : 1.0;
        double watts = behaviour.basePowerWatts()
                + behaviour.strengthPowerWatts() * strength * (0.5 + 0.5 * reach);
        return (int) Math.ceil(watts * tuning.powerMultiplierPermille() / 1000.0);
    }

    /**
     * The share of its demand an emitter was served.
     *
     * @param servedWatts what P5 gave it
     * @param demandWatts what it declared
     * @return a fraction in {@code [0, 1]}; zero when nothing was declared
     */
    public static double servedFraction(int servedWatts, int demandWatts) {
        if (demandWatts <= 0 || servedWatts <= 0) {
            return 0.0;
        }
        return Math.min(1.0, (double) servedWatts / demandWatts);
    }

    /**
     * Whether a served share counts as under-powered for {@code POWER_LOST}.
     *
     * @param servedFraction the share served
     * @param behaviour the shared behaviour
     * @return true below {@code powerLostServedPermille}
     */
    public static boolean underPowered(double servedFraction, TractorBehaviour behaviour) {
        return servedFraction * 1000.0 < behaviour.powerLostServedPermille();
    }

    /**
     * One tick of heat.
     *
     * @param heat the emitter's heat
     * @param deliveredForceFraction {@code |F| / F_max} this tick, 0..1
     * @param behaviour the shared behaviour
     * @return the next heat, in {@code [0, heatCeiling]}
     */
    public static double heatStep(double heat, double deliveredForceFraction, TractorBehaviour behaviour) {
        Objects.requireNonNull(behaviour, "behaviour");
        double fraction = Double.isFinite(deliveredForceFraction)
                ? Math.max(0.0, Math.min(1.0, deliveredForceFraction))
                : 1.0;
        double next = heat + behaviour.heatPerTickAtFullForce() * fraction - coolingPerTick(heat, behaviour);
        return Math.max(0.0, Math.min(behaviour.heatCeiling(), next));
    }

    /**
     * What an emitter sheds in a tick at a heat: {@code heatCoolingPerTick}, plus as much again in proportion as its
     * heat runs from its warning to its damage heat, and nothing more at or past the damage heat, where its
     * radiators are spent.
     *
     * @param heat the emitter's heat
     * @param behaviour the shared behaviour
     * @return the heat shed this tick
     */
    public static double coolingPerTick(double heat, TractorBehaviour behaviour) {
        double idle = behaviour.heatCoolingPerTick();
        if (!(heat >= behaviour.heatWarning()) || heat >= behaviour.heatDamage()) {
            return idle;
        }
        double band = behaviour.heatDamage() - behaviour.heatWarning();
        return idle * (1.0 + (heat - behaviour.heatWarning()) / band);
    }

    /**
     * Whether an emitter is tripped: at or past its trip, or tripped earlier and not yet cooled to
     * {@link TractorTuning#TRIP_RESET_HEAT} (tractor v2's lockout, the owner's default 300): the hysteresis that
     * stops it re-engaging a tick after it let go.
     *
     * @param heat the emitter's heat
     * @param wasTripped whether it was tripped before
     * @param behaviour the shared behaviour
     * @return whether it is tripped now
     */
    public static boolean tripped(double heat, boolean wasTripped, TractorBehaviour behaviour) {
        return heat >= behaviour.heatTrip() || (wasTripped && heat > TractorTuning.TRIP_RESET_HEAT);
    }

    /**
     * Whether heat costs the emitter a health point this tick.
     *
     * @param heat the emitter's heat
     * @param behaviour the shared behaviour
     * @return true at or past the damage threshold
     */
    public static boolean damaging(double heat, TractorBehaviour behaviour) {
        return heat >= behaviour.heatDamage();
    }

    /**
     * The alarm an emitter's heat reads as.
     *
     * @param heat the emitter's heat
     * @param tripped whether it is tripped
     * @param behaviour the shared behaviour
     * @return {@code DAMAGING} past the damage threshold, {@code CRITICAL} while tripped,
     *     {@code WARNING} past the warning, {@code NOMINAL} otherwise
     */
    public static ThermalAlarmLevel alarmOf(double heat, boolean tripped, TractorBehaviour behaviour) {
        if (damaging(heat, behaviour)) {
            return ThermalAlarmLevel.DAMAGING;
        }
        if (tripped) {
            return ThermalAlarmLevel.CRITICAL;
        }
        return heat >= behaviour.heatWarning() ? ThermalAlarmLevel.WARNING : ThermalAlarmLevel.NOMINAL;
    }

    /**
     * The heat as written back to the component: rounded down to a whole quantum, so a warm emitter
     * does not rewrite its component every tick.
     *
     * @param heat the live heat
     * @param behaviour the shared behaviour
     * @return the persisted heat
     */
    public static int quantised(double heat, TractorBehaviour behaviour) {
        int quantum = behaviour.heatQuantum();
        int whole = (int) Math.floor(Math.max(0.0, heat));
        return whole - whole % quantum;
    }
}
