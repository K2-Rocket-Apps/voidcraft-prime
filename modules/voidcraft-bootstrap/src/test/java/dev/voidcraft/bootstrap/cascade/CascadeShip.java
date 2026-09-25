package dev.voidcraft.bootstrap.cascade;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The canonical multi-deck ship Issue #31's vertical slice is scripted against.
 *
 * <p>Every cell below is an ordinary authoritative block: the seal catalog, the damage material
 * catalog, and the power/atmosphere discovery rules read exactly the same block ids a player would
 * place. Nothing here is a test-only marker, and no compartment, network, or shield region is
 * declared — they are all derived from this geometry by the production systems.
 *
 * <h2>Frame</h2>
 *
 * <p>Ship-local, {@code +X} starboard / {@code -X} port, {@code +Y} up, {@code +Z} aft, matching
 * ADR-0006's right-handed convention and {@code ShieldRegion.PORT}'s own {@code (-1, 0, 0)} normal.
 * The hull spans {@code x 0..12}, {@code y 0..12}, {@code z 0..8}.
 *
 * <h2>Layered port flank</h2>
 *
 * <p>The flank is two physically distinct layers, not one wall with a bigger number:
 * {@code x = 0} is {@code minecraft:reinforced_deepslate}, which
 * {@code ProductionMaterialCatalog} grades {@code ceramic_armor} (integrity 16, armour class 16),
 * and {@code x = 1} is {@code voidcraft:hull_plating}, which Issue #134 now grades as
 * {@code hull_plate} (integrity 12, toughness 5, armour class 12). A torpedo therefore spends
 * real energy on armour before it reaches plating, and the two layers fail at different
 * thresholds. The stronger plating confines the canonical breach to Deck 6; Deck 5 stays sealed.
 *
 * <h2>Six decks</h2>
 *
 * <p>Floors at {@code y = 2, 4, 6, 8, 10} separate six habitable decks whose air sits at
 * {@code y = 1, 3, 5, 7, 9, 11}. {@link #DECK_6_Y} is the topmost, and it is the only deck carrying
 * a centreline partition: bulkhead plating at {@code x = 6} splits it into a port and a starboard
 * compartment joined by one blast door at {@link #BULKHEAD_CELL}. Every other deck is a single
 * room, so the published topology has seven compartments and the breach below can only vent one.
 *
 * <h2>Power</h2>
 *
 * <p>Two independent vertical trunks rise from the Deck 1 plant, one at {@code x = 2} (port) and
 * one at {@code x = 10} (starboard). Deck 6's port half is fed through exactly one cell —
 * {@link #CRITICAL_CONDUIT_CELL}, immediately inboard of the flank the torpedo is aimed at — so
 * removing that one block is what isolates {@link #PORT_THRUSTER_CELL} and
 * {@link #PORT_LIFE_SUPPORT_CELL} five and three cells further aft. Deck 6's starboard half hangs
 * off the other trunk and is deliberately unaffected, which is what makes the bulkhead's isolation
 * observable rather than incidental.
 */
final class CascadeShip {

    /** Outer hull extent, inclusive. */
    static final int MAX_X = 12;

    static final int MAX_Y = 12;

    static final int MAX_Z = 8;

    /** Air level of the topmost deck, the one the torpedo opens. */
    static final int DECK_6_Y = 11;

    /** Air levels of all six decks, lowest first. */
    static final int[] DECK_Y = {1, 3, 5, 7, 9, 11};

    /** The centreline partition column; only Deck 6 carries it. */
    static final int PARTITION_X = 6;

    /** Ceramic armour: the outer of the two port-flank layers. */
    static final BlockTypeId ARMOUR = new BlockTypeId("minecraft", "reinforced_deepslate");

    /** Structural plating: the inner of the two port-flank layers, and every other hull surface. */
    static final BlockTypeId PLATING = AtmosphereTypes.HULL_PLATING;

    /** The block a maneuvering thruster is mounted in; graded {@code ship_system} by the catalog. */
    static final BlockTypeId THRUSTER_BLOCK = new BlockTypeId("voidcraft", "thruster");

    /** The block a shield emitter is mounted in; graded {@code ship_system} by the catalog. */
    static final BlockTypeId EMITTER_BLOCK = new BlockTypeId("voidcraft", "shield_emitter");

    /** Deck 6's centreline in {@code z}, which is the bearing the torpedo runs in on. */
    static final int APPROACH_Z = 4;

    /** The aimed-at armour cell on the port flank of Deck 6. */
    static final BlockCell IMPACT_ARMOUR_CELL = new BlockCell(0, DECK_6_Y, APPROACH_Z);

    /** The plating directly inboard of {@link #IMPACT_ARMOUR_CELL}. */
    static final BlockCell IMPACT_PLATING_CELL = new BlockCell(1, DECK_6_Y, APPROACH_Z);

    /**
     * Deck 6 port's power run, at the cell the torpedo is aimed through. The run enters the deck
     * forward of here and continues aft to the thruster, so losing this one cell both opens the
     * compartment to vacuum and cuts everything aft of it off from the trunk.
     */
    static final BlockCell CRITICAL_CONDUIT_CELL = new BlockCell(2, DECK_6_Y, APPROACH_Z);

    /**
     * The model point the ship's frame is anchored at: the centre of Deck 6, on the approach
     * bearing.
     *
     * <p>This is a deliberate, load-bearing choice rather than a convenience. A guided round steers
     * at its target's {@code ShipFrame.worldAnchor} — production code, not a test knob — so the
     * anchor is what decides which bearing a torpedo runs in on, and an issue whose subject is a
     * Deck 6 port hit has to put the anchor on Deck 6. A round fired from abeam then flies a
     * straight line down this deck and meets the port flank first, exactly as a real torpedo aimed
     * at a hull meets the nearest surface on its bearing. The shield field box is fitted to the
     * hull's own extent separately and is unaffected by where the anchor sits.
     */
    static final ModelPoint FRAME_ANCHOR =
            new ModelPoint(MAX_X / 2.0 + 0.5, DECK_6_Y + 0.5, APPROACH_Z + 0.5);

    /** The hull's geometric centre, which is where its mass acts. */
    static final ModelPoint CENTRE_OF_MASS =
            new ModelPoint((MAX_X + 1) / 2.0, (MAX_Y + 1) / 2.0, (MAX_Z + 1) / 2.0);

    /** Air level of Deck 4, whose port flank has nothing but air behind it. */
    static final int DECK_4_Y = 7;

    /**
     * A port-flank armour cell on Deck 4, for the variant whose blast severs no conduit.
     *
     * <p>Deck 4 carries no distribution of its own — only the two vertical trunks pass through it,
     * both at {@code z = 2} — so a blast on {@link #APPROACH_Z} finds air behind the flank. Aiming
     * here rather than at some other cell of Deck 6 is deliberate: a guided round steers at the
     * frame anchor, so the only way to change where it lands is to change the bearing, and the
     * bearing is the anchor. {@link #DECK_4_ANCHOR} is that same bearing one deck down.
     */
    static final BlockCell CONDUIT_FREE_IMPACT_CELL = new BlockCell(0, DECK_4_Y, APPROACH_Z);

    /** The frame anchor that puts a guided round on Deck 4's centreline instead of Deck 6's. */
    static final ModelPoint DECK_4_ANCHOR =
            new ModelPoint(MAX_X / 2.0 + 0.5, DECK_4_Y + 0.5, APPROACH_Z + 0.5);

    /** A sample cell well inside Deck 4. */
    static final BlockCell DECK_4_SAMPLE = new BlockCell(4, DECK_4_Y, 6);

    /** The Deck 5 cell that carries the bulkhead's motor feed; removing it unpowers the door. */
    static final BlockCell BULKHEAD_FEED_CELL = new BlockCell(PARTITION_X, 10, APPROACH_Z);

    /**
     * The top of the port trunk.
     *
     * <p>Forward of the blast, inside it, and forward of it again. Issue #121 composed the
     * production lock provider and the footprint moved one cell aft, which put this cell in the
     * blast; Issue #174 fixed the flooring quantiser that moved it, the footprint returned to the
     * aim cell, and this cell survives the canonical run once more. Two moves in two issues is the
     * reason no case asserts against it any more: what those cases meant was "the aft run is still
     * fed" and "losing the middle of the run splits the graph", and both are said about Deck 1's
     * generation five decks below any blast, where no belief and no quantum can reach them. Kept
     * because the fixture's own preconditions still name it.
     */
    static final BlockCell TRUNK_TOP_CELL = new BlockCell(2, DECK_6_Y, 2);

    /**
     * One of Deck 1's four generators, and the far end of every powered run on this hull.
     *
     * <p>Five decks below the flank the torpedo opens, so it names "the network that has
     * generation on it" without naming a cell any blast can reach.
     */
    static final BlockCell DECK_1_GENERATOR_CELL = new BlockCell(3, 1, 2);

    /**
     * The last conduit of the Deck 6 port run, aft of the blast and physically untouched by it.
     * What isolates this cell is the power graph rebuilding, not damage reaching it.
     */
    static final BlockCell DOWNSTREAM_CONDUIT_CELL = new BlockCell(2, DECK_6_Y, 6);

    /** The port maneuvering thruster, fed only through {@link #CRITICAL_CONDUIT_CELL}. */
    static final BlockCell PORT_THRUSTER_CELL = new BlockCell(2, DECK_6_Y, 7);

    /** The starboard maneuvering thruster, on the other trunk, and the asymmetry's other half. */
    static final BlockCell STARBOARD_THRUSTER_CELL = new BlockCell(10, DECK_6_Y, 7);

    /**
     * The lower maneuvering pair, on Deck 1 and fed straight off the plant.
     *
     * <p>Four thrusters, not two, because two are not enough to fly straight. The Deck 6 pair sits
     * five metres above the hull's centre of mass, so a pure forward stick answered by that pair
     * alone is answered with a pitching moment the allocator cannot cancel — it reports
     * {@code INFEASIBLE} on an undamaged ship, and the cascade would then be asserting a change
     * against a baseline that was already broken. The Deck 1 pair mirrors them five metres below,
     * so the intact ship's pitch cancels exactly and the demand is met in full. Losing one of the
     * four then leaves a real, measurable pitch <em>and</em> yaw asymmetry.
     */
    static final BlockCell LOWER_PORT_THRUSTER_CELL = new BlockCell(2, 1, 3);

    /** The lower starboard maneuvering thruster, mirroring {@link #LOWER_PORT_THRUSTER_CELL}. */
    static final BlockCell LOWER_STARBOARD_THRUSTER_CELL = new BlockCell(10, 1, 3);

    /** Life support serving Deck 6 port, also downstream of the critical conduit. */
    static final BlockCell PORT_LIFE_SUPPORT_CELL = new BlockCell(3, DECK_6_Y, 6);

    /** Life support serving Deck 6 starboard, on the independent trunk. */
    static final BlockCell STARBOARD_LIFE_SUPPORT_CELL = new BlockCell(9, DECK_6_Y, 6);

    /** The powered blast door in Deck 6's partition. */
    static final BlockCell BULKHEAD_CELL = new BlockCell(PARTITION_X, DECK_6_Y, 4);

    /** The port shield emitter's mount, on Deck 5 and clear of the breach. */
    static final BlockCell PORT_EMITTER_CELL = new BlockCell(4, 9, 2);

    /** A sample cell well inside Deck 6 port, used to read that compartment's gas. */
    static final BlockCell DECK_6_PORT_SAMPLE = new BlockCell(4, DECK_6_Y, 6);

    /** A sample cell well inside Deck 6 starboard. */
    static final BlockCell DECK_6_STARBOARD_SAMPLE = new BlockCell(8, DECK_6_Y, 6);

    /**
     * A sample cell on Deck 5, the deck below the breach.
     *
     * <p>The torpedo's blast reaches this deck, but the stronger Issue #134 plating keeps its flank
     * sealed. The cascade asserts that this compartment retains pressure after the Deck 6 breach.
     */
    static final BlockCell DECK_5_SAMPLE = new BlockCell(5, 9, 6);

    /** A sample cell on Deck 1, which the breach must never reach. */
    static final BlockCell DECK_1_SAMPLE = new BlockCell(5, 1, 5);

    private CascadeShip() {
    }

    /**
     * The ship's authoritative blocks.
     *
     * @return an unmodifiable cell to block-type map; every cell not present is air
     */
    static Map<BlockCell, BlockTypeId> blocks() {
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
     * <p>The cross-run hugs the forward bulkhead at {@code z = 1} rather than crossing the middle
     * of the deck. A run at {@code z = 2} was the first draft, and it walled Deck 1 into two rooms:
     * a solid line spanning the deck's whole width is a partition whether or not it was meant as
     * one, and the compartment count is derived from geometry, not intent.
     */
    private static void plant(Map<BlockCell, BlockTypeId> blocks) {
        for (int x = 2; x <= 10; x++) {
            blocks.put(new BlockCell(x, 1, 1), PowerTypes.CONDUIT_BLOCK);
        }
        blocks.put(new BlockCell(3, 1, 2), PowerTypes.GENERATOR_BLOCK);
        blocks.put(new BlockCell(5, 1, 2), PowerTypes.GENERATOR_BLOCK);
        blocks.put(new BlockCell(7, 1, 2), PowerTypes.GENERATOR_BLOCK);
        blocks.put(new BlockCell(9, 1, 2), PowerTypes.GENERATOR_BLOCK);
        blocks.put(new BlockCell(4, 1, 2), PowerTypes.STORAGE_BLOCK);
        blocks.put(new BlockCell(8, 1, 2), PowerTypes.STORAGE_BLOCK);
        blocks.put(LOWER_PORT_THRUSTER_CELL, THRUSTER_BLOCK);
        blocks.put(LOWER_STARBOARD_THRUSTER_CELL, THRUSTER_BLOCK);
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
        // Deck 5's branch to the port shield emitter's mount.
        blocks.put(new BlockCell(3, 9, 2), PowerTypes.CONDUIT_BLOCK);
        // The bulkhead's own feed, deliberately routed up from Deck 5 rather than across Deck 6.
        // A blast door fed from inside the compartment it exists to seal loses its motor to the
        // same hit that breaches the room, and can never close — a real failure mode, but not the
        // one this scenario is about. Running it off the trunk one deck down keeps the door powered
        // when Deck 6 port is not, which is what makes "the bulkhead reacted" a fact about the door
        // rather than an accident of where the blast stopped. The branch stops short of Deck 5's
        // starboard half so it does not partition that deck the way an earlier draft's did.
        for (int x = 2; x <= PARTITION_X; x++) {
            blocks.put(new BlockCell(x, 9, 3), PowerTypes.CONDUIT_BLOCK);
        }
        blocks.put(new BlockCell(PARTITION_X, 9, APPROACH_Z), PowerTypes.CONDUIT_BLOCK);
        blocks.put(new BlockCell(PARTITION_X, 10, APPROACH_Z), PowerTypes.CONDUIT_BLOCK);
    }

    /** Deck 6's two independent distribution runs. */
    private static void deck6Distribution(Map<BlockCell, BlockTypeId> blocks) {
        // Port: the single feed at CRITICAL_CONDUIT_CELL, then aft to the thruster.
        for (int z = 2; z <= 6; z++) {
            blocks.put(new BlockCell(2, DECK_6_Y, z), PowerTypes.CONDUIT_BLOCK);
        }
        blocks.put(new BlockCell(3, DECK_6_Y, 5), PowerTypes.CONDUIT_BLOCK);
        blocks.put(new BlockCell(2, DECK_6_Y, 7), THRUSTER_BLOCK);
        blocks.put(PORT_LIFE_SUPPORT_CELL, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK);
        blocks.put(PORT_EMITTER_CELL, EMITTER_BLOCK);
        // Starboard: the mirror image of the port run, fed from the other trunk and unaffected by
        // the port breach. Mirrored rather than merely equivalent, because a run that reaches one
        // cell further inboard than its opposite number spans the deck's whole width and silently
        // partitions the compartment it was meant to serve — which is exactly what an earlier
        // draft of this rig did, and what CascadeFixtureTest's compartment count caught.
        for (int z = 2; z <= 6; z++) {
            blocks.put(new BlockCell(10, DECK_6_Y, z), PowerTypes.CONDUIT_BLOCK);
        }
        blocks.put(new BlockCell(9, DECK_6_Y, 5), PowerTypes.CONDUIT_BLOCK);
        blocks.put(new BlockCell(10, DECK_6_Y, 7), THRUSTER_BLOCK);
        blocks.put(STARBOARD_LIFE_SUPPORT_CELL, AtmosphereTypes.LIFE_SUPPORT_UNIT_BLOCK);
    }
}
