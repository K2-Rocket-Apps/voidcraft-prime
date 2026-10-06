package dev.voidcraft.model.lifesupport;

import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphere;
import java.util.Objects;

/**
 * What one person breathing costs the compartment they are in (ADR-0107 D5).
 *
 * <p><b>The rate is a calibration, not a physiology.</b> The owner's decision is that one person
 * shut in a sealed {@value #REFERENCE_VOLUME_CELLS}-cell room at the nominal mix, with no life
 * support, has twenty minutes — {@value #REFERENCE_ENDURANCE_TICKS} ticks — before the room crosses
 * {@link Breathability}'s line. Everything else follows from the tuning:
 *
 * <pre>
 *   n_cell  = P_nom / (R · T)                         moles in one cell at nominal pressure
 *   usable  = f_nom − P_min / P_nom                   oxygen share that can go before the line
 *   rate    = n_cell · 36 · usable / 24 000           mol · tick⁻¹ · person⁻¹
 * </pre>
 *
 * <p>With {@link AtmosphereTuning#defaults()} that is {@code 41.574 mol · 36 · (0.2095 − 0.15791)
 * / 24 000 ≈ 3.217e-3 mol·tick⁻¹}: about 77 mol of oxygen over the twenty minutes. A real adult
 * uses roughly a tenth of that; the calibration is deliberately a game's, so that a sealed room is a
 * clock a player can watch run down rather than a day-long one. It is derived rather than written
 * as a literal so a tuning that moves the nominal pressure, mix, temperature, or gas constant keeps
 * the twenty minutes instead of silently changing them. It is also small beside ADR-0034 D3's
 * life-support capacity — one standard unit adds {@code 0.05 mol·tick⁻¹} of oxygen, some fifteen
 * people's worth — so a powered unit holds an occupied room at nominal rather than losing ground.
 *
 * <p><b>Oxygen becomes inert gas; it is not removed.</b> ADR-0034 D1 has two species, and exhaled
 * carbon dioxide is an inert in that model, so one breath swaps an amount of oxygen for an equal
 * amount of inert gas. Respiration's real molar balance is close to one-for-one (a respiratory
 * quotient a little under one), so the room's pressure holds and its oxygen share falls, which is
 * what a sealed cabin actually does. Two consequences follow, and both are wanted: the swap is
 * invisible to ADR-0034 D3's conservation identity, because no mole enters or leaves the room; and
 * a powered unit restores the room through the mechanism it already has — adding oxygen up to the
 * nominal share and scrubbing the excess inert — with nothing new to learn about crew.
 *
 * <p>Pure and stateless; the caller decides who is breathing a room's air and stores the result.
 */
public final class CrewRespiration {

    /** The reference room the rate is calibrated against: a 36-cell cabin. */
    public static final int REFERENCE_VOLUME_CELLS = 36;

    /** How long one person has in the reference room: twenty minutes at twenty ticks a second. */
    public static final int REFERENCE_ENDURANCE_TICKS = 20 * 60 * 20;

    private CrewRespiration() {
    }

    /**
     * The oxygen one person breathes in one server tick under a tuning.
     *
     * <p>A tuning whose nominal mix is already at or below {@link Breathability}'s line leaves no
     * endurance to calibrate against, and answers zero rather than a negative rate: a room that is
     * unbreathable when it is filled needs no breathing to kill, and a negative rate would be a
     * crew that makes oxygen.
     *
     * @param tuning the gas policy the room was filled under
     * @return moles of oxygen per person per tick, finite and not negative
     */
    public static double oxygenMolesPerTick(AtmosphereTuning tuning) {
        Objects.requireNonNull(tuning, "tuning");
        double referenceMoles = tuning.nominalMolesPerCell() * REFERENCE_VOLUME_CELLS;
        double lineShare = Breathability.MIN_OXYGEN_PARTIAL_PRESSURE_PASCALS
                / tuning.nominalPressurePascals();
        double usableShare = tuning.nominalOxygenFraction() - lineShare;
        if (!(usableShare > 0.0)) {
            return 0.0;
        }
        return referenceMoles * usableShare / REFERENCE_ENDURANCE_TICKS;
    }

    /**
     * One tick of {@code breathers} people breathing a room's air.
     *
     * @param room the room's current gas
     * @param breathers how many people are breathing it, not negative
     * @param tuning the gas policy the rate is derived from
     * @return the gas after the breath; {@code room} itself when nobody breathes or there is no
     *     oxygen left to take. Oxygen never goes below zero: a crowd in a nearly spent room takes
     *     what is there and no more
     */
    public static CompartmentAtmosphere breathe(
            CompartmentAtmosphere room, int breathers, AtmosphereTuning tuning) {
        Objects.requireNonNull(room, "room");
        if (breathers < 0) {
            throw new IllegalArgumentException(
                    "breathers must not be negative, got " + breathers);
        }
        double wanted = breathers * oxygenMolesPerTick(tuning);
        double consumed = Math.min(wanted, room.oxygenMoles());
        if (!(consumed > 0.0)) {
            return room;
        }
        // Taking exactly what is there leaves exactly +0.0, never a rounding residue below zero
        // and never the negative zero CompartmentAtmosphere refuses.
        double oxygen = consumed == room.oxygenMoles() ? 0.0 : room.oxygenMoles() - consumed;
        return new CompartmentAtmosphere(oxygen, room.inertMoles() + consumed);
    }
}
