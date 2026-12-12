package dev.voidcraft.model.drone;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;

/**
 * One repair drone's server identity (ADR-0178). A drone acts through {@code RepairSystem} as an ordinary actor, so it
 * owns one reserved {@link ActorKey} in a range no player, NPC, ship computer or automation uses. The number is the
 * carrier's ship key times {@link #SLOTS} plus the drone's slot aboard her, so two ships never mint the same drone,
 * loaded or not, and a fabricated replacement takes the slot of the drone it replaces.
 *
 * @param value the positive drone number
 */
public record DroneId(long value) {

    /** The first actor key a drone may hold; ship computers start at 8e18 and scenario crew at 7e18. */
    public static final long ACTOR_BASE = 7_500_000_000_000_000_000L;
    /** The most drone numbers the reserved range holds. */
    public static final long MAX_VALUE = 400_000_000_000_000_000L;
    /** Slots per ship; slot 0 is never used. */
    public static final int SLOTS = 16;

    public DroneId {
        if (value <= 0L || value > MAX_VALUE) {
            throw new IllegalArgumentException("drone id must be 1.." + MAX_VALUE + ", got " + value);
        }
    }

    /**
     * @param ship the carrier
     * @param slot 1..15
     * @return that slot's drone
     */
    public static DroneId of(ShipKey ship, int slot) {
        if (slot < 1 || slot >= SLOTS) {
            throw new IllegalArgumentException("drone slot must be 1.." + (SLOTS - 1) + ", got " + slot);
        }
        if (ship.value() > MAX_VALUE / SLOTS - 1) {
            throw new IllegalArgumentException(ship + " is outside the drone range");
        }
        return new DroneId(ship.value() * SLOTS + slot);
    }

    /** @return the carrier this drone was built for */
    public ShipKey ship() {
        return new ShipKey(value / SLOTS);
    }

    /** @return its slot aboard her */
    public int slot() {
        return (int) (value % SLOTS);
    }

    /** @return the actor this drone repairs as */
    public ActorKey actor() {
        return new ActorKey(ACTOR_BASE + value);
    }

    /**
     * @param actor any actor
     * @return the drone that actor is, if it is one
     */
    public static Optional<DroneId> ofActor(ActorKey actor) {
        long offset = actor.value() - ACTOR_BASE;
        return offset > 0L && offset <= MAX_VALUE ? Optional.of(new DroneId(offset)) : Optional.empty();
    }

    @Override
    public String toString() {
        return "drone#" + value;
    }
}
