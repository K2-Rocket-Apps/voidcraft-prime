package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.model.space.BlockCell;

/** Physical separation of the stair core and deck pressure zones. */
final class AeternumPressureZones {
    private AeternumPressureZones() {
    }

    static void install(ShipworksBuild b) {
        // Enclose the common vertical circulation core so the stairs do not join all deck atmospheres.
        for (int y = b.y0; y < b.y0 + b.ny; y++) {
            for (int z = 0; z <= 23; z++) {
                wall(b, -6, y, z);
                wall(b, 6, y, z);
            }
            for (int x = -5; x <= 5; x++) {
                wall(b, x, y, 0);
                wall(b, x, y, 23);
            }
            // Restore the transverse barriers after room fitting has opened interior cells.
            for (int x = b.x0; x < b.x0 + b.nx; x++) {
                wall(b, x, y, -35);
                wall(b, x, y, 45);
            }
        }
        for (int floor : AeternumFrame.FLOORS) {
            for (int x : new int[] {-6, 6}) {
                for (int z : new int[] {6, 18}) {
                    BlockCell lower = new BlockCell(x, floor + 1, z);
                    BlockCell upper = lower.offset(0, 1, 0);
                    if (b.interior(x, floor + 1, z) && b.interior(x, floor + 2, z)
                            && b.free(lower) && b.free(upper)) {
                        b.fit(lower, AtmosphereTypes.BLAST_DOOR, null, "stair core blast door", false);
                        b.fit(upper, AtmosphereTypes.BLAST_DOOR, null, "stair core blast door", false);
                        break;
                    }
                }
            }
        }
    }

    private static void wall(ShipworksBuild b, int x, int y, int z) {
        if (b.interior(x, y, z) && b.free(new BlockCell(x, y, z))) {
            b.set(x, y, z, ShipworksBuild.BULKHEAD);
        }
    }
}
