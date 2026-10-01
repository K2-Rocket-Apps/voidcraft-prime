package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockRegion;

/**
 * Something in the Cosco's plan that paints cells: a stairwell, a special room, an airlock.
 *
 * <p>A feature is a few numbers, never a block list, so the plan's memory is proportional to how many
 * features it has rather than to how many blocks they cover. The generator asks each feature whose
 * box meets a section to paint that section, in the order of their {@link Phase}, so a later phase
 * paints over an earlier one.
 */
interface CoscoFeature {

    /** When a feature paints, relative to the others. */
    enum Phase {
        /** Rooms that replace the district plan within their box: they clear and furnish it. */
        ROOM,
        /** Vertical structure that cuts through rooms and floors: stairwells, shafts, flights. */
        STRUCTURE,
        /** Fittings placed after structure: pads, furniture that must not be cut. */
        FITTING,
        /** Modules that replace the pressure hull itself: airlocks, hangar doors. Painted after bulkheads. */
        HULL
    }

    /** @return every cell the feature may paint lies inside this box */
    BlockRegion box();

    /** @return when it paints */
    Phase phase();

    /**
     * Paints the feature's cells that lie in a section.
     *
     * @param canvas the section
     */
    void paint(SectionCanvas canvas);
}
