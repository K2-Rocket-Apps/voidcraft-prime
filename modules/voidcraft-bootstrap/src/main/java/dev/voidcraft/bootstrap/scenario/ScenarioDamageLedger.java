package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * What the damage engine committed against the ships a scenario is watching.
 *
 * <p>Subscribed to the production damage engine the same way Issue #161's alert feed and repair are:
 * as a commit observer, told about each plan after it committed. It records counts, never
 * decides anything, and records nothing about a ship no run asked it to watch, so it is bounded by
 * the scenario's own fleet.
 */
public final class ScenarioDamageLedger implements DamageCommitObserver {

    /** The most ships watched at once. */
    static final int MAX_WATCHED = 64;

    /**
     * Committed damage against one ship.
     *
     * @param plans plans committed
     * @param blocksRemoved cells the plans removed
     * @param componentStrikes components the plans struck
     * @param lastCause the last plan's cause reference
     * @param lastTick the tick the last plan committed
     */
    public record Tally(int plans, int blocksRemoved, int componentStrikes, String lastCause, long lastTick) {
        static final Tally NONE = new Tally(0, 0, 0, "", -1L);
    }

    private final Map<ShipKey, Tally> watched = new LinkedHashMap<>();

    /**
     * Starts watching a ship.
     *
     * @param ship the ship
     */
    public void watch(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        if (!watched.containsKey(ship) && watched.size() >= MAX_WATCHED) {
            throw new IllegalStateException("at most " + MAX_WATCHED + " ships may be watched");
        }
        watched.putIfAbsent(ship, Tally.NONE);
    }

    /**
     * Stops watching a ship and forgets it.
     *
     * @param ship the ship
     */
    public void forget(ShipKey ship) {
        watched.remove(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * @param ship a watched ship
     * @return its tally, empty when it is not watched
     */
    public Optional<Tally> tally(ShipKey ship) {
        return Optional.ofNullable(watched.get(ship));
    }

    /** @return how many ships are watched */
    public int size() {
        return watched.size();
    }

    @Override
    public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
        Tally before = watched.get(plan.ship().ship());
        if (before == null) {
            return;
        }
        int removed = 0;
        for (BlockMutation mutation : plan.mutations()) {
            if (mutation instanceof BlockMutation.RemoveBlock) {
                removed++;
            }
        }
        watched.put(plan.ship().ship(), new Tally(before.plans() + 1, before.blocksRemoved() + removed,
                before.componentStrikes() + plan.componentStrikes().size(), plan.causeRef(), tick.tick()));
    }
}
