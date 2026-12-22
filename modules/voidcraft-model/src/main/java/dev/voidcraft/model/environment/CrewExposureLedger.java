package dev.voidcraft.model.environment;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Each person's own ionizing dose.
 *
 * <p>The ship decides the transmitted rate; a body keeps what it took. A person who goes ashore heals
 * there, a person who boards a hot ship starts from their own dose, and everyone aboard is hurt on
 * their own clock. A gap longer than one harm interval, an offline player or a stalled server, is
 * not integrated as exposure.
 */
public final class CrewExposureLedger {

    private final Map<UUID, Body> bodies = new HashMap<>();

    /**
     * Advances one person to {@code tick} at the transmitted rate where they stand now.
     *
     * @param who the person
     * @param rateNanoGrayPerSecond the transmitted rate, zero off a ship
     * @param tick the simulation tick
     * @param tuning thresholds and recovery
     * @return the hit points due now, or zero
     */
    public float step(UUID who, double rateNanoGrayPerSecond, long tick, EnvironmentTuning tuning) {
        Objects.requireNonNull(who, "who");
        Objects.requireNonNull(tuning, "tuning");
        Body body = bodies.computeIfAbsent(who, key -> new Body());
        if (body.clocked) {
            long ticks = Math.max(0L, Math.min(tick - body.updatedAt, CrewRadiationHarm.INTERVAL_TICKS));
            body.dose = CrewDoseMath.advance(body.dose, rateNanoGrayPerSecond, ticks / 20.0, tuning);
        }
        body.clocked = true;
        body.updatedAt = tick;
        RadiationBand band = RadiationBand.of(rateNanoGrayPerSecond, body.dose.accumulatedNanoGray(), tuning);
        float amount = CrewRadiationHarm.amount(band, rateNanoGrayPerSecond, tuning);
        if (amount <= 0.0f) {
            body.nextHit = null;
            return 0.0f;
        }
        if (body.nextHit == null || tick < body.nextHit) {
            if (body.nextHit == null) {
                body.nextHit = tick + CrewRadiationHarm.INTERVAL_TICKS;
            }
            return 0.0f;
        }
        body.nextHit = tick + CrewRadiationHarm.INTERVAL_TICKS;
        return amount;
    }

    /**
     * A person's accumulated dose.
     *
     * @param who the person
     * @return the dose, none when unknown
     */
    public CrewDoseState dose(UUID who) {
        Body body = bodies.get(Objects.requireNonNull(who, "who"));
        return body == null ? CrewDoseState.NONE : body.dose;
    }

    /**
     * Drops a person's dose: a new body after death.
     *
     * @param who the person
     */
    public void forget(UUID who) {
        bodies.remove(Objects.requireNonNull(who, "who"));
    }

    /**
     * Loads a saved dose.
     *
     * @param who the person
     * @param dose what they had taken
     */
    public void restore(UUID who, CrewDoseState dose) {
        Body body = new Body();
        body.dose = Objects.requireNonNull(dose, "dose");
        bodies.put(Objects.requireNonNull(who, "who"), body);
    }

    /**
     * Every person with a dose above zero, for saving.
     *
     * @return an immutable copy
     */
    public Map<UUID, CrewDoseState> doses() {
        Map<UUID, CrewDoseState> copy = new LinkedHashMap<>();
        for (Map.Entry<UUID, Body> entry : bodies.entrySet()) {
            if (entry.getValue().dose.accumulatedNanoGray() > 0L) {
                copy.put(entry.getKey(), entry.getValue().dose);
            }
        }
        return Map.copyOf(copy);
    }

    private static final class Body {
        private CrewDoseState dose = CrewDoseState.NONE;
        private boolean clocked;
        private long updatedAt;
        private Long nextHit;
    }
}
