package dev.voidcraft.domain.vessel;

import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;

/** A timed residency ticket on a region of the world, renewed while it is wanted and never persisted (ADR-0109 D7). */
@FunctionalInterface
public interface SiteTickets {

    /**
     * Keeps the chunks a box touches loaded for a little longer.
     *
     * @param dimension the dimension
     * @param worldBox the world blocks to keep resident
     */
    void renew(DimensionKey dimension, BlockRegion worldBox);
}
