package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.SealCatalog;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.List;

/**
 * The production seal table chosen by Issue #28. Unknown solid blocks seal.
 *
 * <p>Like {@code ProductionMaterialCatalog} it lists the exceptions only: it
 * registers the blocks whose atmosphere behaviour differs from "a block is in the way, so gas
 * does not cross it", and lets everything else fall through to the sealing default. A hull is
 * built out of ordinary blocks, so sealing is the right default and the exceptions are the list.
 *
 * <p>Three groups are registered:
 *
 * <ul>
 *   <li><b>Voidcraft hull.</b> Plating seals, bulkhead plating seals and carries the bulkhead
 *       grading Issue #30's automatic policy looks for, a viewport panel seals exactly like plating
 *       (it is the damage material that differs, not the seal), a vent conducts permanently, and
 *       the two door blocks classify closed until their component says otherwise.
 *   <li><b>Vanilla blocks that are not gas-tight</b> ({@link OpenFittings}): torches, plants, signs, dust, chests,
 *       fences, water, lava, fire and every other one that cannot close its cell in any state. Classifying them solid
 *       let a flower or a flood hold a room's air, and shrank a lit room's volume by its torches.
 *   <li>Nothing else. In particular <b>vanilla doors, trapdoors, stairs and slabs seal</b>: the Ship API
 *       publishes a block's type and occupancy, not its block-state properties, so whether one of them
 *       closes its cell is unreadable and the safe reading of an unreadable door is closed. A ship that
 *       wants a working airlock uses {@link AtmosphereTypes#PRESSURE_DOOR}, whose position is
 *       authoritative component state.
 * </ul>
 */
public final class ProductionSealCatalog {

    /** A closed blast door: a door aperture that is also bulkhead grade. */
    static final CellState BLAST_DOOR_CLOSED =
            new CellState(CellSubstance.DOOR_CLOSED, true);

    private static final SealCatalog TABLE = create();

    private ProductionSealCatalog() {
    }

    /**
     * Whether a block put into a hole closes it. Plating and a door do; a chest, a fence, a torch and a vent do not,
     * nor does water or fire: air still goes out past them.
     *
     * @param standing what the cell holds
     * @return true when no gas crosses the cell; a door counts as shut
     */
    public static boolean closes(BlockSample standing) {
        return TABLE.classify(standing).substance().sealsGas();
    }

    /**
     * The production table.
     *
     * @return a new catalog; unregistered solid blocks classify as {@link CellState#SOLID}
     */
    public static SealCatalog create() {
        SealCatalog catalog = SealCatalog.sealingByDefault();
        catalog.register(AtmosphereTypes.HULL_PLATING, CellState.SOLID);
        catalog.register(AtmosphereTypes.BULKHEAD_PLATING, CellState.BULKHEAD);
        catalog.register(AtmosphereTypes.VIEWPORT_PANEL, CellState.SOLID);
        // The sculpted hull: a bevel or a raked pane seals its cell as the plate or panel it stands for does.
        for (String path : List.of("hull_slope", "hull_slope_inverted", "canopy_glass", "canopy_slope")) {
            catalog.register(new BlockTypeId("voidcraft", path), CellState.SOLID);
        }
        catalog.register(AtmosphereTypes.ATMOSPHERE_VENT, CellState.VENT);
        catalog.register(AtmosphereTypes.PRESSURE_DOOR, CellState.DOOR_CLOSED);
        catalog.register(AtmosphereTypes.BAY_LEAF_BLOCK, CellState.DOOR_CLOSED);
        catalog.register(AtmosphereTypes.BLAST_DOOR, BLAST_DOOR_CLOSED);
        // ADR-0148: an emergency breach field seals its cell like plating, but the breach behind it stays a breach.
        catalog.registerBreachSeal(new BlockTypeId("voidcraft", "breach_field"));
        OpenFittings.types().forEach(type -> catalog.register(type, CellState.AIR));
        return catalog;
    }
}
