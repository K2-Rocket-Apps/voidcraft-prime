package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.AABB;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** Where a block of a turned ship really is, against the box of somebody standing on her. */
class VsShipObstructionTest {

    /** Her shipyard is a million blocks from where she flies, turned thirty degrees and pitched ten. */
    private static final Matrix4d SHIP = new Matrix4d().translate(120, 80, -40).rotateY(Math.toRadians(30))
            .rotateX(Math.toRadians(10)).translate(-1_000_000.5, -64, -1_000_000.5);

    private static AABB block(int x, int y, int z) {
        return new AABB(1_000_000 + x, 64 + y, 1_000_000 + z, 1_000_001 + x, 65 + y, 1_000_001 + z);
    }

    private static AABB playerAt(double x, double y, double z) {
        Vector3d feet = SHIP.transformPosition(new Vector3d(1_000_000 + x, 64 + y, 1_000_000 + z));
        return new AABB(feet.x - 0.3, feet.y, feet.z - 0.3, feet.x + 0.3, feet.y + 1.8, feet.z + 0.3);
    }

    @Test
    void aBlockWhereSomebodyStandsIsRefused() {
        AABB crewmate = playerAt(3.5, 0, 4.5);
        assertTrue(VsShipObstruction.overlaps(SHIP, block(3, 0, 4), crewmate), "at their feet");
        assertTrue(VsShipObstruction.overlaps(SHIP, block(3, 1, 4), crewmate), "at their head");
    }

    @Test
    void aBlockBesideThemOrUnderThemIsNot() {
        AABB crewmate = playerAt(3.5, 0, 4.5);
        assertFalse(VsShipObstruction.overlaps(SHIP, block(5, 0, 4), crewmate));
        assertFalse(VsShipObstruction.overlaps(SHIP, block(3, 0, 2), crewmate));
        assertFalse(VsShipObstruction.overlaps(SHIP, block(3, -1, 4), crewmate), "the deck they stand on");
        assertFalse(VsShipObstruction.overlaps(SHIP, block(3, 3, 4), crewmate));
    }
}
