package dev.voidcraft.adapter.vs.player;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/** ADR-0145: the identity a Valkyrien Skies player wrapper settles on, and how respawned wrappers continue it. */
class VsPlayerContinuityTest {

    private static final UUID RANDOM = UUID.fromString("1175a1d0-c8d2-4038-ab42-ca695f6e3891");
    private static final UUID PROFILE = UUID.fromString("c2bf9047-3453-3fe4-b2b6-4f0a958cbf87");

    /** A wrapper as the mixin presents it: an identity that settles once, and a successor link. */
    private static final class Wrapper implements VsPlayerContinuity.Link {
        private UUID uuid;
        private final UUID entityUuid;
        private boolean settled;
        private VsPlayerContinuity.Link successor;

        Wrapper(UUID captured, UUID entityUuid) {
            this.uuid = captured;
            this.entityUuid = entityUuid;
        }

        @Override
        public VsPlayerContinuity.Link voidcraft$successor() {
            return successor;
        }

        @Override
        public void voidcraft$setSuccessor(VsPlayerContinuity.Link next) {
            successor = next;
        }

        @Override
        public UUID voidcraft$identity() {
            if (!settled) {
                uuid = VsPlayerContinuity.settledUuid(uuid, entityUuid);
                settled = true;
            }
            return uuid;
        }

        @Override
        public void voidcraft$adoptIdentity(UUID identity) {
            uuid = identity;
            settled = true;
        }
    }

    private static Wrapper wrapper() {
        return new Wrapper(UUID.randomUUID(), PROFILE);
    }

    @Test
    void aWrapperTakesTheUuidItsEntityHolds() {
        assertEquals(PROFILE, VsPlayerContinuity.settledUuid(RANDOM, PROFILE));
    }

    @Test
    void aWrapperWhoseEntityIsGoneKeepsWhatItCopied() {
        assertEquals(RANDOM, VsPlayerContinuity.settledUuid(RANDOM, null));
    }

    @Test
    void aRespawnedWrapperAdoptsTheOldIdentityWhateverItsEntityHolds() {
        // The playtest's case, and the integrated host whose save holds another UUID: the new entity's UUID is not the
        // one the old wrapper settled on. The new wrapper must still be equal to the old one.
        Wrapper login = new Wrapper(RANDOM, RANDOM);
        Wrapper respawn = new Wrapper(UUID.randomUUID(), PROFILE);

        assertTrue(VsPlayerContinuity.succeed(login, respawn));
        assertEquals(login.voidcraft$identity(), respawn.voidcraft$identity());
    }

    @Test
    void everyWrapperOfAPlayerResolvesToTheNewestAndSharesOneIdentity() {
        Wrapper login = wrapper();
        Wrapper firstRespawn = wrapper();
        Wrapper secondRespawn = wrapper();
        assertTrue(VsPlayerContinuity.succeed(login, firstRespawn));
        assertTrue(VsPlayerContinuity.succeed(firstRespawn, secondRespawn));

        assertSame(secondRespawn, VsPlayerContinuity.newest(login));
        assertSame(secondRespawn, VsPlayerContinuity.newest(firstRespawn));
        assertSame(secondRespawn, VsPlayerContinuity.newest(secondRespawn));
        assertEquals(login.voidcraft$identity(), secondRespawn.voidcraft$identity());
    }

    @Test
    void aSecondLinkFromTheSameOldWrapperJoinsTheEndOfItsChain() {
        Wrapper login = wrapper();
        Wrapper respawn = wrapper();
        Wrapper later = wrapper();
        assertTrue(VsPlayerContinuity.succeed(login, respawn));
        assertTrue(VsPlayerContinuity.succeed(login, later));

        assertSame(respawn, login.voidcraft$successor(), "an existing link is never overwritten");
        assertSame(later, VsPlayerContinuity.newest(login));
    }

    @Test
    void aLongChainIsShortenedOnceWalked() {
        Wrapper login = wrapper();
        Wrapper current = login;
        for (int respawn = 0; respawn < 5; respawn++) {
            Wrapper next = wrapper();
            assertTrue(VsPlayerContinuity.succeed(current, next));
            current = next;
        }
        assertSame(current, VsPlayerContinuity.newest(login));
        assertSame(current, login.voidcraft$successor());
    }

    @Test
    void aWrapperThatWasNeverReplacedIsItsOwnNewest() {
        Wrapper only = wrapper();
        assertSame(only, VsPlayerContinuity.newest(only));
    }

    @Test
    void aLinkBackToAnOlderWrapperIsRefused() {
        Wrapper login = wrapper();
        Wrapper respawn = wrapper();
        assertTrue(VsPlayerContinuity.succeed(login, respawn));

        assertFalse(VsPlayerContinuity.succeed(respawn, login));
        assertNull(respawn.voidcraft$successor());
        assertSame(respawn, VsPlayerContinuity.newest(login));
    }

    @Test
    void aNewWrapperThatAlreadyHasASuccessorIsRefused() {
        Wrapper other = wrapper();
        Wrapper elsewhere = wrapper();
        other.voidcraft$setSuccessor(elsewhere);
        Wrapper login = wrapper();

        assertFalse(VsPlayerContinuity.succeed(login, other));
        assertNull(login.voidcraft$successor());
    }

    @Test
    void selfAndMissingLinksAreIgnored() {
        Wrapper only = wrapper();
        assertFalse(VsPlayerContinuity.succeed(only, only));
        assertFalse(VsPlayerContinuity.succeed(only, null));
        assertFalse(VsPlayerContinuity.succeed(null, only));
        assertNull(only.voidcraft$successor());
    }

    @Test
    void aCycleSomeoneElseMadeIsReportedNotFollowedForever() {
        Wrapper a = wrapper();
        Wrapper b = wrapper();
        a.voidcraft$setSuccessor(b);
        b.voidcraft$setSuccessor(a);
        assertThrows(IllegalStateException.class, () -> VsPlayerContinuity.newest(a));
    }
}
