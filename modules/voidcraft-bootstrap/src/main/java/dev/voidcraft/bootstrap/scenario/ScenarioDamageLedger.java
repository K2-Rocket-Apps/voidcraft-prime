package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.EnumMap;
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
 *
 * <p>It is also a shield effect hook, beside the alert feed and the impact broadcast, so a scenario
 * can say what each shot did to a shield in the shield system's own numbers — how much a face
 * absorbed and whether that hit collapsed it — instead of inferring it from two charge readings a
 * recharge tick or a recovery may sit between.
 */
public final class ScenarioDamageLedger implements DamageCommitObserver, ShieldFailureEffectHook {

    /** The most ships watched at once. */
    static final int MAX_WATCHED = 64;

    /**
     * Committed damage against one ship.
     *
     * @param plans plans committed
     * @param blocksRemoved cells the plans removed
     * @param componentStrikes components the plans struck
     * @param cellsDamaged cells whose integrity a plan lowered, destroyed or not; a plan a shield
     *     absorbed in full commits with none
     * @param lastCause the last plan's cause reference
     * @param lastTick the tick the last plan committed
     */
    public record Tally(int plans, int blocksRemoved, int componentStrikes, int cellsDamaged, String lastCause,
            long lastTick) {
        static final Tally NONE = new Tally(0, 0, 0, 0, "", -1L);

        /** @return whether any cell or component has been damaged */
        public boolean hullTouched() {
            return blocksRemoved > 0 || componentStrikes > 0 || cellsDamaged > 0;
        }
    }

    /**
     * Committed shield impacts on one ship.
     *
     * @param hits impacts the shield system committed
     * @param absorbed energy the faces absorbed across them
     * @param collapses impacts that collapsed the face they struck
     * @param hitsByRegion impacts per face
     * @param last the most recent impact
     */
    public record ShieldTally(int hits, long absorbed, int collapses, Map<ShieldRegion, Integer> hitsByRegion,
            Optional<ShieldImpactEvent> last) {
        static final ShieldTally NONE = new ShieldTally(0, 0L, 0, Map.of(), Optional.empty());

        public ShieldTally {
            hitsByRegion = Map.copyOf(hitsByRegion);
            Objects.requireNonNull(last, "last");
        }

        ShieldTally plus(ShieldImpactEvent event) {
            Map<ShieldRegion, Integer> regions = new EnumMap<>(ShieldRegion.class);
            regions.putAll(hitsByRegion);
            regions.merge(event.region(), 1, Integer::sum);
            return new ShieldTally(hits + 1, absorbed + event.absorbedEnergy(), collapses + (event.collapsed() ? 1 : 0),
                    regions, Optional.of(event));
        }
    }

    /** The most distinct hit causes remembered per watched ship. */
    static final int MAX_CAUSES = 256;

    private final Map<ShipKey, Tally> watched = new LinkedHashMap<>();
    private final Map<ShipKey, java.util.Set<String>> causes = new LinkedHashMap<>();
    private final Map<ShipKey, ShieldTally> shieldHits = new LinkedHashMap<>();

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
        causes.remove(ship);
        shieldHits.remove(ship);
    }

    /**
     * @param ship a watched ship
     * @return its tally, empty when it is not watched
     */
    public Optional<Tally> tally(ShipKey ship) {
        return Optional.ofNullable(watched.get(ship));
    }

    /**
     * The cause references of every plan committed against a watched ship, so a hit can be
     * attributed to the shot that caused it.
     *
     * @param ship a watched ship
     * @return the causes, bounded, oldest first
     */
    public java.util.Set<String> causesOn(ShipKey ship) {
        return java.util.Set.copyOf(causes.getOrDefault(ship, java.util.Set.of()));
    }

    /**
     * @param ship a watched ship
     * @return the shield impacts committed on it since it was first watched; none when unwatched
     */
    public ShieldTally shieldTally(ShipKey ship) {
        return shieldHits.getOrDefault(Objects.requireNonNull(ship, "ship"), ShieldTally.NONE);
    }

    @Override
    public void onShieldImpact(ShieldImpactEvent event) {
        if (watched.containsKey(event.ship())) {
            shieldHits.merge(event.ship(), ShieldTally.NONE.plus(event), (was, ignored) -> was.plus(event));
        }
    }

    @Override
    public void onShieldFailure(ShieldFailureEvent event) {
        // Collapses are counted from the impact that caused them; a failure from heat or overcharge
        // is already announced by the narrator from the committed region state.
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
        java.util.Set<String> seen = causes.computeIfAbsent(plan.ship().ship(),
                ignored -> new java.util.LinkedHashSet<>());
        if (seen.size() < MAX_CAUSES) {
            seen.add(plan.causeRef());
        }
        watched.put(plan.ship().ship(), new Tally(before.plans() + 1, before.blocksRemoved() + removed,
                before.componentStrikes() + plan.componentStrikes().size(),
                before.cellsDamaged() + plan.integrityChanges().size(), plan.causeRef(), tick.tick()));
    }
}
