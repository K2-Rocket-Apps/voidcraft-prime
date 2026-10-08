package dev.voidcraft.domain.crew;

import dev.voidcraft.model.crew.CrewPriority;
import dev.voidcraft.model.crew.CrewReachability;
import dev.voidcraft.model.crew.CrewWork;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.StationRole;
import java.util.Objects;
import java.util.Optional;

/**
 * One piece of work as a producer reports it to the board (ADR-0112 D2).
 *
 * <p>A producer — the damage-control feed, a posted order, later an enemy captain — names the work by a key of
 * its own and reports it as often as it likes; the board turns repeated reports of the same key into one task
 * whose revision moves only when the work does.
 *
 * @param sourceKey the producer's stable name for the work, unique per ship
 * @param role the role that does it
 * @param work what is to be done
 * @param priority how much it matters
 * @param location its ship-local cell, when it has one
 * @param reachability whether it can be got to
 * @param sourceVersion the producer's version of it
 */
public record CrewTaskReport(
        String sourceKey,
        StationRole role,
        CrewWork work,
        CrewPriority priority,
        Optional<BlockCell> location,
        CrewReachability reachability,
        long sourceVersion) {

    public CrewTaskReport {
        Objects.requireNonNull(sourceKey, "sourceKey");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(work, "work");
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(reachability, "reachability");
    }
}
