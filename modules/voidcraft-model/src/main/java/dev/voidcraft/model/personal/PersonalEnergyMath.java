package dev.voidcraft.model.personal;

import java.util.Objects;
import java.util.Optional;

/**
 * Pure charge, heat and fire arithmetic for one handheld phaser (ADR-0149). No I/O, no clock of its own: the caller
 * passes the server tick.
 *
 * <p><b>Nothing is created.</b> The capacitor is refilled only from the installed cell, and the cell only by
 * {@link #chargeCell}, which a powered charging rack calls with the energy the ship actually served it. Every
 * operation conserves milli-EU exactly: {@code cell + capacitor} before a transfer equals it after, and a shot removes
 * exactly its energy from the capacitor.
 */
public final class PersonalEnergyMath {

    /**
     * The longest gap integrated at once, in ticks (about 14 hours). A stack that has sat longer is integrated as if
     * this long had passed, which keeps the arithmetic far from overflow and changes nothing a player can see.
     */
    public static final long MAX_INTEGRATED_TICKS = 1_000_000L;

    /** Why a shot was refused. */
    public enum Refusal {
        /** The family has no such setting. */
        SETTING_UNAVAILABLE,
        /** The previous shot's cycle has not ended. */
        CYCLING,
        /** The weapon has tripped on heat and is cooling. */
        OVERHEATED,
        /** No cell and an empty capacitor. */
        NO_CELL,
        /** The cell and capacitor together cannot pay for the shot. */
        DEPLETED,
        /** The capacitor is refilling from a cell that can still pay. */
        CHARGING
    }

    /**
     * A fire decision.
     *
     * @param next the state after it (integrated to the tick even when refused)
     * @param shot the shot fired, when one was
     * @param refusal why none was, when none was
     */
    public record Fire(PersonalWeaponState next, Optional<PersonalShotProfile> shot, Optional<Refusal> refusal) {
        public Fire {
            Objects.requireNonNull(next, "next");
            Objects.requireNonNull(shot, "shot");
            Objects.requireNonNull(refusal, "refusal");
            if (shot.isPresent() == refusal.isPresent()) {
                throw new IllegalArgumentException("a fire decision is a shot or a refusal");
            }
        }

        /** @return true when a shot was fired */
        public boolean fired() {
            return shot.isPresent();
        }
    }

    private PersonalEnergyMath() {
    }

