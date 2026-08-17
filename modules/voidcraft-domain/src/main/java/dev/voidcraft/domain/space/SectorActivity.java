package dev.voidcraft.domain.space;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Which sectors hold something, and therefore which sectors the server keeps loaded
 * (ADR-0025 D5).
 *
 * <p>This is the record that answers "what is active?" without consulting a chunk manager. A
 * sector is active while it holds a hull, an observer, or a reservation; it goes dormant after a
 * grace period with none of those; and the count of active sectors is capped, which is what makes
 * the chunk-ticket budget a number rather than a hope.
 *
 * <p><b>Drift is a fact; a transition is a request.</b> {@link #placeShip} always accepts a hull
 * that has moved across a boundary under its own thrust — refusing would make the record disagree
 * with the world, which is worse than being over budget. Capacity is therefore enforced at
 * {@link #reserve}, the call a transition makes before anything moves, and drift that pushes a
 * sector over budget is reported every tick by {@link #tick} instead of being silently absorbed.
 *
 * <p><b>Thread ownership.</b> Server game thread.
 */
public final class SectorActivity {

    private final SectorLayout layout;
    private final SectorPolicy policy;

    private final Map<ShipKey, SectorIndex> shipSector = new LinkedHashMap<>();
    private final Map<SectorIndex, Set<ShipKey>> shipsBySector = new LinkedHashMap<>();
    private final Map<ActorKey, SectorIndex> observerSector = new LinkedHashMap<>();
    private final Map<SectorIndex, Set<ActorKey>> observersBySector = new LinkedHashMap<>();
    private final Map<SectorIndex, Integer> reservations = new LinkedHashMap<>();
    private final Map<SectorIndex, Long> emptySince = new LinkedHashMap<>();
    private final Set<SectorIndex> active = new LinkedHashSet<>();
    private final Set<SectorIndex> activatedSinceTick = new LinkedHashSet<>();

    /**
     * An empty activity record.
     *
     * @param layout the sector lattice
     * @param policy the bounds
     */
    public SectorActivity(SectorLayout layout, SectorPolicy policy) {
        this.layout = Objects.requireNonNull(layout, "layout");
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    /**
     * Record where a hull is.
     *
     * @param ship the hull
     * @param at its world position
     * @param tick the current tick
     * @return the sector it is now recorded in, or {@link SpaceFaultCode#OUTSIDE_ENVELOPE}
     */
    public SpaceResult<SectorIndex> placeShip(ShipKey ship, WorldPoint at, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(tick, "tick");
        SpaceResult<SectorIndex> found = layout.sectorOf(at);
        if (!found.isAvailable()) {
            return found;
        }
        SectorIndex sector = found.orElseThrow();
        SectorIndex previous = shipSector.get(ship);
        if (sector.equals(previous)) {
            return SpaceResult.of(sector);
        }
        if (previous != null) {
            detachShip(ship, previous, tick);
        }
        shipSector.put(ship, sector);
        shipsBySector.computeIfAbsent(sector, unused -> new LinkedHashSet<>()).add(ship);
        activate(sector);
        return SpaceResult.of(sector);
    }

    /**
     * Forget a hull, because it unloaded, retired, or was destroyed.
     *
     * @param ship the hull
     * @param tick the current tick
     */
    public void removeShip(ShipKey ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        SectorIndex sector = shipSector.remove(ship);
        if (sector != null) {
            detachShip(ship, sector, tick);
        }
    }

    /**
     * Record where an observer is. The server supplies the position; a client never does.
     *
     * @param observer the observer
     * @param at their world position
     * @param tick the current tick
     * @return the sector, or {@link SpaceFaultCode#OUTSIDE_ENVELOPE}
     */
    public SpaceResult<SectorIndex> placeObserver(
            ActorKey observer, WorldPoint at, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(tick, "tick");
        SpaceResult<SectorIndex> found = layout.sectorOf(at);
        if (!found.isAvailable()) {
            return found;
        }
        SectorIndex sector = found.orElseThrow();
        SectorIndex previous = observerSector.get(observer);
        if (sector.equals(previous)) {
            return SpaceResult.of(sector);
        }
        if (previous != null) {
            detachObserver(observer, previous, tick);
        }
        observerSector.put(observer, sector);
        observersBySector.computeIfAbsent(sector, unused -> new LinkedHashSet<>()).add(observer);
        activate(sector);
        return SpaceResult.of(sector);
    }

    /**
     * Forget an observer, because they disconnected or left the dimension.
     *
     * @param observer the observer
     * @param tick the current tick
     */
    public void removeObserver(ActorKey observer, TickStamp tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(tick, "tick");
        SectorIndex sector = observerSector.remove(observer);
        if (sector != null) {
            detachObserver(observer, sector, tick);
        }
    }

    /**
     * Hold a place in a sector for a hull that is about to arrive.
     *
     * <p>This is where capacity is enforced, because this is the only call that is a request. A
     * reservation keeps the sector active on its own, so a destination cannot go dormant between
     * a transition's prepare and its commit.
     *
     * @param sector the destination
     * @return how many reservations the sector now holds, or the reason it was refused
     */
    public SpaceResult<Integer> reserve(SectorIndex sector) {
        Objects.requireNonNull(sector, "sector");
        if (!layout.containsIndex(sector)) {
            return SpaceResult.unavailable(SpaceFaultCode.OUTSIDE_ENVELOPE, sector.toString());
        }
        int occupancy = shipCount(sector) + reservationCount(sector);
        if (occupancy >= policy.maxActiveShipsPerSector()) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.SECTOR_AT_CAPACITY, sector + " holds " + occupancy);
        }
        if (!active.contains(sector) && active.size() >= policy.maxActiveSectors()) {
            return SpaceResult.unavailable(
                    SpaceFaultCode.SECTOR_AT_CAPACITY,
                    "server holds " + active.size() + " active sectors");
        }
        reservations.merge(sector, 1, Integer::sum);
        activate(sector);
        return SpaceResult.of(reservationCount(sector));
    }

    /**
     * Give a reservation back. Safe to call for a sector holding none.
     *
     * @param sector the destination
     * @param tick the current tick
     */
    public void releaseReservation(SectorIndex sector, TickStamp tick) {
        Objects.requireNonNull(sector, "sector");
        Objects.requireNonNull(tick, "tick");
        Integer held = reservations.get(sector);
        if (held == null) {
            return;
        }
        if (held <= 1) {
            reservations.remove(sector);
        } else {
            reservations.put(sector, held - 1);
        }
        noteIfEmpty(sector, tick);
    }

    /**
     * Age the dormancy clock and report what changed.
     *
     * @param tick the current tick
     * @return what became active, what went dormant, and what is over budget
     */
    public SectorTickResult tick(TickStamp tick) {
        Objects.requireNonNull(tick, "tick");
        List<SectorIndex> deactivated = new ArrayList<>();
        for (Map.Entry<SectorIndex, Long> entry : List.copyOf(emptySince.entrySet())) {
            if (tick.tick() - entry.getValue() >= policy.dormancyGraceTicks()) {
                SectorIndex sector = entry.getKey();
                if (isEmpty(sector)) {
                    active.remove(sector);
                    activatedSinceTick.remove(sector);
                    emptySince.remove(sector);
                    shipsBySector.remove(sector);
                    observersBySector.remove(sector);
                    deactivated.add(sector);
                }
            }
        }
        List<SectorIndex> over = new ArrayList<>();
        for (SectorIndex sector : active) {
            if (shipCount(sector) > policy.maxActiveShipsPerSector()) {
                over.add(sector);
            }
        }
        List<SectorIndex> activated = List.copyOf(activatedSinceTick);
        activatedSinceTick.clear();
        // The server-wide budget is enforced at reserve, which is the only call that is a request.
        // Drift can still push the count past it, and a review pointed out that the count which
        // actually maps to chunk tickets was the one nothing reported. It is reported here for the
        // same reason per-sector overflow is: over budget and visible beats over budget and quiet.
        boolean overBudget = active.size() > policy.maxActiveSectors();
        return new SectorTickResult(activated, deactivated, active.size(), over, overBudget);
    }

    /**
     * Which sector a hull is in.
     *
     * @param ship the hull
     * @return the sector, or empty when the hull is unknown
     */
    public Optional<SectorIndex> sectorOf(ShipKey ship) {
        return Optional.ofNullable(shipSector.get(Objects.requireNonNull(ship, "ship")));
    }

    /**
     * Which sector an observer is in.
     *
     * @param observer the observer
     * @return the sector, or empty when the observer is unknown
     */
    public Optional<SectorIndex> sectorOfObserver(ActorKey observer) {
        return Optional.ofNullable(
                observerSector.get(Objects.requireNonNull(observer, "observer")));
    }

    /**
     * The hulls in a sector.
     *
     * @param sector the sector
     * @return the hulls, in arrival order
     */
    public Set<ShipKey> shipsIn(SectorIndex sector) {
        Set<ShipKey> ships = shipsBySector.get(Objects.requireNonNull(sector, "sector"));
        return ships == null ? Set.of() : new LinkedHashSet<>(ships);
    }

    /** @return the active sectors, which are exactly the ones a chunk ticket is held for */
    public Set<SectorIndex> activeSectors() {
        return new LinkedHashSet<>(active);
    }

    /**
     * Whether a sector is active.
     *
     * @param sector the sector
     * @return true when it holds a hull, an observer, or a reservation, or is inside its grace
     */
    public boolean isActive(SectorIndex sector) {
        return active.contains(Objects.requireNonNull(sector, "sector"));
    }

    /**
     * How many reservations a sector holds.
     *
     * @param sector the sector
     * @return the count
     */
    public int reservationCount(SectorIndex sector) {
        return reservations.getOrDefault(Objects.requireNonNull(sector, "sector"), 0);
    }

    /**
     * How many hulls a sector holds.
     *
     * @param sector the sector
     * @return the count
     */
    public int shipCount(SectorIndex sector) {
        Set<ShipKey> ships = shipsBySector.get(Objects.requireNonNull(sector, "sector"));
        return ships == null ? 0 : ships.size();
    }

    private void detachShip(ShipKey ship, SectorIndex sector, TickStamp tick) {
        Set<ShipKey> ships = shipsBySector.get(sector);
        if (ships != null) {
            ships.remove(ship);
            if (ships.isEmpty()) {
                shipsBySector.remove(sector);
            }
        }
        noteIfEmpty(sector, tick);
    }

    private void detachObserver(ActorKey observer, SectorIndex sector, TickStamp tick) {
        Set<ActorKey> observers = observersBySector.get(sector);
        if (observers != null) {
            observers.remove(observer);
            if (observers.isEmpty()) {
                observersBySector.remove(sector);
            }
        }
        noteIfEmpty(sector, tick);
    }

    private void activate(SectorIndex sector) {
        if (active.add(sector)) {
            activatedSinceTick.add(sector);
        }
        emptySince.remove(sector);
    }

    private void noteIfEmpty(SectorIndex sector, TickStamp tick) {
        if (isEmpty(sector)) {
            emptySince.putIfAbsent(sector, tick.tick());
        } else {
            emptySince.remove(sector);
        }
    }

    private boolean isEmpty(SectorIndex sector) {
        return shipCount(sector) == 0
                && !observersBySector.containsKey(sector)
                && reservationCount(sector) == 0;
    }
}
