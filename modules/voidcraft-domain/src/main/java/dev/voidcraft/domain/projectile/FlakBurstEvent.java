package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One committed flak burst (Issue #716): where the server detonated a shell, why, and which ships its
 * bounded blast submitted damage requests against. Presentation reads it; it decides nothing. The seed
 * is the shell's key, so every client draws the same fragment cloud for the same burst.
 *
 * @param key the shell
 * @param dimension where it burst
 * @param grade the firing mount's class
 * @param point the authoritative burst point, world space
 * @param trigger what burst it
 * @param tick the burst tick
 * @param hits the requests submitted, nearest first; empty for an airburst that reached nothing
 * @param shellEnergy the energy the shell carried; the hits' energies never sum past it
 */
public record FlakBurstEvent(
        ProjectileKey key,
        DimensionKey dimension,
        ComponentGrade grade,
        WorldPoint point,
        FlakFuseTrigger trigger,
        TickStamp tick,
        List<Hit> hits,
        int shellEnergy) {

    public FlakBurstEvent {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(trigger, "trigger");
        Objects.requireNonNull(tick, "tick");
        hits = List.copyOf(Objects.requireNonNull(hits, "hits"));
        int total = hits.stream().mapToInt(Hit::energy).sum();
        if (total > shellEnergy) {
            throw new IllegalArgumentException("a burst must not submit more than its shell carried");
        }
    }

    /** @return the deterministic seed every client derives the fragment cloud from */
    public long seed() {
        return key.value();
    }

    /**
     * One submitted request.
     *
     * @param ship the ship it was submitted against
     * @param anchor the world point the request was anchored at
     * @param energy its energy
     * @param direct true for the ship the shell actually met (contact), false for splash
     * @param terrain true for the world-block share of a ground burst, which names no ship
     */
    public record Hit(Optional<ShipKey> ship, WorldPoint anchor, int energy, boolean direct, boolean terrain) {
        public Hit {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(anchor, "anchor");
            if (energy <= 0) {
                throw new IllegalArgumentException("a hit carries positive energy");
            }
            if (terrain == ship.isPresent()) {
                throw new IllegalArgumentException("a hit names a ship exactly when it is not terrain");
            }
        }
    }
}
