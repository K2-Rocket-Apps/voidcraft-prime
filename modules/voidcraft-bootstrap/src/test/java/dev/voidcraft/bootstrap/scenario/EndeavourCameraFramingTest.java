package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.viewscreen.HullCameraFraming;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.launcher.LauncherTuning;
import dev.voidcraft.model.pointdefense.PointDefenseTuning;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockFacingAxes;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.viewscreen.ViewerSector;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0078 D6: the Endeavour carries a hull camera on each of her six faces, each one framed clean of
 * her own hull, fed by a conduit, and out of every line of fire and exhaust.
 */
class EndeavourCameraFramingTest {

    private static final Map<BlockCell, Blueprint.Placement> SHIP = EndeavourHull.blueprint().blocks();

    @Test
    @DisplayName("there is one camera looking into each of the six sectors")
    void oneCameraPerSector() {
        Set<ViewerSector> sectors = EnumSet.noneOf(ViewerSector.class);
        for (EndeavourHull.CameraMount camera : EndeavourHull.CAMERAS) {
            assertTrue(sectors.add(ViewerSector.of(camera.facing())), camera + " repeats a sector");
            Blueprint.Placement placed = SHIP.get(camera.cell());
            assertEquals(EndeavourHull.HULL_CAMERA, placed.type(), camera + " was overwritten by a later fitting");
            assertEquals(camera.facing(), placed.facing().orElseThrow(), camera.toString());
        }
        assertEquals(EnumSet.allOf(ViewerSector.class), sectors);
    }

    @Test
    @DisplayName("no block of hers is in any camera's picture: the framing is clean by placement")
    void everyCameraIsFramedClean() {
        for (EndeavourHull.CameraMount camera : EndeavourHull.CAMERAS) {
            HullCameraFraming.Framing framing =
                    HullCameraFraming.of(camera.cell(), ViewerSector.of(camera.facing()), SHIP::containsKey);
            assertTrue(framing.clean(), ViewerSector.of(camera.facing()) + " camera at " + camera.cell() + " sees "
                    + framing.blocked() + " of " + framing.rays() + " rays of her own hull, nearest "
                    + framing.nearest() + " at " + framing.nearestMetres() + " m");
        }
    }

    @Test
    @DisplayName("the first bow camera's place, behind the nose, would not have been: the check has teeth")
    void theOldBowCameraWasNotClean() {
        // Where the bow camera sat before ADR-0078: on the saucer behind the nose. The arrays and the nose
        // filled the bottom of its picture.
        BlockCell old = new BlockCell(0, 6, 21);
        HullCameraFraming.Framing framing = HullCameraFraming.of(old, ViewerSector.FWD, SHIP::containsKey);
        assertFalse(framing.clean(), "blocked " + framing.blocked());
        assertTrue(framing.blockedFraction() > 0.05, "blocked " + framing.blockedFraction());
    }

    @Test
    @DisplayName("each camera is an attached load with a conduit on one of its faces")
    void everyCameraIsFed() {
        for (EndeavourHull.CameraMount camera : EndeavourHull.CAMERAS) {
            boolean fed = false;
            for (BlockFacing face : BlockFacing.values()) {
                BlockCell neighbour = face.neighbourOf(camera.cell());
                Blueprint.Placement placed = SHIP.get(neighbour);
                fed |= placed != null && placed.type().equals(PowerTypes.CONDUIT_BLOCK);
            }
            assertTrue(fed, camera + " has no conduit beside it");
        }
    }

    @Test
    @DisplayName("no camera stands in a weapon's arc, the point-defense cone or a thruster's exhaust")
    void noCameraIsInALineOfFire() {
        List<Mount> mounts = mounts();
        assertFalse(mounts.isEmpty());
        for (EndeavourHull.CameraMount camera : EndeavourHull.CAMERAS) {
            for (Mount mount : mounts) {
                assertFalse(mount.covers(camera.cell()), camera + " is inside " + mount);
            }
        }
    }

    /** A block that shoots or blows out along its facing, and the half-angle of the cone it does it in. */
    private record Mount(String what, BlockCell cell, ModelVector axis, double halfAngleDegrees) {

        /** Whether any corner of a cell lies inside this mount's cone, measured from the mount's centre. */
        boolean covers(BlockCell other) {
            double cos = Math.cos(Math.toRadians(halfAngleDegrees));
            for (int corner = 0; corner < 8; corner++) {
                double x = other.x() + (corner & 1) - (cell.x() + 0.5);
                double y = other.y() + ((corner >> 1) & 1) - (cell.y() + 0.5);
                double z = other.z() + ((corner >> 2) & 1) - (cell.z() + 0.5);
                double length = Math.sqrt(x * x + y * y + z * z);
                double along = x * axis.x() + y * axis.y() + z * axis.z();
                if (length > 0.0 && along / length >= cos) {
                    return true;
                }
            }
            return false;
        }
    }

    private static List<Mount> mounts() {
        double beamArc = WeaponTuning.beamDefaults().arcToleranceMilliDegrees() / 1000.0;
        double launcherArc = Math.max(LauncherTuning.torpedoTubeDefaults().arcToleranceMilliDegrees(),
                LauncherTuning.missileRackDefaults().arcToleranceMilliDegrees()) / 1000.0;
        double pointDefense = PointDefenseTuning.defaults().fieldOfFireMilliDegrees() / 1000.0;
        // A plume is not a line of fire, but a camera in one is blinded and scorched: a 10-degree cone.
        double exhaust = 10.0;
        List<Mount> mounts = new ArrayList<>();
        for (Map.Entry<BlockCell, Blueprint.Placement> block : SHIP.entrySet()) {
            Blueprint.Placement placed = block.getValue();
            if (placed.facing().isEmpty()) {
                continue;
            }
            ModelVector axis = BlockFacingAxes.shipLocalAxis(placed.facing().get());
            if (placed.type().equals(WeaponTypes.BEAM_MOUNT_BLOCK)) {
                mounts.add(new Mount("beam", block.getKey(), axis, beamArc));
            } else if (placed.type().equals(LauncherTypes.LAUNCHER_MOUNT_BLOCK)) {
                mounts.add(new Mount("launcher", block.getKey(), axis, launcherArc));
            } else if (placed.type().equals(PointDefenseTypes.MOUNT_BLOCK)) {
                mounts.add(new Mount("point defense", block.getKey(), axis, pointDefense));
            } else if (placed.type().equals(ThrusterTypes.MAIN_ENGINE_BLOCK)
                    || placed.type().equals(ThrusterTypes.LIFT_ENGINE_BLOCK)
                    || placed.type().equals(ThrusterTypes.MANEUVERING_THRUSTER_BLOCK)) {
                // ADR-0046: a thruster's facing is where its exhaust goes.
                mounts.add(new Mount("exhaust", block.getKey(), axis, exhaust));
            }
        }
        return mounts;
    }
}
