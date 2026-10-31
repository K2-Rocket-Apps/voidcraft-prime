package dev.voidcraft.adapter.vs.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** ADR-0145: the identity a Valkyrien Skies player wrapper settles on, and how respawned wrappers chain. */
class VsPlayerContinuityTest {

    private static final UUID RANDOM = UUID.fromString("1175a1d0-c8d2-4038-ab42-ca695f6e3891");
    private static final UUID PROFILE = UUID.fromString("c2bf9047-3453-3fe4-b2b6-4f0a958cbf87");

    /** A wrapper as the mixin presents it: only its successor link. */
    private static final class Wrapper implements VsPlayerContinuity.Link {
        private VsPlayerContinuity.Link successor;

        @Override
        public VsPlayerContinuity.Link voidcraft$successor() {
            return successor;
        }

        @Override
        public void voidcraft$setSuccessor(VsPlayerContinuity.Link next) {
            successor = next;
        }
    }

    @Test
    void aWrapperTakesTheUuidItsConstructedEntityHolds() {
        assertEquals(PROFILE, VsPlayerContinuity.settledUuid(RANDOM, PROFILE, true));
        assertTrue(VsPlayerContinuity.settled(true, true));
    }

    @Test
    void aWrapperWhoseEntityIsGoneKeepsWhatItHasAndStopsLooking() {
        assertEquals(RANDOM, VsPlayerContinuity.settledUuid(RANDOM, null, false));
        assertTrue(VsPlayerContinuity.settled(false, false));
    }

    @Test
    void aWrapperAskedDuringConstructionKeepsLookingLater() {
        assertEquals(RANDOM, VsPlayerContinuity.settledUuid(RANDOM, RANDOM, false));
        assertFalse(VsPlayerContinuity.settled(true, false));
    }

    @Test
    void twoRespawnsOfOnePlayerSettleOnOneIdentity() {
        // Each Player entity starts with its own random UUID; the profile's is the same for all of them.
        UUID first = VsPlayerContinuity.settledUuid(UUID.randomUUID(), PROFILE, true);
        UUID second = VsPlayerContinuity.settledUuid(UUID.randomUUID(), PROFILE, true);
        assertEquals(first, second);
    }

    @Test
    void everyWrapperOfAPlayerResolvesToTheNewest() {
        Wrapper login = new Wrapper();
        Wrapper firstRespawn = new Wrapper();
        Wrapper secondRespawn = new Wrapper();
        VsPlayerContinuity.succeed(login, firstRespawn);
        VsPlayerContinuity.succeed(firstRespawn, secondRespawn);

        assertSame(secondRespawn, VsPlayerContinuity.newest(login));
        assertSame(secondRespawn, VsPlayerContinuity.newest(firstRespawn));
        assertSame(secondRespawn, VsPlayerContinuity.newest(secondRespawn));
    }

    @Test
    void aWrapperThatWasNeverReplacedIsItsOwnNewest() {
        Wrapper only = new Wrapper();
        assertSame(only, VsPlayerContinuity.newest(only));
    }

    @Test
    void aLinkBackToAnOlderWrapperIsRefused() {
        Wrapper login = new Wrapper();
        Wrapper respawn = new Wrapper();
        VsPlayerContinuity.succeed(login, respawn);
        VsPlayerContinuity.succeed(respawn, login);

        assertNull(respawn.voidcraft$successor());
        assertSame(respawn, VsPlayerContinuity.newest(login));
    }

    @Test
    void selfAndMissingLinksAreIgnored() {
        Wrapper only = new Wrapper();
        VsPlayerContinuity.succeed(only, only);
        VsPlayerContinuity.succeed(only, null);
        VsPlayerContinuity.succeed(null, only);
        assertNull(only.voidcraft$successor());
    }

    @Test
    void aCycleSomeoneElseMadeIsReportedNotFollowedForever() {
        Wrapper a = new Wrapper();
        Wrapper b = new Wrapper();
        a.voidcraft$setSuccessor(b);
        b.voidcraft$setSuccessor(a);
        assertThrows(IllegalStateException.class, () -> VsPlayerContinuity.newest(a));
    }
}
