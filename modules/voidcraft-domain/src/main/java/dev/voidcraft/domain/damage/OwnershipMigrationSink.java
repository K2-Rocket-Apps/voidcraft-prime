package dev.voidcraft.domain.damage;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;

/**
 * Where a supported ownership migration is queued.
 *
 * <p>Issue #10 already owns bounded ownership migration; this is the seam that lets damage hand it
 * work without the damage pipeline depending on the component-discovery engine. Its shape is
 * exactly {@code IncrementalComponentDiscovery::enqueueOwnershipMigration}, so the production
 * wiring is a method reference and the test that proves the call is a real migration, not a mock.
 */
@FunctionalInterface
public interface OwnershipMigrationSink {

    /**
     * @param source the ship losing the region
     * @param target the successor already known to the caller
     * @param region the ship-local region to migrate
     * @param tick the committing tick
     * @return whether the job was queued; false when the migration queue is full
     */
    boolean enqueue(ShipKey source, ShipKey target, BlockRegion region, TickStamp tick);
}
