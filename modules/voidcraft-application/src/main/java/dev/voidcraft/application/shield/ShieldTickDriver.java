package dev.voidcraft.application.shield;

import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.model.shield.ShieldPowerView;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Applies the Issue #21 shield power phases without naming a game runtime.
 *
 * <p>P3 declares each region's demand as transient reservations so the P5 allocation solve sees
 * this tick's shield load; P5, after that solve, advances the quadrants; P8 commits staged
 * region states and bounded damage intents. An idle server declares nothing and commits
 * nothing.
 */
@CalledOn(ThreadRole.GAME)
public final class ShieldTickDriver {

    private final ShieldPowerSystem shields;

    /**
     * @param shields the authoritative shield power system
     */
    public ShieldTickDriver(ShieldPowerSystem shields) {
        this.shields = Objects.requireNonNull(shields, "shields");
    }

    /**
     * P3: reserve this tick's recharge and overcharge demand on the region's emitters.
     *
     * @param ship the incarnation
     * @param tick the ingesting tick
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        shields.declareDemand(ship, tick);
    }

    /**
     * P5, after the power solve: advance every region against the served shares.
     *
     * @param ship the incarnation
     * @param tick the solving tick
     * @return the power view, empty when the ship is not live
     */
    @CalledIn(TickPhase.P5_SOLVE_POWER)
    public Optional<ShieldPowerView> step(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        return shields.step(ship, tick);
    }

    /**
     * P8: commit staged region states, damage intents, causal facts, and failure hooks.
     *
     * @param ship the incarnation
     * @param tick the committing tick
     * @return how many consequences committed
     */
    @CalledIn(TickPhase.P8_COMMIT)
    public int commit(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        return shields.commitQueued(ship, tick);
    }
}