    /**
     * Integrates a state to a tick: the capacitor refills from the cell and the weapon cools.
     *
     * @param state the state
     * @param tuning its family's tuning
     * @param now the server tick
     * @return the state at {@code now}; a tick earlier than the state's is treated as no time passing
     */
    public static PersonalWeaponState advance(PersonalWeaponState state, PersonalWeaponTuning tuning, long now) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(tuning, "tuning");
        long elapsed = Math.min(MAX_INTEGRATED_TICKS, Math.max(0L, now - state.lastTick()));
        long cell = Math.min(state.cellMilli(), tuning.cellCapacityMilli());
        long capacitor = Math.min(state.capacitorMilli(), tuning.capacitorCapacityMilli());
        if (state.cellInstalled() && elapsed > 0) {
            long room = tuning.capacitorCapacityMilli() - capacitor;
            long moved = Math.min(Math.min(room, cell), elapsed * tuning.rechargeMilliEuPerTick());
            cell -= moved;
            capacitor += moved;
        }
        long cooled = Math.max(0L, state.heat() - elapsed * tuning.coolingPerTick());
        int heat = (int) cooled;
        boolean tripped = state.tripped() && heat > tuning.recoverHeat();
        // A tick earlier than the stored one (a stack carried into a world whose clock is behind) restarts the
        // integration from now, so the stack does not wait out a gap that never happens.
        return new PersonalWeaponState(state.cellInstalled(), state.cellInstalled() ? cell : 0L, capacitor, heat,
                tripped, Math.min(state.cooldownUntilTick(), Math.max(now, state.lastTick()) + 200L), now,
                state.setting());
    }

    /**
     * Fires the selected setting once, if the weapon can.
     *
     * @param state the state
     * @param tuning its family's tuning
     * @param now the server tick
     * @return the decision
     */
    public static Fire fire(PersonalWeaponState state, PersonalWeaponTuning tuning, long now) {
        PersonalWeaponState current = advance(state, tuning, now);
        Optional<PersonalShotProfile> profile = tuning.shot(current.setting());
        if (profile.isEmpty()) {
            return refused(current, Refusal.SETTING_UNAVAILABLE);
        }
        PersonalShotProfile shot = profile.orElseThrow();
        if (current.cooldownUntilTick() > now) {
            return refused(current, Refusal.CYCLING);
        }
        if (current.tripped()) {
            return refused(current, Refusal.OVERHEATED);
        }
        long cost = (long) shot.energyEu() * PersonalWeaponTuning.MILLI;
        if (current.capacitorMilli() < cost) {
            if (!current.cellInstalled()) {
                return refused(current, Refusal.NO_CELL);
            }
            if (current.capacitorMilli() + current.cellMilli() < cost) {
                return refused(current, Refusal.DEPLETED);
            }
            return refused(current, Refusal.CHARGING);
        }
        int heat = current.heat() + shot.heatPerShot();
        boolean tripped = heat >= tuning.tripHeat();
        PersonalWeaponState next = new PersonalWeaponState(current.cellInstalled(), current.cellMilli(),
                current.capacitorMilli() - cost, heat, tripped, now + shot.cycleTicks(), now, current.setting());
        return new Fire(next, Optional.of(shot), Optional.empty());
    }

    /**
     * Adds energy to the installed cell, capped at its capacity.
     *
     * @param state the state
     * @param tuning its family's tuning
     * @param offeredMilli energy offered, milli-EU, non-negative
     * @param now the server tick
     * @return the new state; {@link #accepted} says how much was taken
     */
    public static PersonalWeaponState chargeCell(
            PersonalWeaponState state, PersonalWeaponTuning tuning, long offeredMilli, long now) {
        if (offeredMilli < 0) {
            throw new IllegalArgumentException("offered energy must not be negative");
        }
        PersonalWeaponState current = advance(state, tuning, now);
        if (!current.cellInstalled()) {
            return current;
        }
        long taken = Math.min(offeredMilli, tuning.cellCapacityMilli() - current.cellMilli());
        return new PersonalWeaponState(true, current.cellMilli() + taken, current.capacitorMilli(), current.heat(),
                current.tripped(), current.cooldownUntilTick(), now, current.setting());
    }

    /**
     * How much of an offer {@link #chargeCell} took.
     *
     * @param before the state before
     * @param after the state after
     * @return the milli-EU the cell gained, never negative
     */
    public static long accepted(PersonalWeaponState before, PersonalWeaponState after) {
        return Math.max(0L, after.cellMilli() - (before.cellInstalled() ? before.cellMilli() : 0L));
    }

    /**
     * Takes the installed cell out.
     *
     * @param state the state
     * @param tuning its family's tuning
     * @param now the server tick
     * @return the state with no cell; the removed charge is {@code advance(state).cellMilli()}
     */
    public static PersonalWeaponState removeCell(PersonalWeaponState state, PersonalWeaponTuning tuning, long now) {
        PersonalWeaponState current = advance(state, tuning, now);
        return new PersonalWeaponState(false, 0L, current.capacitorMilli(), current.heat(), current.tripped(),
                current.cooldownUntilTick(), now, current.setting());
    }

    /**
     * Puts a cell in a weapon that has none.
     *
     * @param state the state, with no cell
     * @param tuning its family's tuning
     * @param cellMilli the inserted cell's charge
     * @param now the server tick
     * @return the state with the cell
     * @throws IllegalStateException when a cell is already installed
     */
    public static PersonalWeaponState insertCell(
            PersonalWeaponState state, PersonalWeaponTuning tuning, long cellMilli, long now) {
        if (cellMilli < 0 || cellMilli > tuning.cellCapacityMilli()) {
            throw new IllegalArgumentException("cell charge must be 0.." + tuning.cellCapacityMilli());
        }
        PersonalWeaponState current = advance(state, tuning, now);
        if (current.cellInstalled()) {
            throw new IllegalStateException("a cell is already installed");
        }
        return new PersonalWeaponState(true, cellMilli, current.capacitorMilli(), current.heat(), current.tripped(),
                current.cooldownUntilTick(), now, current.setting());
    }

    /**
     * Whether the weapon is warm enough to warn.
     *
     * @param state an integrated state
     * @param tuning its family's tuning
     * @return true at or above the warning heat
     */
    public static boolean warning(PersonalWeaponState state, PersonalWeaponTuning tuning) {
        return state.heat() >= tuning.warningHeat();
    }

    private static Fire refused(PersonalWeaponState state, Refusal refusal) {
        return new Fire(state, Optional.empty(), Optional.of(refusal));
    }
}
