package dev.voidcraft.model.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.collision.WorkLedger.ReleaseReason;
import java.math.BigInteger;
import java.util.EnumSet;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/** Issue #647, A4: the joule ledger's identity under every operation, and the state machine's table. */
class WorkLedgerTest {

    @Test
    void theIdentityHoldsUnderTwoHundredThousandRandomOperations() {
        Random random = new Random(647);
        for (int run = 0; run < 2_000; run++) {
            WorkLedger ledger = WorkLedger.EMPTY;
            BigInteger admitted = BigInteger.ZERO;
            long ceiling = random.nextBoolean() ? CollisionCaps.JOULES_CEILING : random.nextInt(1_000_000);
            for (int step = 0; step < 100; step++) {
                long amount = random.nextInt(4) == 0 ? CollisionCaps.JOULES_CEILING : random.nextInt(100_000);
                WorkLedger next = switch (random.nextInt(4)) {
                    case 0 -> ledger.admit(amount, ceiling).orElse(ledger);
                    case 1 -> ledger.release(Math.min(amount, ledger.pending()),
                            ReleaseReason.values()[random.nextInt(ReleaseReason.values().length)]).orElseThrow();
                    case 2 -> ledger.reserve(Math.min(amount, ledger.pending())).orElseThrow();
                    default -> {
                        long reserved = Math.min(amount, ledger.reserved());
                        long consumed = reserved == 0 ? 0 : (long) (random.nextDouble() * reserved);
                        long left = reserved - consumed;
                        long refused = left == 0 ? 0 : (long) (random.nextDouble() * left);
                        yield ledger.settle(reserved, consumed, refused).orElseThrow();
                    }
                };
                if (next.generated() != ledger.generated()) {
                    admitted = admitted.add(BigInteger.valueOf(next.generated() - ledger.generated()));
                }
                assertTrue(next.consumed() >= ledger.consumed(), "consumed never goes back");
                assertTrue(next.releasedTotal() >= ledger.releasedTotal(), "a release is never undone");
                ledger = next;
                assertEquals(admitted, BigInteger.valueOf(ledger.generated()));
                assertEquals(ledger.generated(),
                        ledger.pending() + ledger.reserved() + ledger.consumed() + ledger.releasedTotal());
                assertTrue(ledger.pending() <= ceiling || ledger.generated() > ceiling);
            }
        }
    }

    @Test
    void nothingOverflowsOrGoesNegative() {
        WorkLedger huge = new WorkLedger(Long.MAX_VALUE - 5, Long.MAX_VALUE - 5, 0, 0, Map.of());
        assertTrue(huge.admit(10, Long.MAX_VALUE).isEmpty(), "an overflowing admission is refused, not wrapped");
        assertTrue(huge.reserve(Long.MAX_VALUE).isEmpty());
        assertTrue(WorkLedger.EMPTY.release(1, ReleaseReason.EXPIRED).isEmpty());
        assertTrue(WorkLedger.EMPTY.reserve(-1).isEmpty());
        assertTrue(WorkLedger.EMPTY.admit(-1, 10).isEmpty());
        WorkLedger reserved = WorkLedger.EMPTY.admit(100, 1_000).orElseThrow().reserve(60).orElseThrow();
        assertTrue(reserved.settle(60, 61, 0).isEmpty(), "more consumed than reserved");
        assertTrue(reserved.settle(60, 30, 31).isEmpty(), "more refused than left");
        assertTrue(reserved.settle(61, 0, 0).isEmpty(), "more settled than reserved");
        assertThrows(IllegalArgumentException.class, () -> new WorkLedger(10, 5, 0, 0, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new WorkLedger(10, -5, 15, 0, Map.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new WorkLedger(10, 10, 0, 0, Map.of(ReleaseReason.EXPIRED, -1L)));
    }

    @Test
    void theCapReleasesWhatItRefusesByName() {
        WorkLedger ledger = WorkLedger.EMPTY.admit(1_500, 1_000).orElseThrow();
        assertEquals(1_000, ledger.pending());
        assertEquals(500, ledger.released(ReleaseReason.EPISODE_CAP));
        WorkLedger again = ledger.admit(200, 1_000).orElseThrow();
        assertEquals(1_000, again.pending(), "the cap is on everything an episode ever generates");
        assertEquals(700, again.released(ReleaseReason.EPISODE_CAP));
    }

    @Test
    void terminalStatesMoveNowhereAndEveryStateCanBeCancelled() {
        for (EpisodeState state : EpisodeState.values()) {
            for (EpisodeState next : EpisodeState.values()) {
                if (state.terminal()) {
                    assertFalse(state.canMoveTo(next), state + " -> " + next);
                }
            }
            assertFalse(state.canMoveTo(state));
            if (!state.terminal()) {
                assertTrue(state.canMoveTo(EpisodeState.CANCELLED), state + " can be cancelled");
            }
        }
        assertFalse(EpisodeState.PLANNED.canMoveTo(EpisodeState.CLOSED), "a reserved slice blocks closing");
        assertFalse(EpisodeState.OBSERVED.canMoveTo(EpisodeState.PLANNED), "nothing to plan before validation");
        assertEquals(EnumSet.of(EpisodeState.CANCELLED, EpisodeState.CLOSED),
                EnumSet.copyOf(java.util.Arrays.stream(EpisodeState.values()).filter(EpisodeState::terminal)
                        .toList()));
    }
}
