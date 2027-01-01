package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.BreachRole;
import dev.voidcraft.model.warp.Warp.BreachStage;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;

/**
 * The exacthull review's finding 3: when this crew's Helm answers again is what the server said, when it said it,
 * not a lead counted on the client's clock; and only a cue for this crew's own ship (role CHASER) says it.
 */
class WarpHelmFreeTest {

    private static Warp.Breach cue(BreachStage stage, BreachRole role) {
        return new Warp.Breach(stage, role, 1, 2, 0, 0, 0, 0);
    }

    @Test
    void theHelmAnswersFromTheMomentTheServerSaysItDidAndNotBefore() {
        WarpHelmFree free = new WarpHelmFree();
        free.told(cue(BreachStage.TEAR, BreachRole.CHASER), 1_000);
        free.told(cue(BreachStage.JOINED, BreachRole.CHASER), 2_000);
        assertEquals(OptionalLong.empty(), free.since(), "joined, still led");
        free.told(cue(BreachStage.FREE, BreachRole.CHASER), 9_000_000_000L);
        assertEquals(OptionalLong.of(9_000_000_000L), free.since());
    }

    @Test
    void aCueForAnotherCrewSaysNothingAndANewBreakInOrTheEndTakesItBack() {
        WarpHelmFree free = new WarpHelmFree();
        free.told(cue(BreachStage.FREE, BreachRole.HOST), 5);
        free.told(cue(BreachStage.FREE, BreachRole.MATE), 6);
        assertEquals(OptionalLong.empty(), free.since(), "the host's crew never fly her");
        free.told(cue(BreachStage.FREE, BreachRole.CHASER), 7);
        free.told(cue(BreachStage.CLOSING, BreachRole.CHASER), 8);
        assertEquals(OptionalLong.empty(), free.since(), "another break-in of hers begins");
        free.told(cue(BreachStage.FREE, BreachRole.CHASER), 9);
        free.clear();
        assertEquals(OptionalLong.empty(), free.since(), "the trip or the connection ended");
    }
}
