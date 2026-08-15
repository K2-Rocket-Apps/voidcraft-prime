package dev.voidcraft.domain.station;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The authoritative index of which stations exist, on which ship, at which ship-local cell.
 *
 * <p>Three indexes, all maintained on mutation: by station id, by ship, and by
 * {@code (ship, cell)}. Every lookup the protocol performs — "what is at this cell", "what
 * stations does this ship have", "what role is this station" — is therefore a map read rather
 * than a scan. Nothing here walks blocks: a station exists because something bound it, and the
 * registry never goes looking.
 *
 * <p>Layouts are not modelled. There is no bridge, no deck, and no room; a ship's stations are
 * whatever was bound to it, which is what makes an arbitrary player-built layout work without
 * this class knowing any of its geometry.
 */
@CalledOn(ThreadRole.GAME)
public final class StationRegistry {

    private final Map<StationId, StationDescriptor> byId = new LinkedHashMap<>();
    private final Map<ShipKey, Set<StationId>> byShip = new LinkedHashMap<>();
    private final Map<ShipKey, Map<BlockCell, StationId>> byCell = new LinkedHashMap<>();
    private final List<StationBindingListener> listeners = new ArrayList<>();
    private long nextStationId = 1L;

    /**
     * Registers a listener told about binds and unbinds.
     *
     * @param listener the listener
     */
    public void addListener(StationBindingListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Binds a station to one ship-local cell.
     *
     * @param ship the ship
     * @param role what the station is for
     * @param cell the ship-local block the station occupies
     * @param sharing whether the station admits concurrent leases
     * @param tick the binding tick
     * @return the bound station
     * @throws IllegalArgumentException when the cell already carries a station
     */
    public StationDescriptor bind(
            ShipKey ship, StationRole role, BlockCell cell, ControlSharing sharing, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(sharing, "sharing");
        Objects.requireNonNull(tick, "tick");
        Map<BlockCell, StationId> cells = byCell.computeIfAbsent(ship, key -> new LinkedHashMap<>());
        StationId occupant = cells.get(cell);
        if (occupant != null) {
            throw new IllegalArgumentException(
                    "cell " + cell + " on " + ship + " already carries " + occupant);
        }
        StationDescriptor station =
                new StationDescriptor(new StationId(nextStationId++), ship, role, cell, sharing);
        byId.put(station.id(), station);
        byShip.computeIfAbsent(ship, key -> new LinkedHashSet<>()).add(station.id());
        cells.put(cell, station.id());
        for (StationBindingListener listener : listeners) {
            listener.onStationBound(station, tick);
        }
        return station;
    }

    /**
     * Removes one station.
     *
     * @param station the station
     * @param tick the removing tick
     * @return what was removed, empty when it was already gone
     */
    public Optional<StationDescriptor> unbind(StationId station, TickStamp tick) {
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(tick, "tick");
        StationDescriptor removed = byId.remove(station);
        if (removed == null) {
            return Optional.empty();
        }
        Set<StationId> ships = byShip.get(removed.ship());
        if (ships != null) {
            ships.remove(station);
            if (ships.isEmpty()) {
                byShip.remove(removed.ship());
            }
        }
        Map<BlockCell, StationId> cells = byCell.get(removed.ship());
        if (cells != null) {
            cells.remove(removed.cell());
            if (cells.isEmpty()) {
                byCell.remove(removed.ship());
            }
        }
        for (StationBindingListener listener : listeners) {
            listener.onStationUnbound(removed, tick);
        }
        return Optional.of(removed);
    }

    /**
     * One station by id.
     *
     * @param station the id
     * @return the descriptor, empty when unknown
     */
    public Optional<StationDescriptor> descriptor(StationId station) {
        return Optional.ofNullable(byId.get(Objects.requireNonNull(station, "station")));
    }

    /**
     * The station bound to one ship-local cell.
     *
     * @param ship the ship
     * @param cell the cell
     * @return the descriptor, empty when nothing is bound there
     */
    public Optional<StationDescriptor> at(ShipKey ship, BlockCell cell) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(cell, "cell");
        return Optional.ofNullable(byCell.getOrDefault(ship, Map.of()).get(cell))
                .map(byId::get);
    }

    /**
     * Every station on one ship, in station-id order.
     *
     * @param ship the ship
     * @return the stations
     */
    public List<StationDescriptor> stationsOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<StationDescriptor> stations = new ArrayList<>();
        for (StationId id : byShip.getOrDefault(ship, Set.of())) {
            StationDescriptor descriptor = byId.get(id);
            if (descriptor != null) {
                stations.add(descriptor);
            }
        }
        stations.sort(Comparator.comparingLong(station -> station.id().value()));
        return List.copyOf(stations);
    }

    /**
     * Every station on one ship whose role matches, in station-id order.
     *
     * @param ship the ship
     * @param role the role
     * @return the stations
     */
    public List<StationDescriptor> stationsOf(ShipKey ship, StationRole role) {
        Objects.requireNonNull(role, "role");
        return stationsOf(ship).stream().filter(station -> station.role().equals(role)).toList();
    }

    /**
     * How many stations are bound in total.
     *
     * @return the count
     */
    public int size() {
        return byId.size();
    }

    /**
     * Drops every station on a retired ship.
     *
     * <p>A retired ship is gone; the stations are not orphaned state to be reconciled later.
     * Unlike an unload, this does not fire {@link StationBindingListener#onStationUnbound}
     * per station: the lease service handles a retirement in one step through the same
     * lifecycle transition.
     *
     * @param transition the observed transition
     */
    public void onLifecycleTransition(ShipLifecycleTransition transition) {
        Objects.requireNonNull(transition, "transition");
        if (transition.to() != ShipLifecycleState.RETIRED) {
            return;
        }
        ShipKey ship = transition.after().ship();
        for (StationId id : Set.copyOf(byShip.getOrDefault(ship, Set.of()))) {
            byId.remove(id);
        }
        byShip.remove(ship);
        byCell.remove(ship);
    }
}
