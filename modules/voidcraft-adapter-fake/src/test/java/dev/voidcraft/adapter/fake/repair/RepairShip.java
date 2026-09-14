package dev.voidcraft.adapter.fake.repair;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A small sealed hull with one powered run through it, used by Issue #33's restoration cases.
 *
 * <p>Every cell is an ordinary authoritative block id: the seal catalog, the power discovery
 * rules, and the atmosphere rules read exactly what a player would place. No compartment, network,
 * or component is declared here — all of them are derived from this geometry by the production
 * systems, which is the whole point of asserting against it.
 *
 * <h2>Shape</h2>
 *
 * <p>A solid box spanning {@code x 0..8}, {@code y 0..2}, {@code z 0..4}, hollowed at {@code y=1}
 * over {@code x 1..7}, {@code z 1..3}. That leaves one sealed room of air with a one-cell-thick
 * hull all round it.
 *
 * <h2>The run</h2>
 *
 * <p>Along {@code y=1, z=1}: a generator at {@code x=1}, three conduits at {@code x=2,3,4}, and a
 * life-support unit at {@code x=5}. {@link #CRITICAL_CONDUIT} is the middle conduit, and it is the
 * only path from the plant to the unit — cutting it isolates life support without touching it, and
 * without touching the hull. A separate consumer hangs off the last conduit so the allocation has
 * a second, independently observable load.
 */
final class RepairShip {

    static final int MAX_X = 8;
    static final int MAX_Y = 2;
    static final int MAX_Z = 4;

    /** The hull surface, and the block a sealing repair restores. */
    static final BlockTypeId PLATING = AtmosphereTypes.HULL_PLATING;

    /** The generator feeding the whole run. */
    static final BlockCell GENERATOR = new BlockCell(1, 1, 1);

    /** The conduit immediately outboard of the plant. */
    static final BlockCell UPSTREAM_CONDUIT = new BlockCell(2, 1, 1);

    /** The single conduit every downstream load is fed through. */
    static final BlockCell CRITICAL_CONDUIT = new BlockCell(3, 1, 1);

    /** The last conduit of the run, aft of the cut and physically untouched by it. */
    static final BlockCell DOWNSTREAM_CONDUIT = new BlockCell(4, 1, 1);

    /** The life-support unit, fed only through {@link #CRITICAL_CONDUIT}. */
    static final BlockCell LIFE_SUPPORT = new BlockCell(5, 1, 1);

    /** An ordinary power consumer, also downstream of the cut. */
    static final BlockCell CONSUMER = new BlockCell(4, 1, 2);

    /**
     * The hull cell the breach cases open.
     *
     * <p>Chosen so its inboard neighbour is {@link #ROOM_SAMPLE}'s own air rather than one of the
     * run's blocks: a hole whose inside face is a conduit opens nothing, which is exactly the
     * mistake an arbitrary wall cell invites.
     */
    static final BlockCell BREACH_WALL = new BlockCell(6, 1, 0);

    /** An empty interior cell an emergency cable can be run through. */
    static final BlockCell SPARE_INTERIOR = new BlockCell(6, 1, 2);

    /** A sample cell well inside the room, used to read its gas. */
    static final BlockCell ROOM_SAMPLE = new BlockCell(6, 1, 1);

    private RepairShip() {
    }

    /**
     * The ship's authoritative blocks.
     *
     * @return an unmodifiable cell to block-type map; every cell not present is air
     */
    static Map<BlockCell, BlockTypeId> blocks() {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int x = 0; x <= MAX_X; x++) {
            for (int y = 0; y <= MAX_Y; y++) {
                for (int z = 0; z <= MAX_Z; z++) {
                    boolean interior = y == 1 && x >= 1 && x <= 7 && z >= 1 && z <= 3;
                    if (!interior) {
                        blocks.put(new BlockCell(x, y, z), PLATING);
                    }
                }
            }
        }
        blocks.put(GENERATOR, PowerTypes.GENERATOR_BLOCK);
        blocks.put(UPSTREAM_CONDUIT, PowerTypes.CONDUIT_BLOCK);
        blocks.put(CRITICAL_CONDUIT, PowerTypes.CONDUIT_BLOCK);
        blocks.put(DOWNSTREAM_CONDUIT, PowerTypes.CONDUIT_BLOCK);
        blocks.put(CONSUMER, PowerTypes.CONSUMER_BLOCK);
        blocks.put(LIFE_SUPPORT, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK);
        return Collections.unmodifiableMap(blocks);
    }
}
