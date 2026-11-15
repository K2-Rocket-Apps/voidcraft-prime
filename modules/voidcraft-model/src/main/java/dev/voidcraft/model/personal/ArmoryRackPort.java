package dev.voidcraft.model.personal;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;

/**
 * The physical side of a phaser armory rack (ADR-0149): what it holds is an inventory in the world, which the domain
 * never touches. The domain asks how many watts the rack wants, reserves them on the ship's network, and tells the
 * rack what the network actually served.
 */
public interface ArmoryRackPort {

    /** Watts one charging slot draws: 1 W, which a rack turns into {@link #MILLI_EU_PER_WATT_TICK} a tick. */
    int WATTS_PER_SLOT = 1;

    /**
     * Milli-EU stored per watt-tick served: a charger is half efficient, so 1 W charges 10 EU a second. A weapon's
     * shot energy is the same unit a ship mount's capacitor counts, where one watt-tick is one EU; the rack's loss is
     * what keeps it from being a free source.
     */
    long MILLI_EU_PER_WATT_TICK = 500L;

    /**
     * @param dimension the ship's dimension
     * @param ship the rack's ship
     * @param cell the rack's ship-local cell
     * @return watts it wants this tick, non-negative
     */
    int demandWatts(DimensionKey dimension, ShipKey ship, BlockCell cell);

    /**
     * Applies what the ship served.
     *
     * @param dimension the ship's dimension
     * @param ship the rack's ship
     * @param cell the rack's ship-local cell
     * @param servedWatts watts served this tick, non-negative
     * @param tick the server tick
     */
    void deliver(DimensionKey dimension, ShipKey ship, BlockCell cell, int servedWatts, long tick);

    /** @return a port with no racks, for pure-domain callers */
    static ArmoryRackPort none() {
        return new ArmoryRackPort() {
            @Override
            public int demandWatts(DimensionKey dimension, ShipKey ship, BlockCell cell) {
                return 0;
            }

            @Override
            public void deliver(DimensionKey dimension, ShipKey ship, BlockCell cell, int servedWatts, long tick) {
            }
        };
    }
}
