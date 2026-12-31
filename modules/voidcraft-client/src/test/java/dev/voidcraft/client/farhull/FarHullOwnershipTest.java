package dev.voidcraft.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.farhull.FarHullOwnership.Owner;
import org.junit.jupiter.api.Test;

/**
 * Issue #999's one answer per ship: near or far, never both, never neither while either could draw her.
 *
 * <p>Red without {@link FarHullOwnership}: a hull arriving chunk by chunk would be drawn with holes by the engine and
 * whole by the far pass at once, or (were the far hull dropped the moment the engine held her) with holes alone.
 */
class FarHullOwnershipTest {

    @Test
    void farUntilTheEngineHoldsHerWholeForAMoment() {
        FarHullOwnership owners = new FarHullOwnership();
        assertEquals(Owner.FAR, owners.decide(7, false, 0, true, 0.0), "not loaded: the far hull");
        assertEquals(Owner.FAR, owners.decide(7, true, 0.4, true, 0.1), "loaded with holes: still the far hull");
        assertEquals(Owner.FAR, owners.decide(7, true, 0.95, true, 0.2), "whole, but not for long yet");
        assertEquals(Owner.FAR, owners.decide(7, true, 0.95, true, 0.45));
        assertEquals(Owner.NEAR, owners.decide(7, true, 1.0, true, 0.55), "whole for 0.3 s: the engine's");
        assertEquals(Owner.NEAR, owners.last(7));
    }

    @Test
    void neverNeitherWhileEitherCouldDrawHer() {
        FarHullOwnership owners = new FarHullOwnership();
        assertEquals(Owner.NEAR, owners.decide(7, true, 0.2, false, 0.0), "no far hull: whatever the engine has");
        assertEquals(Owner.NEAR, owners.decide(7, true, 1.0, false, 0.1), "whole and no far hull: at once");
        assertEquals(Owner.NONE, owners.decide(7, false, 0, false, 0.2), "nothing knows her");
    }

    @Test
    void losingHerChunksHandsBackToTheFarHull() {
        FarHullOwnership owners = new FarHullOwnership();
        owners.decide(7, true, 1.0, true, 0.0);
        assertEquals(Owner.NEAR, owners.decide(7, true, 1.0, true, 0.5));
        assertEquals(Owner.FAR, owners.decide(7, true, 0.5, true, 0.6), "unloading: the far hull again");
        assertEquals(Owner.FAR, owners.decide(7, true, 1.0, true, 0.7), "and the hold starts again");
        owners.forget(7);
        assertEquals(Owner.NONE, owners.last(7));
    }
}
