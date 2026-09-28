package dev.voidcraft.domain.tractor;

import dev.voidcraft.domain.propulsion.ExternalWrenchSource;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The tractor wrenches P6 computed this tick, per ship, which {@code PropulsionSystem.publish}
 * folds into each ship's one actuator frame in P10 (ADR-0072 D1).
 *
 * <p>Each link writes two entries — the source's reaction and the target's pull — stamped with the
 * tick and the incarnation it was solved against. A ship held by several beams, or holding several,
 * receives their sum: several emitters' forces add, which is the owner's answer to the plan's open
 * question 4. A link that breaks in P7 or P8 has its entries cleared before P10, so a beam that let
 * go this tick never publishes this tick's force.
 *
 * <p>Bounded by live links: at most two entries per link, removed with the link.
 */
@CalledOn(ThreadRole.GAME)
public final class TractorWrenchLedger implements ExternalWrenchSource {

    private final Map<ShipKey, Map<Long, Entry>> byShip = new LinkedHashMap<>();

    /**
     * Records one link's wrench on one ship for this tick, replacing that link's previous entry.
     *
     * @param link the link id
     * @param ship the incarnation it was solved against
     * @param tick the solving tick
     * @param wrench the wrench on the ship's model axes about its centre of mass
     */
    public void put(long link, ShipHandle ship, TickStamp tick, Wrench wrench) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(wrench, "wrench");
        byShip.computeIfAbsent(ship.ship(), ignored -> new LinkedHashMap<>())
                .put(link, new Entry(ship, tick, wrench));
    }

    /**
     * Drops every entry a link wrote.
     *
     * @param link the link id
     */
    public void clearLink(long link) {
        byShip.values().forEach(entries -> entries.remove(link));
        byShip.values().removeIf(Map::isEmpty);
    }

    /**
     * Drops every entry on a ship.
     *
     * @param ship the ship
     */
    public void forgetShip(ShipKey ship) {
        byShip.remove(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * One link's entry on one ship, for diagnostics.
     *
     * @param link the link id
     * @param ship the ship
     * @return the wrench it last wrote there, stamped
     */
    public Optional<ExternalWrench> entry(long link, ShipKey ship) {
        Map<Long, Entry> entries = byShip.get(Objects.requireNonNull(ship, "ship"));
        if (entries == null) {
            return Optional.empty();
        }
        Entry entry = entries.get(link);
        return entry == null
                ? Optional.empty()
                : Optional.of(new ExternalWrench(entry.ship(), entry.tick(), entry.wrench()));
    }

    /** @return how many entries the ledger holds, for bounded diagnostics */
    public int size() {
        int count = 0;
        for (Map<Long, Entry> entries : byShip.values()) {
            count += entries.size();
        }
        return count;
    }

    /**
     * The sum of the newest entries on a ship, stamped with their tick and incarnation.
     *
     * <p>Only the newest tick's entries are summed, and the answer carries that tick's stamp rather
     * than the caller's, so {@code PropulsionSystem.publish}'s own freshness test is what discards a
     * sum no link refreshed this tick. Entries against an older incarnation of the ship are never
     * summed with a newer one's.
     */
    @Override
    public Optional<ExternalWrench> externalWrench(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Map<Long, Entry> entries = byShip.get(ship.ship());
        if (entries == null || entries.isEmpty()) {
            return Optional.empty();
        }
        Entry newest = null;
        for (Entry entry : entries.values()) {
            if (newest == null || entry.tick().isAfter(newest.tick())) {
                newest = entry;
            }
        }
        Wrench sum = Wrench.ZERO;
        for (Entry entry : entries.values()) {
            if (entry.tick().equals(newest.tick()) && entry.ship().equals(newest.ship())) {
                sum = sum.plus(entry.wrench());
            }
        }
        return Optional.of(new ExternalWrench(newest.ship(), newest.tick(), sum));
    }

    private record Entry(ShipHandle ship, TickStamp tick, Wrench wrench) {
    }
}
