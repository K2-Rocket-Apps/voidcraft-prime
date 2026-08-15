package dev.voidcraft.domain.station;

import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.time.TickStamp;

/**
 * Told when a physical station appears or disappears.
 *
 * <p>Unbinding is what happens when someone mines the console. The lease service listens so a
 * lease cannot outlive the block it was taken at; nothing else in the protocol polls the registry
 * looking for stations that vanished.
 */
public interface StationBindingListener {

    /**
     * A station was bound to a ship-local cell.
     *
     * @param station the new station
     * @param tick the binding tick
     */
    default void onStationBound(StationDescriptor station, TickStamp tick) {
    }

    /**
     * A station was unbound.
     *
     * @param station the station as it was before removal
     * @param tick the removing tick
     */
    default void onStationUnbound(StationDescriptor station, TickStamp tick) {
    }
}
