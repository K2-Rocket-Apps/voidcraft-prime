package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The canonical multi-deck hull of Issue #31's torpedo cascade, as ordinary blocks.
 *
 * <p>One definition, two consumers. Issue #31's in-process acceptance gate builds its fake-backed
 * ship from {@link #blocks()} ({@code CascadeShip} delegates here), and Issue #107's {@code fixture
 * cascade} verb commits the very same map onto a real Valkyrien Skies plate through the Ship API's
 * block commit. A live run and the in-process gate therefore fire at the same hull by construction
 * rather than by two hand-kept copies agreeing.
 *
 * <p>Ship-local, {@code +X} port, {@code +Y} up, {@code +Z} the bow — the Helm's Forward and the
 * shields' FORWARD face (ADR-0062; Issue #31 first laid this hull out calling {@code +Z} aft, which is
 * why its flank names were once the other way round); the hull spans
 * {@code x 0..12}, {@code y 0..12}, {@code z 0..8}. Six decks of air at {@code y = 1, 3, 5, 7, 9,
 * 11}; the starboard flank is ceramic armour over hull plating; Deck 6 (the top deck) is split by a
 * centreline bulkhead with one powered blast door; two independent vertical power trunks rise from
 * a Deck 1 plant, and Deck 6 starboard is fed through exactly one conduit at {@link
 * #CRITICAL_CONDUIT_CELL}, immediately inboard of the flank a torpedo on the approach bearing meets
 * first, so losing that one block isolates the starboard maneuvering thruster and starboard life support
 * forward of it. {@code CascadeShip}'s javadoc carries the full reasoning for each cell.
 */
public final class DevCascadeHull {

    /** Outer hull extent, inclusive. */
    public static final int MAX_X = 12;

    public static final int MAX_Y = 12;

    public static final int MAX_Z = 8;

    /** Air level of the topmost deck, the one a torpedo on the approach bearing opens. */
    public static final int DECK_6_Y = 11;

    /** The centreline partition column; only Deck 6 carries it. */
    public static final int PARTITION_X = 6;

    /** Deck 6's centreline in {@code z}: the bearing a torpedo runs in on. */
    public static final int APPROACH_Z = 4;

    static final BlockTypeId ARMOUR = new BlockTypeId("minecraft", "reinforced_deepslate");
    static final BlockTypeId PLATING = AtmosphereTypes.HULL_PLATING;
    static final BlockTypeId THRUSTER_BLOCK = new BlockTypeId("voidcraft", "thruster");
    static final BlockTypeId EMITTER_BLOCK = new BlockTypeId("voidcraft", "shield_emitter");

    /** The aimed-at armour cell on the starboard flank of Deck 6. */
    public static final BlockCell IMPACT_ARMOUR_CELL = new BlockCell(0, DECK_6_Y, APPROACH_Z);

    /** Deck 6 starboard's single feed, inboard of the impact cell. */
    public static final BlockCell CRITICAL_CONDUIT_CELL = new BlockCell(2, DECK_6_Y, APPROACH_Z);

    /** The last conduit of the Deck 6 starboard run, forward of the blast and physically untouched by it. */
    public static final BlockCell DOWNSTREAM_CONDUIT_CELL = new BlockCell(2, DECK_6_Y, 6);

    /** The starboard maneuvering thruster, fed only through {@link #CRITICAL_CONDUIT_CELL}. */
    public static final BlockCell STARBOARD_THRUSTER_CELL = new BlockCell(2, DECK_6_Y, 7);

    /** The port maneuvering thruster, on the other trunk. */
    public static final BlockCell PORT_THRUSTER_CELL = new BlockCell(10, DECK_6_Y, 7);

    /** The lower maneuvering pair, on Deck 1 and fed straight off the plant. */
    public static final BlockCell LOWER_STARBOARD_THRUSTER_CELL = new BlockCell(2, 1, 3);

    public static final BlockCell LOWER_PORT_THRUSTER_CELL = new BlockCell(10, 1, 3);

    /** Life support serving Deck 6 starboard, also downstream of the critical conduit. */
    public static final BlockCell STARBOARD_LIFE_SUPPORT_CELL = new BlockCell(3, DECK_6_Y, 6);

    /** Life support serving Deck 6 port, on the independent trunk. */
    public static final BlockCell PORT_LIFE_SUPPORT_CELL = new BlockCell(9, DECK_6_Y, 6);

    /** The powered blast door in Deck 6's partition. */
    public static final BlockCell BULKHEAD_CELL = new BlockCell(PARTITION_X, DECK_6_Y, 4);

    /** The starboard shield emitter's mount, on Deck 5 and clear of the breach. */
    public static final BlockCell STARBOARD_EMITTER_CELL = new BlockCell(4, 9, 2);

    /** A sample cell well inside Deck 6 starboard. */
    public static final BlockCell DECK_6_STARBOARD_SAMPLE = new BlockCell(4, DECK_6_Y, 6);

    /** A sample cell well inside Deck 6 port. */
    public static final BlockCell DECK_6_PORT_SAMPLE = new BlockCell(8, DECK_6_Y, 6);

    private DevCascadeHull() {
    }

    /**
     * The hull's authoritative blocks.
     *
     * @return an unmodifiable cell to block-type map; every cell not present is air
     */
    public static Map<BlockCell, BlockTypeId> blocks() {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        shell(blocks);
        decks(blocks);
        partition(blocks);
        plant(blocks);
        trunks(blocks);
        deck6Distribution(blocks);
        return Collections.unmodifiableMap(blocks);
    }

    /** The pressure hull: two layers on each flank, one everywhere else. */
    private static void shell(Map<BlockCell, BlockTypeId> blocks) {
        for (int x = 0; x <= MAX_X; x++) {
            for (int y = 0; y <= MAX_Y; y++) {
                for (int z = 0; z <= MAX_Z; z++) {
                    boolean flank = x <= 1 || x >= MAX_X - 1;
                    boolean cap = y == 0 || y == MAX_Y || z == 0 || z == MAX_Z;
                    if (!flank && !cap) {
                        continue;
                    }
                    boolean armour = x == 0 || x == MAX_X;
                    blocks.put(new BlockCell(x, y, z), armour ? ARMOUR : PLATING);
                }
            }
        }
    }

    /** Five floors, which is what makes the six decks separate compartments. */
    private static void decks(Map<BlockCell, BlockTypeId> blocks) {
        for (int y = 2; y < MAX_Y; y += 2) {
            for (int x = 2; x < MAX_X - 1; x++) {
                for (int z = 1; z < MAX_Z; z++) {
                    blocks.put(new BlockCell(x, y, z), PLATING);
                }
            }
        }
    }

    /** Deck 6's centreline partition, with the one blast door that joins its halves. */
    private static void partition(Map<BlockCell, BlockTypeId> blocks) {
        for (int z = 1; z < MAX_Z; z++) {
            BlockCell cell = new BlockCell(PARTITION_X, DECK_6_Y, z);
            blocks.put(cell, cell.equals(BULKHEAD_CELL)
                    ? AtmosphereTypes.BLAST_DOOR
                    : AtmosphereTypes.BULKHEAD_PLATING);
        }
    }

    /**
     * Deck 1's generation and storage, and the cross-run that feeds both trunks.
     *
     * <p>The cross-run hugs the aft bulkhead at {@code z = 1} rather than crossing the middle
     * of the deck. A run at {@code z = 2} was the first draft, and it walled Deck 1 into two rooms:
     * a solid line spanning the deck's whole width is a partition whether or not it was meant as
     * one, and the compartment count is derived from geometry, not intent.
     */
    private static void plant(Map<BlockCell, BlockTypeId> blocks) {
        for (int x = 2; x <= 10; x++) {
            blocks.put(new BlockCell(x, 1, 1), PowerTypes.CONDUIT_BLOCK);
        }
        blocks.put(new BlockCell(3, 1, 2), PowerTypes.REACTOR_CORE_BLOCK);
        blocks.put(new BlockCell(5, 1, 2), PowerTypes.REACTOR_CORE_BLOCK);
        blocks.put(new BlockCell(7, 1, 2), PowerTypes.REACTOR_CORE_BLOCK);
        blocks.put(new BlockCell(9, 1, 2), PowerTypes.REACTOR_CORE_BLOCK);
        blocks.put(new BlockCell(4, 1, 2), PowerTypes.STORAGE_BLOCK);
        blocks.put(new BlockCell(8, 1, 2), PowerTypes.STORAGE_BLOCK);
        blocks.put(LOWER_STARBOARD_THRUSTER_CELL, THRUSTER_BLOCK);
        blocks.put(LOWER_PORT_THRUSTER_CELL, THRUSTER_BLOCK);
    }

    /** Two vertical trunks, deliberately not cross-linked above Deck 1. */
    private static void trunks(Map<BlockCell, BlockTypeId> blocks) {
        // The two cells that join each trunk to the Deck 1 cross-run.
        blocks.put(new BlockCell(2, 1, 2), PowerTypes.CONDUIT_BLOCK);
        blocks.put(new BlockCell(10, 1, 2), PowerTypes.CONDUIT_BLOCK);
        for (int y = 2; y <= DECK_6_Y; y++) {
            blocks.put(new BlockCell(2, y, 2), PowerTypes.CONDUIT_BLOCK);
            blocks.put(new BlockCell(10, y, 2), PowerTypes.CONDUIT_BLOCK);
        }
        // Deck 5's branch to the starboard shield emitter's mount.
        blocks.put(new BlockCell(3, 9, 2), PowerTypes.CONDUIT_BLOCK);
        // The bulkhead's own feed, deliberately routed up from Deck 5 rather than across Deck 6.
        // A blast door fed from inside the compartment it exists to seal loses its motor to the
        // same hit that breaches the room, and can never close — a real failure mode, but not the
        // one this scenario is about. Running it off the trunk one deck down keeps the door powered
        // when Deck 6 starboard is not, which is what makes "the bulkhead reacted" a fact about the door
        // rather than an accident of where the blast stopped. The branch stops short of Deck 5's
        // port half so it does not partition that deck the way an earlier draft's did.
        for (int x = 2; x <= PARTITION_X; x++) {
            blocks.put(new BlockCell(x, 9, 3), PowerTypes.CONDUIT_BLOCK);
        }
        blocks.put(new BlockCell(PARTITION_X, 9, APPROACH_Z), PowerTypes.CONDUIT_BLOCK);
        blocks.put(new BlockCell(PARTITION_X, 10, APPROACH_Z), PowerTypes.CONDUIT_BLOCK);
    }

    /** Deck 6's two independent distribution runs. */
    private static void deck6Distribution(Map<BlockCell, BlockTypeId> blocks) {
        // Starboard: the single feed at CRITICAL_CONDUIT_CELL, then forward to the thruster.
        for (int z = 2; z <= 6; z++) {
            blocks.put(new BlockCell(2, DECK_6_Y, z), PowerTypes.CONDUIT_BLOCK);
        }
        blocks.put(new BlockCell(3, DECK_6_Y, 5), PowerTypes.CONDUIT_BLOCK);
        blocks.put(new BlockCell(2, DECK_6_Y, 7), THRUSTER_BLOCK);
        blocks.put(STARBOARD_LIFE_SUPPORT_CELL, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK);
        blocks.put(STARBOARD_EMITTER_CELL, EMITTER_BLOCK);
        // Port: the mirror image of the starboard run, fed from the other trunk and unaffected by
        // the starboard breach. Mirrored rather than merely equivalent, because a run that reaches one
        // cell further inboard than its opposite number spans the deck's whole width and silently
        // partitions the compartment it was meant to serve — which is exactly what an earlier
        // draft of this rig did, and what CascadeFixtureTest's compartment count caught.
        for (int z = 2; z <= 6; z++) {
            blocks.put(new BlockCell(10, DECK_6_Y, z), PowerTypes.CONDUIT_BLOCK);
        }
        blocks.put(new BlockCell(9, DECK_6_Y, 5), PowerTypes.CONDUIT_BLOCK);
        blocks.put(new BlockCell(10, DECK_6_Y, 7), THRUSTER_BLOCK);
        blocks.put(PORT_LIFE_SUPPORT_CELL, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK);
    }
}
