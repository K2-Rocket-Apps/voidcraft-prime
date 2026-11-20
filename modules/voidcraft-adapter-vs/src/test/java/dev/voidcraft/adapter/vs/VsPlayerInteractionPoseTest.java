package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class VsPlayerInteractionPoseTest {

    @Test
    void heldFeetKeepFourMetreReachWhenTheWorldPositionLagsByManyMetres() {
        ModelPoint console = new ModelPoint(10.5, 11, 8.5);
        ModelPoint heldFeet = new ModelPoint(10.5, 11, 5.5);
        ModelPoint staleWorldThroughNewTransform = new ModelPoint(10.5, 11, -34.5);
        VsPlayerInteractionPose pose = new VsPlayerInteractionPose(true, Optional.of(heldFeet));
        ModelPoint resolved = pose.resolve(() -> staleWorldThroughNewTransform).orElseThrow();
        assertEquals(heldFeet, resolved);
        assertTrue(resolved.minus(console).length() <= 4.0);
        assertFalse(staleWorldThroughNewTransform.minus(console).length() <= 4.0);
    }

    @Test
    void heldFeetBeyondReachRemainBeyondReachEvenIfTheWorldPointAppearsAtTheConsole() {
        ModelPoint console = new ModelPoint(10.5, 11, 8.5);
        ModelPoint away = new ModelPoint(10.5, 11, 13.0);
        VsPlayerInteractionPose pose = new VsPlayerInteractionPose(true, Optional.of(away));
        assertTrue(pose.resolve(() -> console).orElseThrow().minus(console).length() > 4.0);
    }

    @Test
    void staleOrWrongShipHeldContextCannotFallBackToTheWorldPoint() {
        assertTrue(VsPlayerInteractionPose.UNAVAILABLE.resolve(() -> {
            throw new AssertionError("held context must not use a current-transform world position");
        }).isEmpty());
    }

    @Test
    void ordinaryOffShipAndSeatedPlayersRetainTheWorldPositionPath() {
        ModelPoint worldDerived = new ModelPoint(5, 6, 7);
        assertEquals(worldDerived, VsPlayerInteractionPose.WORLD.resolve(() -> worldDerived).orElseThrow());
    }

    @Test
    void nativeUseCheckMeasuresTheDeckEvenWhenTheWorldMetricApproachesItsEightMetreLimit() {
        var pose = new VsPlayerInteractionPose(true, Optional.of(new ModelPoint(0, 1, 0)));
        assertEquals(9.25, pose.useDistanceSquared(new ModelPoint(3, .5, 0), () -> 55.674293));
    }

    @Test
    void nativeUseCheckRetainsTheEightMetreBoundaryInsteadOfBypassingDistance() {
        var pose = new VsPlayerInteractionPose(true, Optional.of(new ModelPoint(0, 1, 0)));
        assertEquals(64, pose.useDistanceSquared(new ModelPoint(8, 1, 0), () -> 0));
    }

    @Test
    void nativeUseCheckFailsClosedForMissingOrMismatchedHeldPose() {
        assertEquals(Double.POSITIVE_INFINITY, VsPlayerInteractionPose.UNAVAILABLE
                .useDistanceSquared(new ModelPoint(0, 0, 0), () -> 0));
    }

    @Test
    void nativeUseCheckPreservesOrdinaryUnheldAndSeatedDistances() {
        assertEquals(37, VsPlayerInteractionPose.WORLD
                .useDistanceSquared(new ModelPoint(0, 0, 0), () -> 37));
    }
}
