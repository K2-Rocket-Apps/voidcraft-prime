package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.AirlockPhase;
import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Locale;
import java.util.Objects;

/**
 * The type-owned state of one airlock controller: where its cycle is, and which way it is going.
 *
 * <p>It is component state for the same reason {@link DoorExtension} is. Nothing the Ship API
 * publishes answers "is this lock halfway through pumping down", and the answer has to survive a
 * chunk unloading, a server restart, and the crew member who started the cycle logging out —
 * which is exactly what a persisted component extension is for.
 *
 * <p>{@code ticksInPhase} is here rather than in a per-process map because a cycle that survives a
 * reload has to survive with its clock: an {@link AirlockPhase#EQUALISING} or
 * {@link AirlockPhase#RESEALING} lock that came back believing it had only just started would
 * restate every timeout from zero. It is deliberately <em>not</em> what stops a door being held
 * open across a restart — a reload forces {@code UNLOCKED} to {@code RESEALING} outright, so the
 * persisted hold clock is never read again — and it is not a limit on how long a connected crew
 * member may hold a lock open either, because asking again for the side already open restarts the
 * hold on purpose. That is a person holding a door for someone behind them, and it needs the
 * exterior-access entitlement like every other cycle request.
 *
 * @param phase where the cycle is
 * @param target which door the cycle is working toward
 * @param ticksInPhase how long the cycle has been in {@code phase}, saturating at
 *     {@link #MAXIMUM_TICKS_IN_PHASE} so one short is always enough to store it
 */
public record AirlockExtension(AirlockPhase phase, AirlockSide target, int ticksInPhase)
        implements ComponentExtension {

    /** Schema version 1: one phase byte, one side byte, one unsigned-short tick counter. */
    public static final int SCHEMA_VERSION = 1;

    /** The largest value {@code ticksInPhase} stores; further ticks saturate here. */
    public static final int MAXIMUM_TICKS_IN_PHASE = 65_535;

    /** A freshly placed controller: parked, sealed, and pointing nowhere in particular. */
    public static final AirlockExtension PARKED =
            new AirlockExtension(AirlockPhase.IDLE, AirlockSide.INTERIOR, 0);

    public AirlockExtension {
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(target, "target");
        if (ticksInPhase < 0 || ticksInPhase > MAXIMUM_TICKS_IN_PHASE) {
            throw new IllegalArgumentException(
                    "ticks in phase must be in [0, " + MAXIMUM_TICKS_IN_PHASE + "], got "
                            + ticksInPhase);
        }
    }

    @Override
    public ComponentTypeId typeId() {
        return AtmosphereTypes.AIRLOCK_CONTROLLER;
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public String diagnosticSummary() {
        return String.format(
                Locale.ROOT,
                "airlock:%s:%s:%d",
                phase.name().toLowerCase(Locale.ROOT),
                target.name().toLowerCase(Locale.ROOT),
                ticksInPhase);
    }

    /**
     * This controller moved to a new phase, with its clock restarted.
     *
     * @param nextPhase the phase to enter
     * @return the updated payload, or {@code this} when nothing moved
     */
    public AirlockExtension inPhase(AirlockPhase nextPhase) {
        Objects.requireNonNull(nextPhase, "nextPhase");
        return phase == nextPhase && ticksInPhase == 0
                ? this
                : new AirlockExtension(nextPhase, target, 0);
    }

    /**
     * This controller starting a cycle toward one side.
     *
     * @param nextTarget the side to work toward
     * @return the updated payload
     */
    public AirlockExtension cycling(AirlockSide nextTarget) {
        Objects.requireNonNull(nextTarget, "nextTarget");
        return new AirlockExtension(AirlockPhase.EQUALISING, nextTarget, 0);
    }

    /**
     * This controller one tick further into its current phase.
     *
     * @return the updated payload, saturating rather than overflowing
     */
    public AirlockExtension ticked() {
        return ticksInPhase >= MAXIMUM_TICKS_IN_PHASE
                ? this
                : new AirlockExtension(phase, target, ticksInPhase + 1);
    }
}
