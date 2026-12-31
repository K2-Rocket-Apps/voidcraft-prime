package dev.voidcraft.domain.tractor;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.tractor.TractorCycleTiming;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * One tractor emitter's cycle (tractor v2): the spec's eleven phases and every transition between them, with no
 * ship, no registry and no world in it, so each rule is tested on its own.
 *
 * <p>{@link TractorSystem} owns one per emitter that has something to do, drives it from the tick's phases and
 * carries out what it answers: a {@link Signal#FIRE} becomes a latch in P8, {@link Signal#POWER_LOST} a fault on
 * the console, {@link Signal#FOLDED} the end of the emitter's tracked state. The machine never decides whether a
 * hull may be held; acquisition, protection and the line of fire stay where they were.
 *
 * <p>Ticks are Voidcraft ticks. A timed phase runs from {@link #phaseStart()} for {@link #phaseTicks()}; the
 * phase it ends in is decided by {@link #tick}, called once a tick in P6.
 */
public final class TractorEmitterMachine {

    /** What the system must do after a call. */
    public enum Signal {
        /** Nothing. */
        NONE,
        /** It began to boot; the group event is BOOT_START. */
        BOOT_STARTED,
        /** It began to charge; the group event is CHARGE_START. */
        CHARGE_STARTED,
        /** It is fully charged and not held: latch the beam now. */
        FIRE,
        /** It is back to cold with nothing to do; the system may forget it. */
        FOLDED,
        /** Power stayed under a quarter; whatever it was doing is lost. */
        POWER_LOST,
        /** Heat fell to the reset line; it is cold again. */
        TRIP_CLEARED,
        /** Power came back; it is cold again. */
        POWER_BACK
    }

    private final TractorCycleTiming timing;
    private TractorEmitterPhase phase = TractorEmitterPhase.COLD;
    private long phaseStart;
    private int phaseTicks;
    private boolean quick;
    private boolean armed;
    private boolean ordered;
    private TractorMode orderMode = TractorMode.HOLD;
    private ShipKey warmTarget;
    private TractorMode warmMode = TractorMode.HOLD;
    private TractorFaultCode warmReason;
    private long lastWarmReLatch = Long.MIN_VALUE / 2;
    private long lastAutoReLatch = Long.MIN_VALUE / 2;
    private int underPowered;
    private int powered;
    private boolean syncHold;
    /** An order taken while booting may charge quick once open (a called standby on a hull the ship holds). */
    private boolean quickAfterBoot;

    /**
     * @param timing the emitter class's cycle
     */
    public TractorEmitterMachine(TractorCycleTiming timing) {
        this.timing = Objects.requireNonNull(timing, "timing");
    }

    /**
     * A machine restored from a save: cold, or tripped when the saved heat still locks it.
     *
     * @param timing the class's cycle
     * @param tripped whether the save says tripped
     * @param heat the saved heat
     * @param switchedOff whether the crew switched it off
     * @param now the tick it is restored on
     * @return the machine
     */
    public static TractorEmitterMachine restored(
            TractorCycleTiming timing, boolean tripped, double heat, boolean switchedOff, long now) {
        TractorEmitterMachine machine = new TractorEmitterMachine(timing);
        if (switchedOff) {
            machine.enter(TractorEmitterPhase.OFFLINE, now, 0);
        } else if (tripped && heat > TractorTuning.TRIP_RESET_HEAT) {
            machine.enter(TractorEmitterPhase.TRIPPED, now, 0);
        }
        return machine;
    }

    // ---------------------------------------------------------------------------------------------------------
    // Orders
    // ---------------------------------------------------------------------------------------------------------

    /**
     * Whether an engage may start at all from where the emitter is.
     *
     * @return the refusal, or empty
     */
    public Optional<TractorFaultCode> engageRefusal() {
        return switch (phase) {
            case OFFLINE -> Optional.of(TractorFaultCode.EMITTER_OFFLINE);
            case TRIPPED -> Optional.of(TractorFaultCode.EMITTER_OVERHEATED);
            case NO_POWER -> Optional.of(TractorFaultCode.POWER_LOST);
            default -> Optional.empty();
        };
    }

    /**
     * Whether an engage on this hull would re-latch warm, at once: the beam on it just ended and the emitter
     * has not warm re-latched in the last {@link TractorTuning#WARM_RELATCH_EVERY_TICKS}.
     *
     * @param target the hull acquired
     * @param now this tick
     * @return whether it re-latches with no charge
     */
    public boolean warmReLatchAllowed(ShipKey target, long now) {
        return phase == TractorEmitterPhase.WARM && warmTarget != null && warmTarget.equals(target)
                && now - lastWarmReLatch >= TractorTuning.WARM_RELATCH_EVERY_TICKS;
    }

    /**
     * An engage, once its hull has been acquired: boots, charges or re-latches.
     *
     * @param mode the mode it is for
     * @param quickEligible whether the ship holds this hull or lost it within the quick window
     * @param target the hull
     * @param now this tick
     * @return {@link Signal#FIRE} for a warm re-latch, BOOT_STARTED or CHARGE_STARTED when a timed phase began,
     *     otherwise NONE (it was already booting or charging)
     */
    public Signal engage(TractorMode mode, boolean quickEligible, ShipKey target, long now) {
        return engage(mode, quickEligible, target, now, false);
    }

    /**
     * An engage, once its hull has been acquired, that may be the system's own automatic re-latch.
     *
     * @param mode the mode it is for
     * @param quickEligible whether the ship holds this hull or lost it within the quick window
     * @param target the hull
     * @param now this tick
     * @param automatic whether it is an automatic re-latch, which also counts against its own limit
     * @return as {@link #engage(TractorMode, boolean, ShipKey, long)}
     */
    public Signal engage(TractorMode mode, boolean quickEligible, ShipKey target, long now, boolean automatic) {
        Objects.requireNonNull(mode, "mode");
        if (engageRefusal().isPresent()) {
            throw new IllegalStateException("engage from " + phase);
        }
        orderMode = mode;
        if (warmReLatchAllowed(target, now)) {
            reLatchWarm(now, automatic);
            return Signal.FIRE;
        }
        ordered = true;
        return switch (phase) {
            case COLD -> quickEligible ? charge(now, true) : boot(now, 0);
            case CLOSING -> boot(now, (int) Math.round(timing.bootTicks() * (1.0 - progress(now))));
            case READY, WARM -> charge(now, quickEligible || phase == TractorEmitterPhase.WARM);
            case BOOTING -> {
                quickAfterBoot = quickEligible;
                yield Signal.NONE;
            }
            case CHARGING -> Signal.NONE;
            case LATCHING, HOLDING -> Signal.NONE;
            case OFFLINE, TRIPPED, NO_POWER -> Signal.NONE;
        };
    }

    /**
     * A warm re-latch the system decided on itself (auto re-latch, a group's sync fire on a warm lead).
     *
     * @param now this tick
     * @param automatic whether it counts against the auto re-latch limit rather than the warm one
     */
    public void reLatchWarm(long now, boolean automatic) {
        if (automatic) {
            lastAutoReLatch = now;
        }
        lastWarmReLatch = now;
        ordered = true;
    }

    /**
     * Whether an automatic re-latch may fire now: warm on a hull, after one of the five reasons, the mode's
     * switch on, not already done in the last {@link TractorTuning#WARM_RELATCH_EVERY_TICKS}.
     *
     * @param autoReLatchOn the switch in effect for the warm mode
     * @param now this tick
     * @return whether it may
     */
    public boolean autoReLatchDue(boolean autoReLatchOn, long now) {
        return autoReLatchOn && phase == TractorEmitterPhase.WARM && warmTarget != null && warmReason != null
                && AUTO_REASONS.contains(warmReason)
                && now - lastAutoReLatch >= TractorTuning.WARM_RELATCH_EVERY_TICKS
                && now - lastWarmReLatch >= TractorTuning.WARM_RELATCH_EVERY_TICKS;
    }

    /** The five ends auto re-latch answers. */
    static final Set<TractorFaultCode> AUTO_REASONS = EnumSet.of(TractorFaultCode.OVERSTRAINED,
            TractorFaultCode.OUT_OF_ARC, TractorFaultCode.OUT_OF_RANGE, TractorFaultCode.LINE_OCCLUDED,
            TractorFaultCode.ATTACHMENT_LOST);

    /**
     * The crew's Arm: open and wait READY.
     *
     * @param now this tick
     * @return BOOT_STARTED when it began to open
     */
    public Signal arm(long now) {
        armed = true;
        return switch (phase) {
            case COLD -> boot(now, 0);
            case CLOSING -> boot(now, (int) Math.round(timing.bootTicks() * (1.0 - progress(now))));
            default -> Signal.NONE;
        };
    }

    /**
     * The crew's Disarm: an open emitter with nothing to do folds.
     *
     * @param stayArmed the crew's Stay armed switch
     * @param now this tick
     */
    public void disarm(boolean stayArmed, long now) {
        armed = false;
        if (stayArmed || ordered) {
            return;
        }
        if (phase == TractorEmitterPhase.READY) {
            enter(TractorEmitterPhase.CLOSING, now, timing.closingTicks());
        } else if (phase == TractorEmitterPhase.BOOTING) {
            close(now);
        }
    }

    /**
     * An order cancelled or a charge lost (out of the cone, out of range, the line blocked, released): the emitter
     * waits READY if it is armed, else folds.
     *
     * @param stayArmed the crew's switch
     * @param now this tick
     */
    public void cancel(boolean stayArmed, long now) {
        ordered = false;
        syncHold = false;
        quickAfterBoot = false;
        if (phase == TractorEmitterPhase.CHARGING) {
            if (armed || stayArmed) {
                enter(TractorEmitterPhase.READY, now, 0);
            } else {
                enter(TractorEmitterPhase.CLOSING, now, timing.closingTicks());
            }
        } else if (phase == TractorEmitterPhase.BOOTING && !(armed || stayArmed)) {
            close(now);
        }
    }

    /**
     * The beam fired and latched this tick.
     *
     * @param rampTicks the force ramp after the beam reaches
     * @param now this tick
     */
    public void latched(int rampTicks, long now) {
        ordered = false;
        syncHold = false;
        quick = false;
        enter(TractorEmitterPhase.LATCHING, now, timing.reachTicks() + Math.max(0, rampTicks));
    }

    /**
     * The beam ended.
     *
     * @param code why
     * @param target the hull it held
     * @param mode the mode it was in
     * @param now this tick
     */
    public void linkEnded(TractorFaultCode code, ShipKey target, TractorMode mode, long now) {
        Objects.requireNonNull(code, "code");
        ordered = false;
        syncHold = false;
        switch (code) {
            case EMITTER_OVERHEATED -> enter(TractorEmitterPhase.TRIPPED, now, 0);
            case POWER_LOST -> enter(TractorEmitterPhase.NO_POWER, now, 0);
            case EMITTER_OFFLINE, EMITTER_DESTROYED -> enter(TractorEmitterPhase.OFFLINE, now, 0);
            default -> {
                boolean gone = code == TractorFaultCode.TARGET_GONE || code == TractorFaultCode.SOURCE_LIFECYCLE;
                warmTarget = gone ? null : target;
                warmMode = mode;
                warmReason = code;
                enter(TractorEmitterPhase.WARM, now, TractorTuning.WARM_TICKS);
            }
        }
    }

    /**
     * The crew's power switch.
     *
     * @param on whether it is on
     * @param now this tick
     */
    public void power(boolean on, long now) {
        if (!on) {
            ordered = false;
            armed = false;
            enter(TractorEmitterPhase.OFFLINE, now, 0);
        } else if (phase == TractorEmitterPhase.OFFLINE) {
            enter(TractorEmitterPhase.COLD, now, 0);
        }
    }

    /**
     * Heat tripped it while it held no beam (a charge that ran hot): whatever it was doing is lost.
     *
     * @param now this tick
     */
    public void trip(long now) {
        ordered = false;
        armed = false;
        enter(TractorEmitterPhase.TRIPPED, now, 0);
    }

    /**
     * Holds a full charge for the group's sync latch, or lets it go.
     *
     * @param hold whether to hold
     */
    public void holdForSync(boolean hold) {
        syncHold = hold;
    }

    // ---------------------------------------------------------------------------------------------------------
    // The tick
    // ---------------------------------------------------------------------------------------------------------

    /**
     * One tick, in P6.
     *
     * @param now this tick
     * @param servedFraction what it was served of what it declared, {@code 0..1}; NaN when it declared nothing,
     *     which counts as served
     * @param heat its heat after this tick's step
     * @param stayArmed the crew's switch
     * @return what the system must do
     */
    public Signal tick(long now, double servedFraction, double heat, boolean stayArmed) {
        boolean starved = !Double.isNaN(servedFraction) && servedFraction < 0.25;
        if (phase == TractorEmitterPhase.NO_POWER) {
            powered = starved ? 0 : powered + 1;
            if (powered >= POWER_TICKS) {
                powered = 0;
                enter(TractorEmitterPhase.COLD, now, 0);
                return Signal.POWER_BACK;
            }
            return Signal.NONE;
        }
        if (phase == TractorEmitterPhase.TRIPPED) {
            if (heat <= TractorTuning.TRIP_RESET_HEAT) {
                enter(TractorEmitterPhase.COLD, now, 0);
                return Signal.TRIP_CLEARED;
            }
            return Signal.NONE;
        }
        if (drawsOwnPower()) {
            underPowered = starved ? underPowered + 1 : 0;
            if (underPowered >= POWER_TICKS) {
                underPowered = 0;
                ordered = false;
                armed = false;
                syncHold = false;
                enter(TractorEmitterPhase.NO_POWER, now, 0);
                return Signal.POWER_LOST;
            }
        }
        if (!phase.timed() || now - phaseStart < phaseTicks) {
            return phase == TractorEmitterPhase.COLD && !armed && !ordered ? Signal.FOLDED : Signal.NONE;
        }
        switch (phase) {
            case BOOTING:
                if (ordered) {
                    boolean quickNow = quickAfterBoot;
                    quickAfterBoot = false;
                    return charge(now, quickNow);
                }
                enter(TractorEmitterPhase.READY, now, 0);
                return Signal.NONE;
            case CHARGING:
                if (!ordered) {
                    enter(armed || stayArmed ? TractorEmitterPhase.READY : TractorEmitterPhase.CLOSING, now,
                            armed || stayArmed ? 0 : timing.closingTicks());
                    return Signal.NONE;
                }
                return syncHold ? Signal.NONE : Signal.FIRE;
            case LATCHING:
                enter(TractorEmitterPhase.HOLDING, now, 0);
                return Signal.NONE;
            case WARM:
                warmTarget = null;
                warmReason = null;
                if (armed || stayArmed) {
                    enter(TractorEmitterPhase.READY, now, 0);
                } else {
                    enter(TractorEmitterPhase.CLOSING, now, timing.closingTicks());
                }
                return Signal.NONE;
            case CLOSING:
                enter(TractorEmitterPhase.COLD, now, 0);
                return armed || ordered ? Signal.NONE : Signal.FOLDED;
            default:
                return Signal.NONE;
        }
    }

    /** Ticks under (or back over) a quarter of power before the phase changes. */
    static final int POWER_TICKS = 20;

    // ---------------------------------------------------------------------------------------------------------
    // Reads
    // ---------------------------------------------------------------------------------------------------------

    /** @return the phase */
    public TractorEmitterPhase phase() {
        return phase;
    }

    /** @return the tick the phase began */
    public long phaseStart() {
        return phaseStart;
    }

    /** @return the timed phase's length, ticks; {@code 0} untimed */
    public int phaseTicks() {
        return phase.timed() ? phaseTicks : 0;
    }

    /**
     * Ticks of the timed phase already run.
     *
     * @param now this tick
     * @return {@code 0..phaseTicks}
     */
    public int elapsedTicks(long now) {
        return phase.timed() ? (int) Math.max(0, Math.min(phaseTicks, now - phaseStart)) : 0;
    }

    /**
     * How far through the timed phase it is.
     *
     * @param now this tick
     * @return {@code 0..1}
     */
    public double progress(long now) {
        return phaseTicks <= 0 ? 1.0 : elapsedTicks(now) / (double) phaseTicks;
    }

    /** @return whether this charge is the quick start's */
    public boolean quick() {
        return quick;
    }

    /** @return whether the crew (or its group) armed it */
    public boolean armed() {
        return armed;
    }

    /** @return whether an engage is waiting on its boot or charge */
    public boolean ordered() {
        return ordered;
    }

    /** @return the mode it is booting or charging for */
    public TractorMode orderMode() {
        return orderMode;
    }

    /** @return whether it is fully charged and held for a sync latch */
    public boolean syncHolding() {
        return syncHold && phase == TractorEmitterPhase.CHARGING;
    }

    /**
     * Whether a charge is complete (held or about to fire).
     *
     * @param now this tick
     * @return whether it is charged
     */
    public boolean charged(long now) {
        return phase == TractorEmitterPhase.CHARGING && now - phaseStart >= phaseTicks;
    }

    /** @return the hull its warm field remembers, if any */
    public Optional<ShipKey> warmTarget() {
        return phase == TractorEmitterPhase.WARM ? Optional.ofNullable(warmTarget) : Optional.empty();
    }

    /** @return the mode its warm field remembers */
    public TractorMode warmMode() {
        return warmMode;
    }

    /** @return why its last beam ended, while warm */
    public Optional<TractorFaultCode> warmReason() {
        return phase == TractorEmitterPhase.WARM ? Optional.ofNullable(warmReason) : Optional.empty();
    }

    /** @return the class's timing */
    public TractorCycleTiming timing() {
        return timing;
    }

    /**
     * Whether the phase draws power of its own (rather than by the link's formula, or nothing).
     *
     * @return whether it does
     */
    public boolean drawsOwnPower() {
        return phase == TractorEmitterPhase.BOOTING || phase == TractorEmitterPhase.READY
                || phase == TractorEmitterPhase.CHARGING || phase == TractorEmitterPhase.WARM
                || phase == TractorEmitterPhase.CLOSING;
    }

    /**
     * Whether there is nothing to remember: cold, unarmed, unordered.
     *
     * @return whether it is idle
     */
    public boolean idle() {
        return phase == TractorEmitterPhase.COLD && !armed && !ordered;
    }

    // ---------------------------------------------------------------------------------------------------------

    private Signal boot(long now, int alreadyRun) {
        quick = false;
        enter(TractorEmitterPhase.BOOTING, now - Math.max(0, alreadyRun), timing.bootTicks());
        return Signal.BOOT_STARTED;
    }

    private Signal charge(long now, boolean quickStart) {
        quick = quickStart;
        enter(TractorEmitterPhase.CHARGING, now, quickStart ? timing.quickTicks() : timing.chargeTicks());
        return Signal.CHARGE_STARTED;
    }

    private void close(long now) {
        // a half-open emitter folds back over the time it spent opening, scaled to the closing time
        int run = (int) Math.round(timing.closingTicks() * (1.0 - progress(now)));
        enter(TractorEmitterPhase.CLOSING, now - Math.max(0, run), timing.closingTicks());
    }

    private void enter(TractorEmitterPhase next, long start, int ticks) {
        phase = next;
        phaseStart = start;
        phaseTicks = ticks;
        underPowered = 0;
        powered = 0;
        if (next != TractorEmitterPhase.CHARGING) {
            syncHold = false;
        }
        if (next != TractorEmitterPhase.WARM) {
            // the warm field remembers its hull only while it is warm; linkEnded sets both before entering WARM
            warmTarget = null;
            warmReason = null;
        }
    }
}
