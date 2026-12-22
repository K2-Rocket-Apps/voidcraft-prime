package dev.voidcraft.model.environment;

import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Per-ship environmental state and the sample budget.
 *
 * <p>One book is the server's memory for every ship it still remembers. A tick asks
 * {@link #due(List, long, EnvironmentTuning)} for at most {@code shipsPerTick} ships whose last
 * sample is at least {@code sampleIntervalTicks} behind, walking the fleet in ship-key order from
 * a rotating cursor so a large fleet does not only ever heat its lowest keys. The integrator is
 * analytic in the elapsed ticks, so a ship sampled every second and a ship sampled every five
 * seconds reach the same temperature.
 */
public final class ShipEnvironmentBook {

    private final Map<ShipKey, Held> held = new LinkedHashMap<>();
    private int cursor;

    /**
     * The temperatures the book holds, or comfort when the ship has never been sampled.
     *
     * @param ship the ship
     * @param tuning the comfort temperature
     * @return the state
     */
    public ShipThermalState state(ShipKey ship, EnvironmentTuning tuning) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tuning, "tuning");
        Held found = held.get(ship);
        return found == null ? ShipThermalState.comfortable(tuning) : found.thermal();
    }

    /**
     * Stops the clock of every held ship that is not active this tick, so her return integrates one interval and not
     * the whole absence, and she carries no current reading while gone.
     *
     * @param active the ships that exist this tick
     */
    public void pauseAbsent(java.util.Set<ShipKey> active) {
        Objects.requireNonNull(active, "active");
        for (Map.Entry<ShipKey, Held> entry : held.entrySet()) {
            Held value = entry.getValue();
            if (value.sample().isPresent() && !active.contains(entry.getKey())) {
                entry.setValue(new Held(value.thermal(), value.dose(), value.sampledAt(), StellarExposure.NONE,
                        EnvironmentProtection.NONE, Optional.empty()));
            }
        }
    }

    /**
     * Ships that should be integrated this tick, at most the budget, in key order from the cursor.
     *
     * @param active the ships that exist this tick; copied and sorted
     * @param tick the server tick
     * @param tuning the interval and the budget
     * @return the ships to sample, possibly empty
     */
    public List<ShipKey> due(List<ShipKey> active, long tick, EnvironmentTuning tuning) {
        Objects.requireNonNull(active, "active");
        Objects.requireNonNull(tuning, "tuning");
        if (active.isEmpty() || !tuning.enabled()) {
            return List.of();
        }
        List<ShipKey> ordered = new ArrayList<>(active);
        ordered.sort(Comparator.comparingLong(ShipKey::value));
        int index = Math.floorMod(cursor, ordered.size());
        List<ShipKey> picked = new ArrayList<>();
        int examined = 0;
        while (picked.size() < tuning.shipsPerTick() && examined < ordered.size()) {
            ShipKey ship = ordered.get(index);
            examined++;
            index++;
            if (index == ordered.size()) {
                index = 0;
            }
            if (isDue(ship, tick, tuning)) {
                picked.add(ship);
            }
        }
        cursor = index;
        return List.copyOf(picked);
    }

    /**
     * Integrates one ship across the ticks since her last sample.
     *
     * <p>A ship with no sample yet is integrated across one sample interval, not across the whole
     * time since the server booted.
     *
     * @param ship the ship
     * @param tick the server tick, not before her last sample
     * @param exposure the summed stellar sample; {@link StellarExposure#NONE} sheds heat
     * @param protection the shield block for this interval
     * @param tuning thresholds
     * @return the tick result, also stored
     */
    public EnvironmentTick sample(
            ShipKey ship,
            long tick,
            StellarExposure exposure,
            EnvironmentProtection protection,
            EnvironmentTuning tuning) {
        return sample(ship, tick, exposure, protection, tuning, tuning.hullAttenuationPermille(), 0.0);
    }

    /**
     * As {@link #sample(ShipKey, long, StellarExposure, EnvironmentProtection, EnvironmentTuning)} with the ship's
     * own hull and cooling.
     *
     * @param ship the ship
     * @param tick the server tick
     * @param exposure the sample
     * @param protection the shield block
     * @param tuning thresholds
     * @param hullAttenuationPermille what her hull material stops
     * @param coolingCelsius degrees her cooling loops take off the interior
     * @return the tick result, also stored
     */
    public EnvironmentTick sample(
            ShipKey ship,
            long tick,
            StellarExposure exposure,
            EnvironmentProtection protection,
            EnvironmentTuning tuning,
            int hullAttenuationPermille,
            double coolingCelsius) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(exposure, "exposure");
        Objects.requireNonNull(protection, "protection");
        Objects.requireNonNull(tuning, "tuning");
        Held previous = held.get(ship);
        if (previous != null && tick < previous.sampledAt()) {
            throw new IllegalArgumentException("sample tick " + tick + " is before " + previous.sampledAt());
        }
        long elapsedTicks = elapsedTicks(previous, tick, tuning);
        ShipThermalState thermal = previous == null ? ShipThermalState.comfortable(tuning) : previous.thermal();
        CrewDoseState dose = previous == null ? CrewDoseState.NONE : previous.dose();
        EnvironmentTick integrated = EnvironmentTick.integrate(
                thermal,
                dose,
                exposure.solarMultiples(),
                exposure.radiationIndexPermille(),
                protection,
                hullAttenuationPermille,
                elapsedTicks / 20.0,
                tuning,
                exposure.context(),
                coolingCelsius);
        held.put(ship, new Held(
                integrated.thermal(), integrated.dose(), tick, exposure, protection, Optional.of(integrated)));
        return integrated;
    }

    /**
     * Writes the interior temperature the compartment step reached over the last sample's single figure.
     *
     * @param ship the ship, ignored when she holds no sample
     * @param interiorCelsius the volume-weighted room temperature
     * @param tuning thresholds, for the interior band
     */
    public void conducted(ShipKey ship, double interiorCelsius, EnvironmentTuning tuning) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tuning, "tuning");
        Held found = held.get(ship);
        if (found == null || found.sample().isEmpty()) {
            return;
        }
        EnvironmentTick last = found.sample().get();
        double interior = Math.min(tuning.maxCelsius(), Math.max(0.0, interiorCelsius));
        ShipThermalState thermal = ShipThermalState.atCelsius(last.thermal().hullCelsius(), interior);
        EnvironmentTick updated = new EnvironmentTick(
                thermal, last.dose(), last.solarMultiples(), last.doseRateNanoGrayPerSecond(), last.shieldGameWatts(),
                last.hullBand(), ThermalBand.of(thermal.interiorCelsius(), tuning), last.radiationBand(), last.harm());
        held.put(ship, new Held(
                thermal, found.dose(), found.sampledAt(), found.exposure(), found.protection(),
                Optional.of(updated)));
    }

    /**
     * The last sample stored for a ship, including the exposure and the shield block that produced it.
     *
     * @param ship the ship
     * @return empty when the ship has never been sampled, including a ship only restored from disk
     */
    public Optional<Reading> reading(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Held found = held.get(ship);
        if (found == null || found.sample().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Reading(found.sample().orElseThrow(), found.exposure(), found.protection()));
    }

    /**
     * Whether a ship was sampled at exactly this tick.
     *
     * @param ship the ship
     * @param tick the tick
     * @return true when her last sample was taken then
     */
    public boolean sampledAt(ShipKey ship, long tick) {
        Held found = held.get(Objects.requireNonNull(ship, "ship"));
        return found != null && found.sample().isPresent() && found.sampledAt() == tick;
    }

    /**
     * Solar multiples from the last sample, or zero when the ship has not been sampled.
     *
     * @param ship the ship
     * @return the last flux relative to the solar constant
     */
    public double solarMultiples(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Held found = held.get(ship);
        return found == null ? 0.0 : found.exposure().solarMultiples();
    }

    /**
     * The representative dose the book holds, or none when the ship is unknown.
     *
     * @param ship the ship
     * @return the dose
     */
    public CrewDoseState dose(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Held found = held.get(ship);
        return found == null ? CrewDoseState.NONE : found.dose();
    }

    /**
     * Forgets a ship, for a despawn that should not come back hot.
     *
     * @param ship the ship
     * @return the state it held, empty when it was unknown
     */
    public Optional<ShipThermalState> forget(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Held removed = held.remove(ship);
        return removed == null ? Optional.empty() : Optional.of(removed.thermal());
    }

    /**
     * Restores a ship from a save. Her first sample integrates at most one sample interval: the
     * server's clock at boot says nothing about how long she sat on disk.
     *
     * @param ship the ship
     * @param thermal the saved temperatures
     * @param dose the saved representative dose
     * @param tick the tick the restore happens on
     */
    public void restore(ShipKey ship, ShipThermalState thermal, CrewDoseState dose, long tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(thermal, "thermal");
        Objects.requireNonNull(dose, "dose");
        held.put(ship, new Held(
                thermal, dose, tick, StellarExposure.NONE, EnvironmentProtection.NONE, Optional.empty()));
    }
    /**
     * Every ship the book still holds, in insertion order, including the representative dose.
     *
     * @return an immutable copy
     */
    public List<EnvironmentStateCodec.Snapshot> records() {
        List<EnvironmentStateCodec.Snapshot> copy = new ArrayList<>();
        for (Map.Entry<ShipKey, Held> entry : held.entrySet()) {
            Held value = entry.getValue();
            copy.add(new EnvironmentStateCodec.Snapshot(entry.getKey(), value.thermal(), value.dose()));
        }
        return List.copyOf(copy);
    }

    /**
     * Every ship the book still holds, in insertion order.
     *
     * @return an immutable copy
     */
    public Map<ShipKey, ShipThermalState> snapshot() {
        Map<ShipKey, ShipThermalState> copy = new LinkedHashMap<>();
        for (Map.Entry<ShipKey, Held> entry : held.entrySet()) {
            copy.put(entry.getKey(), entry.getValue().thermal());
        }
        return Map.copyOf(copy);
    }

    private static long elapsedTicks(Held previous, long tick, EnvironmentTuning tuning) {
        if (previous == null) {
            return tuning.sampleIntervalTicks();
        }
        long since = tick - previous.sampledAt();
        // A restored ship has no sample yet, so her save tick is not a sample clock.
        return previous.sample().isEmpty() ? Math.min(since, tuning.sampleIntervalTicks()) : since;
    }

    private boolean isDue(ShipKey ship, long tick, EnvironmentTuning tuning) {
        Held found = held.get(ship);
        if (found == null) {
            return true;
        }
        return tick - found.sampledAt() >= tuning.sampleIntervalTicks();
    }

    /**
     * One stored sample and the inputs that produced it.
     *
     * @param sample the integrated tick
     * @param exposure the stellar sample
     * @param protection the shield block applied to that sample
     */
    public record Reading(EnvironmentTick sample, StellarExposure exposure, EnvironmentProtection protection) {
        public Reading {
            Objects.requireNonNull(sample, "sample");
            Objects.requireNonNull(exposure, "exposure");
            Objects.requireNonNull(protection, "protection");
        }
    }

    private record Held(
            ShipThermalState thermal,
            CrewDoseState dose,
            long sampledAt,
            StellarExposure exposure,
            EnvironmentProtection protection,
            Optional<EnvironmentTick> sample) {
    }
}
