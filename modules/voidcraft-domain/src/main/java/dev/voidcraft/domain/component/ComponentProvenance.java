package dev.voidcraft.domain.component;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationSource;
import java.util.Objects;

/** Persistent-in-memory explanation of the physical block that authored a live component. */
public record ComponentProvenance(
        ComponentKey component,
        ShipKey ship,
        BlockCell upstreamCell,
        BlockTypeId upstreamBlock,
        InvalidationSource source,
        TickStamp discoveredAt,
        TickStamp verifiedAt,
        long causalSequence) {

    public ComponentProvenance {
        Objects.requireNonNull(component, "component");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(upstreamCell, "upstreamCell");
        Objects.requireNonNull(upstreamBlock, "upstreamBlock");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(discoveredAt, "discoveredAt");
        Objects.requireNonNull(verifiedAt, "verifiedAt");
        if (verifiedAt.tick() < discoveredAt.tick()) {
            throw new IllegalArgumentException("verification cannot precede discovery");
        }
        if (causalSequence <= 0L) {
            throw new IllegalArgumentException("causal sequence must be positive");
        }
    }

    /** Updates the last authoritative block verification without losing first discovery. */
    public ComponentProvenance reverified(
            ShipKey currentShip,
            BlockTypeId currentBlock,
            InvalidationSource currentSource,
            TickStamp tick,
            long sequence) {
        return new ComponentProvenance(
                component,
                currentShip,
                upstreamCell,
                currentBlock,
                currentSource,
                discoveredAt,
                tick,
                sequence);
    }

    /** Moves physical provenance into a successor ship's explicitly mapped local cell. */
    public ComponentProvenance migrated(
            ShipKey successor,
            BlockCell successorCell,
            TickStamp tick,
            long sequence) {
        return new ComponentProvenance(
                component,
                successor,
                successorCell,
                upstreamBlock,
                InvalidationSource.OWNERSHIP_MIGRATION,
                discoveredAt,
                tick,
                sequence);
    }
}
