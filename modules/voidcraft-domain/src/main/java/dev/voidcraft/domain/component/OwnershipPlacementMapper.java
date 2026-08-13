package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;

/** Maps a source component placement into a split/merge successor's explicit local frame. */
@FunctionalInterface
public interface OwnershipPlacementMapper {

    /**
     * @param source component before ownership migration
     * @return placement expressed in the target ship's coordinate axes
     */
    ComponentPlacement placementInTarget(ComponentRecord source);

    /** Identity mapping for a split successor that preserves the source model grid. */
    OwnershipPlacementMapper SAME_LOCAL_FRAME = ComponentRecord::placement;
}
