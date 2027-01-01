package dev.voidcraft.engine.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.body.BodyId;
import java.util.List;
import org.junit.jupiter.api.Test;

final class WorkSharesTest {
    private static final BodyId ONE = new BodyId(1);

    private static WorkShares shares() {
        return new WorkShares(new RegionConfig(1, 3, 15, 2000, 10, 100, 100, 24), new ContactBook());
    }

    private static WorkShares.Crash next(WorkShares shares) {
        var crash = new WorkShares.Crash();
        crash.bodies.add(ONE);
        crash.solved = true;
        shares.choose(List.of(crash));
        return crash;
    }

    @Test
    void aGroupCannotSaveUpWorkOrStartAStepWithExactlyZeroLeft() {
        WorkShares shares = shares();
        shares.open();
        shares.did(next(shares), List.of(ONE), 1, false, 0, RegionConfig.STEP, true);
        shares.close();
        shares.open();
        shares.did(next(shares), List.of(ONE), 20, false, 0, RegionConfig.STEP, true);
        assertTrue(next(shares).held);
        assertEquals(1, shares.close().get(0).steps());
        shares.open();
        assertTrue(next(shares).held);
        assertEquals(0, shares.close().get(0).steps());
        shares.open();
        assertFalse(next(shares).held);
    }

    @Test
    void aRemovedBodyFinishesItsWorldWritesWhileTheOtherShipFlies() {
        var shares = new WorkShares(new RegionConfig(1, 1, 15, 2000, 10, 100, 1, 24), new ContactBook());
        shares.open();
        shares.did(next(shares), List.of(), 1, true, 4, RegionConfig.STEP, true);
        shares.close();
        var flyer = new WorkShares.Crash();
        flyer.bodies.add(new BodyId(2));
        flyer.flying = 1;
        for (int tick = 1; tick <= 4; tick++) {
            shares.open();
            shares.choose(List.of(flyer));
            shares.close();
            assertFalse(flyer.held);
            assertEquals((4 - tick) * 1000L, shares.books().leftBehind());
        }
    }

    @Test
    void countingTheLastStepCannotRestoreAForgottenBody() {
        WorkShares shares = shares();
        shares.open();
        var crash = next(shares);
        shares.forget(ONE.value());
        shares.did(crash, List.of(), 3, false, 0, RegionConfig.STEP, true);
        assertNull(shares.known(ONE.value()));
    }
}
