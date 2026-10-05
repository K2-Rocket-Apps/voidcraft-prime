package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.model.damage.CellStrike;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.damage.PenetrationMath;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A standard beam turret against the USS Cosco's emitted hull, with the production materials.
 *
 * <p>The owner fired the Endeavour's one standard turret at her and it holed her straight through, side to
 * side. The damage pipeline was not at fault: one shot spends its 250 cell by cell and stops in the first cell
 * it cannot defeat ({@code BeamEnergyConservationTest}). Her hull was. Away from her armour belts it was skin
 * (212 to defeat) over spall liner (12) over cost-2 catwalks, so a shot cut the skin, the liner and a run of her
 * decks, and the next shot walked down that crater with all 250 again. Before the fix 30.6% of single shots
 * destroyed at most one block, and 1,927 of the 2,771 lines sampled below were open end to end in under 14 shots.
 *
 * <p>Every shot is walked exactly as {@code DamagePipeline} walks a ray, with the same {@link PenetrationMath}:
 * along each axis, into every column of her bounds, cell by cell, carrying only what the last cell left. A
 * defeated cell is counted as gone, not as the slag a capital plate leaves, and a line is followed past a
 * turret's reach, so both measures favour the shooter.
 */
class CoscoBeamPenetrationTest {

    private static final int BEAM = WeaponTuning.beamDefaults().shotEnergyCost();
    /** Shots a standard turret needs at one fresh capital armour cell ({@code CapitalArmourMaterialTest}). */
    private static final int SHOTS_PER_ARMOUR_CELL = 14;
    private static final int[][] AXES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    @Test
    void oneStandardBeamShotCutsHerSkinAndNoMore() {
        CoscoRaster raster = CoscoRaster.of(CoscoSpec.LENGTH);
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        long shots = 0;
        long single = 0;
        long linesSampled = 0;
        long holedQuickly = 0;
        for (int[] axis : AXES) {
            for (int i = 0; i < raster.sizeX; i++) {
                for (int j = 0; j < raster.sizeY; j++) {
                    for (int k = 0; k < raster.sizeZ; k++) {
                        if (!entersAt(raster, axis, i, j, k)) {
                            continue;
                        }
                        int x = raster.minX + i;
                        int y = raster.minY + j;
                        int z = raster.minZ + k;
                        Line line = new Line(raster, catalog, x, y, z, axis);
                        int destroyed = line.fire();
                        if (destroyed < 0) {
                            continue;
                        }
                        shots++;
                        if (destroyed <= 1) {
                            single++;
                        }
                        if (Math.floorMod(x + 3 * y + 7 * z, 97) == 0) {
                            linesSampled++;
                            if (new Line(raster, catalog, x, y, z, axis).shotsToOpen(SHOTS_PER_ARMOUR_CELL)
                                    < SHOTS_PER_ARMOUR_CELL) {
                                holedQuickly++;
                            }
                        }
                    }
                }
            }
        }
        System.out.printf("Cosco under a %d beam: %d shots, %d (%.1f%%) destroyed at most one block;"
                + " %d of %d sampled lines open end to end in under %d shots%n",
                BEAM, shots, single, 100.0 * single / shots, holedQuickly, linesSampled, SHOTS_PER_ARMOUR_CELL);
        assertTrue(shots > 200_000, "every face of her was shot at: " + shots);
        // Measured at 89.0% (from 30.6% before her plain shell was armoured). What still goes deeper is her
        // windows, glowing panels, engine glass and the conduits laid through her shell.
        assertTrue(single >= shots * 85 / 100, single + " of " + shots + " shots destroyed at most one block");
        // Measured at 174 of 2,771 (from 1,927): the same openings, and lines that graze along her skin.
        assertTrue(holedQuickly <= linesSampled / 10,
                holedQuickly + " of " + linesSampled + " lines were holed through in under "
                        + SHOTS_PER_ARMOUR_CELL + " shots");
    }

