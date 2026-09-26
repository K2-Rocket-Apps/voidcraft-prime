package dev.voidcraft.bootstrap.cascade;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Issue #171's enemy: Issue #31's torpedo boat grown into a warship that can fight back.
 *
 * <p>Every coordinate is ship-local. The hull is an armoured box whose forward face ({@code +X})
 * looks at the {@code Resolute}; everything it fights with stands proud of that face so its own
 * hull never occludes its own shot (ADR-0028 D3, as amended by Issue #226).
 *
 * <p><b>Where a hit lands is a design input, so it is written down.</b> A guided round steers at
 * its target's frame anchor, so the anchor is where the {@code Resolute}'s torpedoes arrive. It is
 * placed over the raider's plant, and the mounts and their power runs are on the far side of the
 * face, more than a torpedo's four-cell blast radius from the first impact. The first torpedo
 * therefore strips armour and leaves the raider able to answer; the next digs through to the plant.
 * That is the order {@code docs/combat-scenario.md} needs — return fire, then the outcome — and it
 * falls out of where the guns and the reactor are, not out of any tuning.
 */
final class CascadeRaider {

    /** Forward, toward the {@code Resolute}. */
    static final ModelVector FORWARD = new ModelVector(1, 0, 0);

    /**
     * The frame anchor, where incoming guided rounds steer: the centre of the plant's forward
     * generator, six layers behind the armour face.
     */
    static final ModelPoint ANCHOR = new ModelPoint(-5.5, 0.5, 4.5);

    /** The torpedo launcher, standing proud of the face on the side away from the anchor. */
    static final BlockCell LAUNCHER_CELL = new BlockCell(0, 0, -2);

    /** The survey array, beside the launcher. */
    static final BlockCell ARRAY_CELL = new BlockCell(0, 0, -3);

    /** The magazine, beside the launcher and linked to it explicitly. */
    static final BlockCell MAGAZINE_CELL = new BlockCell(0, 0, -1);

    /** The shield emitter covering the forward ({@code STARBOARD}) region, fed off the spine. */
    static final BlockCell EMITTER_CELL = new BlockCell(0, -2, -2);

    /**
     * The plant, embedded in the hull's innermost layer on the anchor's line, so a round that has
     * dug through the armour in front of it arrives here: two generators, for the same reason the
     * {@code Resolute}'s pod has two ({@link CascadeCombat#POD_GENERATORS}). Five cells from the
     * face, so the first torpedo's four-cell blast does not reach it.
     */
    static final List<BlockCell> GENERATOR_CELLS = List.of(new BlockCell(-6, 0, 4), new BlockCell(-6, 0, 3));

    /** Where the raider's tactical officer sits: inside the hull, aft of the armour. */
    static final BlockCell TACTICAL_CONSOLE_CELL = new BlockCell(-4, 2, -5);

    /**
     * The spine under the mounts, three runs aft through the hull, and a line along the innermost
     * layer to the plant: twenty-five conduits, because a network's carrying capacity is a count (32 W each
     * under {@code ReactorTuning.defaults()}) and the survey array, the ready torpedo tube, and the
     * shield emitter together draw 588 W.
     */
    static final List<BlockCell> SPINE_CELLS = spine();

    /**
     * The hull's extent across the face: fifteen cells square, so the {@code Resolute}'s spinal
     * mount, which fires six cells above the raider's launcher, meets armour rather than an edge.
     */
    static final int HALF_SPAN = 7;

    /** The outermost armour layer and the five behind it. */
    static final int ARMOUR_X = -1;
    static final int INNERMOST_X = -6;

    private CascadeRaider() {
    }

    private static List<BlockCell> spine() {
        List<BlockCell> cells = new ArrayList<>();
        for (int z = -3; z <= -1; z++) {
            cells.add(new BlockCell(0, -1, z));
            for (int x = -5; x <= -1; x++) {
                cells.add(new BlockCell(x, -1, z));
            }
        }
        for (int z = -3; z <= 3; z++) {
            cells.add(new BlockCell(-6, -1, z));
        }
        return List.copyOf(cells);
    }

    /** The raider as ordinary blocks: an armoured box, a spine through it, and a plant behind. */
    static Map<BlockCell, BlockTypeId> blocks() {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        for (int x = INNERMOST_X; x <= ARMOUR_X; x++) {
            BlockTypeId material = x == ARMOUR_X ? CascadeShip.ARMOUR : CascadeShip.PLATING;
            for (int y = -HALF_SPAN; y <= HALF_SPAN; y++) {
                for (int z = -HALF_SPAN; z <= HALF_SPAN; z++) {
                    blocks.put(new BlockCell(x, y, z), material);
                }
            }
        }
        for (BlockCell cell : SPINE_CELLS) {
            blocks.put(cell, PowerTypes.CONDUIT_BLOCK);
        }
        for (BlockCell cell : GENERATOR_CELLS) {
            blocks.put(cell, PowerTypes.GENERATOR_BLOCK);
        }
        return blocks;
    }
}
