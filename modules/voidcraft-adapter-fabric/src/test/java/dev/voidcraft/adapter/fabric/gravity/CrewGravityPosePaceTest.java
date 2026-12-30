package dev.voidcraft.adapter.fabric.gravity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import org.junit.jupiter.api.Test;

/**
 * chasestage, 2026-12-30: a held player standing still on a ship at rest reports their feet every third tick, not every
 * tick. Each report the server takes in costs a line in its debug log on the network thread, and that thread held the
 * log's lock for 540 ms while the server thread waited for it in the owner's playtest. While she moves, or they do,
 * every tick, as Issue #513 needs.
 */
class CrewGravityPosePaceTest {

    private static CrewGravityPosePacket.Pose pose(double z, long moves) {
        return new CrewGravityPosePacket.Pose(6L, new ModelPoint(1, 130, z), moves);
    }

    private static int sent(CrewGravityPosePacket.Pace pace, int ticks, boolean feetMove, boolean shipMoves) {
        int sent = 0;
        for (int t = 0; t < ticks; t++) {
            double z = feetMove ? t * 0.1 : 4;
            double worldZ = shipMoves ? 40_000 + t * 2.5 : 40_000;
            if (pace.due(pose(z, 0), 600, 66, worldZ, t)) {
                sent++;
            }
        }
        return sent;
    }

    @Test
    void standingStillOnAShipAtRestIsToldEveryThirdTick() {
        assertEquals(20, sent(new CrewGravityPosePacket.Pace(), 60, false, false));
    }

    @Test
    void walkingOrRidingAShipUnderWayIsToldEveryTick() {
        assertEquals(60, sent(new CrewGravityPosePacket.Pace(), 60, true, false));
        assertEquals(60, sent(new CrewGravityPosePacket.Pace(), 60, false, true));
    }

    @Test
    void anotherShipOrAServerMoveIsToldAtOnce() {
        CrewGravityPosePacket.Pace pace = new CrewGravityPosePacket.Pace();
        assertTrue(pace.due(pose(4, 0), 600, 66, 40_000, 0));
        assertTrue(pace.due(pose(4, 1), 600, 66, 40_000, 1), "the client handled a server move");
        assertTrue(pace.due(new CrewGravityPosePacket.Pose(7L, new ModelPoint(1, 130, 4), 1), 600, 66, 40_000, 2));
        pace.reset();
        assertTrue(pace.due(new CrewGravityPosePacket.Pose(7L, new ModelPoint(1, 130, 4), 1), 600, 66, 40_000, 3),
                "after a release the first report goes at once");
    }

    @Test
    void theLongestGapStaysInsideTheServersFreshness() {
        // CrewGravityHook.POSE_FRESH_TICKS is 4: a report older than that is not believed.
        assertTrue(CrewGravityPosePacket.Pace.KEEP_TICKS < 4);
    }
}