    @Test
    void aShotAtHerPlainKeelStopsInTheArmourBehindTheSkin() {
        CoscoRaster raster = CoscoRaster.of(CoscoSpec.LENGTH);
        MaterialCatalog catalog = ProductionMaterialCatalog.create();
        CoscoLayout layout = raster.hull.layout();
        int checked = 0;
        for (int z = raster.minZ; z <= raster.maxZ(); z++) {
            int skin = -1;
            for (int y = raster.minY; y <= raster.maxY(); y++) {
                if (raster.at(0, y, z) != null) {
                    skin = y;
                    break;
                }
            }
            if (skin < 0 || raster.at(0, skin, z) != CoscoBlocks.Block.HULL_PLATE
                    || raster.at(0, skin + 1, z) != CoscoBlocks.Block.ARMOUR || layout.belted(0, skin, z)) {
                continue;
            }
            Line line = new Line(raster, catalog, 0, raster.minY, z, new int[] {0, 1, 0});
            assertEquals(1, line.fire(), "the skin alone at z=" + z);
            assertEquals(96, line.integrityLeft(0, skin + 1, z, catalog),
                    "the 38 the skin left bounces off the armour at z=" + z);
            checked++;
        }
        assertTrue(checked > 50, "her keel has plain stretches: " + checked);
    }

    private static boolean entersAt(CoscoRaster raster, int[] axis, int i, int j, int k) {
        return axis[0] == 1 && i == 0 || axis[0] == -1 && i == raster.sizeX - 1
                || axis[1] == 1 && j == 0 || axis[1] == -1 && j == raster.sizeY - 1
                || axis[2] == 1 && k == 0 || axis[2] == -1 && k == raster.sizeZ - 1;
    }

    /** One axis-aligned line through her, with what earlier shots along it destroyed or wore down. */
    private static final class Line {
        private final CoscoRaster raster;
        private final MaterialCatalog catalog;
        private final int x;
        private final int y;
        private final int z;
        private final int[] axis;
        private final Map<Integer, Integer> integrity = new HashMap<>();

        Line(CoscoRaster raster, MaterialCatalog catalog, int x, int y, int z, int[] axis) {
            this.raster = raster;
            this.catalog = catalog;
            this.x = x;
            this.y = y;
            this.z = z;
            this.axis = axis;
        }

        /** @return blocks one shot destroyed, or -1 when the line meets nothing */
        int fire() {
            int remaining = BEAM;
            int destroyed = 0;
            boolean met = false;
            int cx = x;
            int cy = y;
            int cz = z;
            while (raster.inGrid(cx, cy, cz) && remaining > 0) {
                CoscoBlocks.Block block = raster.at(cx, cy, cz);
                int index = raster.index(cx, cy, cz);
                Integer left = integrity.get(index);
                if (block != null && (left == null || left > 0)) {
                    met = true;
                    MaterialProfile profile = catalog.profileOf(block.id());
                    CellStrike strike = PenetrationMath.strike(
                            remaining, profile, left == null ? profile.integrity() : left);
                    integrity.put(index, strike.destroyed() ? 0
                            : (left == null ? profile.integrity() : left) - strike.integrityRemoved());
                    if (strike.destroyed()) {
                        destroyed++;
                    }
                    remaining = strike.leftover();
                }
                cx += axis[0];
                cy += axis[1];
                cz += axis[2];
            }
            return met ? destroyed : -1;
        }

        /** @return how many shots open the line end to end, or {@code limit} when it holds that long */
        int shotsToOpen(int limit) {
            for (int shot = 1; shot <= limit; shot++) {
                fire();
                if (open()) {
                    return shot;
                }
            }
            return limit;
        }

        /** @return true when no block is left standing anywhere along the line */
        private boolean open() {
            for (int cx = x, cy = y, cz = z; raster.inGrid(cx, cy, cz); cx += axis[0], cy += axis[1], cz += axis[2]) {
                Integer left = integrity.get(raster.index(cx, cy, cz));
                if (raster.at(cx, cy, cz) != null && (left == null || left > 0)) {
                    return false;
                }
            }
            return true;
        }

        int integrityLeft(int cx, int cy, int cz, MaterialCatalog catalog) {
            Integer left = integrity.get(raster.index(cx, cy, cz));
            return left == null ? catalog.profileOf(raster.at(cx, cy, cz).id()).integrity() : left;
        }
    }
}
