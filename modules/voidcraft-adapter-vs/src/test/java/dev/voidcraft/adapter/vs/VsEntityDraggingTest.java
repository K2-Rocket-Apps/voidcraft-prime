package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.mod.common.util.EntityDraggingInformation;

/**
 * Live finding 3 (2026-12-28, bugs2 "up-late"): a player who climbed 24 m off her 0.69 s before her warp jump was
 * carried into the corridor with her, at the same place over her; one who climbed off 2.3 s before stayed. Valkyrien
 * Skies drags anyone who stood on a ship in the last 25 ticks by her move between two ticks, and her move was the
 * jump. These run on the engine's own drag record, in the order the engine makes its calls.
 */
class VsEntityDraggingTest {

    private static final long SHIP = 7;
    /** Where she stood in the spin-up, and where the move put her in the corridor (the live run's numbers). */
    private static final Vector3dc SPIN_UP = new Vector3d(600.46, 68.37, 40003.41);
    private static final Vector3dc CORRIDOR = new Vector3d(5_600_000.5, 128.5, 5_600_000.5);
    /** Pilot, 24 m over her and 8 m off her side. */
    private static final Vector3dc PILOT = new Vector3d(608.35, 92.0, 39995.61);

    private static EntityDraggingInformation steppedOff(int ticksAgo) {
        EntityDraggingInformation information = new EntityDraggingInformation();
        information.setLastShipStoodOn(SHIP);
        information.setTicksSinceStoodOnShip(ticksAgo);
        information.setServerRelativePlayerPosition(new Vector3d(7.9, 23.6, -7.8));
        return information;
    }

    @Test
    void oneWhoLeftHerFourteenTicksBeforeTheJumpIsNotCarriedByIt() {
        EntityDraggingInformation pilot = steppedOff(14);
        assertTrue(pilot.isEntityBeingDraggedByAShip(), "the engine would drag them by her move");
        // The engine's order on a client: her new transform is put in place, then the dragger runs (contract test);
        // the hook is the dragger's head, so it sees her previous and new transforms.
        assertTrue(VsEntityDragging.forgetIfTeleported(pilot, CORRIDOR, SPIN_UP));
        assertFalse(pilot.isEntityBeingDraggedByAShip(), "the dragger leaves them where they are");
        assertNull(pilot.getLastShipStoodOn());
        assertNull(pilot.bestRelativeEntityPosition(), "and the server keeps no position of theirs in her frame");
    }

    @Test
    void aGuardThatLooksBeforeHerTransformMovesSeesNoJumpAndLeavesThemToTheDragger() {
        // The warp client's old guard ran at the start of the tick, before the tick's end put her new transform in
        // place: her previous and current transforms were still both the spin-up's, so it forgot nothing, and the
        // engine still counted them dragged. That the dragger then runs after the transform in the same tick, and so
        // carried them by the whole jump (the live run's return point, (5600008, 152, 5599993)), is the call order
        // VsTeleportDragContractTest pins in Valkyrien Skies' own code; this test cannot show it.
        EntityDraggingInformation pilot = steppedOff(14);
        assertFalse(VsEntityDragging.forgetIfTeleported(pilot, SPIN_UP, SPIN_UP));
        assertTrue(pilot.isEntityBeingDraggedByAShip());
        assertEquals(SHIP, pilot.getLastShipStoodOn());
    }

    @Test
    void oneWhoLeftHerLongBeforeIsNotTouchedAndIsNotDraggedEither() {
        EntityDraggingInformation pilot = steppedOff(46);
        assertFalse(pilot.isEntityBeingDraggedByAShip(), "2.3 s: beyond the engine's 25 ticks");
        assertFalse(VsEntityDragging.forgetIfTeleported(pilot, CORRIDOR, SPIN_UP));
        assertEquals(SHIP, pilot.getLastShipStoodOn());
    }

    @Test
    void aShipInFlightStillCarriesWhoeverStandsOnHerAndFliesOverHer() {
        // On foot or flying, the engine's record is the same; only a teleport is refused.
        EntityDraggingInformation crew = steppedOff(0);
        Vector3d flown = new Vector3d(SPIN_UP).add(12.5, 0, 0);
        assertFalse(VsEntityDragging.forgetIfTeleported(crew, flown, SPIN_UP), "250 m/s is 12.5 m a tick");
        assertTrue(crew.isEntityBeingDraggedByAShip());
    }

    @Test
    void oneSeatedInAChairIsNeverDraggedSoHerJumpLeavesTheirRecordAlone() {
        // A Voidcraft chair's seat rides in her shipyard; the engine marks its rider mounted and never drags them, and
        // their client sends no report in her frame. They go with her because the seat does.
        EntityDraggingInformation seated = steppedOff(0);
        seated.setMountedToEntity(true);
        assertFalse(seated.isEntityBeingDraggedByAShip());
        assertFalse(VsEntityDragging.forgetIfTeleported(seated, CORRIDOR, SPIN_UP));
        assertEquals(SHIP, seated.getLastShipStoodOn(), "nothing of theirs is forgotten");
    }

    @Test
    void aReportMadeInTheFrameSheLeftIsAJumpAwayAndOneInHerFrameIsNot() {
        // The client's report: where it stands in her frame, made with the spin-up transform it still held.
        Vector3d inHerFrame = new Vector3d(PILOT).sub(SPIN_UP);
        Vector3d withHerOldTransform = new Vector3d(SPIN_UP).add(inHerFrame);
        Vector3d withHerNewTransform = new Vector3d(CORRIDOR).add(inHerFrame);
        assertFalse(VsEntityDragging.teleported(withHerOldTransform, PILOT));
        assertTrue(VsEntityDragging.teleported(withHerNewTransform, PILOT), "the server would have put them there");
    }
}
