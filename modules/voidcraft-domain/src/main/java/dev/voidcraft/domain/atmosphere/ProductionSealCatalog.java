package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.SealCatalog;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.List;

/**
 * The production seal table chosen by Issue #28. Unknown solid blocks seal.
 *
 * <p>Deliberately small, and small in the same way {@code ProductionMaterialCatalog} is: it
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
 *   <li><b>Vanilla fittings that are not gas-tight.</b> Torches, lanterns, levers, ladders,
 *       rails, bars, and chains occupy a cell without filling it. Classifying them solid would
 *       shrink a lit room's volume and add boundary faces for a torch, which is visibly wrong;
 *       classifying them air is what a player expects and is what the oracle then agrees with.
 *   <li>Nothing else. In particular <b>vanilla doors and trapdoors seal</b>: the Ship API
 *       publishes a block's type and occupancy, not its block-state properties, so their open
 *       flag is unreadable and the safe reading of an unreadable door is closed. A ship that
 *       wants a working airlock uses {@link AtmosphereTypes#PRESSURE_DOOR}, whose position is
 *       authoritative component state.
 * </ul>
 */
public final class ProductionSealCatalog {

    /** A closed blast door: a door aperture that is also bulkhead grade. */
    static final CellState BLAST_DOOR_CLOSED =
            new CellState(CellSubstance.DOOR_CLOSED, true);

    private ProductionSealCatalog() {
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
        registerPermeableFittings(catalog);
        return catalog;
    }

    private static void registerPermeableFittings(SealCatalog catalog) {
        for (String path : List.of(
                "torch",
                "wall_torch",
                "soul_torch",
                "soul_wall_torch",
                "redstone_torch",
                "redstone_wall_torch",
                "lantern",
                "soul_lantern",
                "lever",
                "ladder",
                "rail",
                "powered_rail",
                "detector_rail",
                "activator_rail",
                "iron_bars",
                "chain")) {
            catalog.register(new BlockTypeId("minecraft", path), CellState.AIR);
        }
    }
}
