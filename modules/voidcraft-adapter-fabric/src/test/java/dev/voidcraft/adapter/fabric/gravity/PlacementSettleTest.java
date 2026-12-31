package dev.voidcraft.adapter.fabric.gravity;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The Cosco hang (2026-12-29, cosco-play15): her ENGAGE turn swung her 88 degrees in place and the server put her pilot
 * back on her deck, 239.6 m from where he had stood. His client had not yet been sent her turned transform; when it
 * came, it carried him by her turn a second time, and the next position he reported was 239.5 m from where the server
 * had put him; or, the other way round, Valkyrien Skies' own report in her frame, worked out with her old transform,
 * put him there on the server first. Valkyrien Skies switches the movement checks off, so the next report moved him
 * between the two, sweeping his body through her hull. For a short while after the server places a player aboard, a
 * report that far from where the server holds them is answered by a teleport to whichever end is nearer the
 * placement, as vanilla answers a move too quick.
 */
class PlacementSettleTest {

    private static final long SECOND = 1_000_000_000L;
    private static final UUID PILOT = new UUID(1, 2);
    private static final UUID OTHER = new UUID(3, 4);

    /** The live run's numbers: where the server put him, and her 88-degree turn once more about her anchor. */
    private static final double[] PLACED = {482.6, 160.3, 42713.6};
    private static final double[] DOUBLED = {720.6, 160.3, 42719.1};

    private static boolean refuses(PlacementSettle settle, UUID who, double[] to, long now) {
        return settle.refuses(who, PLACED[0], PLACED[1], PLACED[2], to[0], to[1], to[2], now);
    }

    @Test
    void aReportHerTurnAwayFromHisPlacementIsRefused() {
        PlacementSettle settle = new PlacementSettle();
        settle.placed(PILOT, PLACED[0], PLACED[1], PLACED[2]);
        assertTrue(refuses(settle, PILOT, DOUBLED, 0), "before the placement's tick has ended");
        settle.tick(0);
        assertTrue(refuses(settle, PILOT, DOUBLED, SECOND), "a second later");
    }

    @Test
    void hisClientCarriedRoundHerAgainIsSentBackToTheServersPlace() {
        PlacementSettle settle = new PlacementSettle();
        settle.placed(PILOT, PLACED[0], PLACED[1], PLACED[2]);
        settle.tick(0);
        assertArrayEquals(PLACED, settle.sendTo(PILOT, PLACED[0], PLACED[1], PLACED[2], DOUBLED[0], DOUBLED[1],
                DOUBLED[2], 1), 1e-9);
    }

    @Test
    void herOwnFramesReportMovedHimThereFirstSoHeIsPutAtHisReport() {
        // VSGamePackets: setPos(ship.shipToWorld(relative)), relative made by his client with her old transform.
        PlacementSettle settle = new PlacementSettle();
        settle.placed(PILOT, PLACED[0], PLACED[1], PLACED[2]);
        settle.tick(0);
        double[] report = {PLACED[0] + 0.2, PLACED[1], PLACED[2] - 0.1};
        assertTrue(settle.refuses(PILOT, DOUBLED[0], DOUBLED[1], DOUBLED[2], report[0], report[1], report[2], 1));
        assertArrayEquals(report, settle.sendTo(PILOT, DOUBLED[0], DOUBLED[1], DOUBLED[2], report[0], report[1],
                report[2], 1), 1e-9);
    }

    @Test
    void nobodySettlingKeepsTheServersPlace() {
        PlacementSettle settle = new PlacementSettle();
        assertArrayEquals(DOUBLED, settle.sendTo(PILOT, DOUBLED[0], DOUBLED[1], DOUBLED[2], PLACED[0], PLACED[1],
                PLACED[2], 1), 1e-9);
    }

    @Test
    void aStepAWalkOrAFallIsNot() {
        PlacementSettle settle = new PlacementSettle();
        settle.placed(PILOT, PLACED[0], PLACED[1], PLACED[2]);
        settle.tick(0);
        assertFalse(refuses(settle, PILOT, new double[] {PLACED[0] + 0.3, PLACED[1], PLACED[2] - 0.2}, 1));
        assertFalse(refuses(settle, PILOT, new double[] {PLACED[0], PLACED[1] - 3.9, PLACED[2]}, 1), "a tick's fall");
        assertFalse(refuses(settle, PILOT,
                new double[] {PLACED[0] + PlacementSettle.MAX_METRES - 0.01, PLACED[1], PLACED[2]}, 1));
        assertTrue(refuses(settle, PILOT,
                new double[] {PLACED[0] + PlacementSettle.MAX_METRES + 0.01, PLACED[1], PLACED[2]}, 1));
    }

    @Test
    void theWindowStartsWhenThePlacementsTickEnds() {
        // ENGAGE's own tick took 2.6 s: a window counted from inside it would have closed before her transform left.
        PlacementSettle settle = new PlacementSettle();
        settle.placed(PILOT, PLACED[0], PLACED[1], PLACED[2]);
        assertTrue(refuses(settle, PILOT, DOUBLED, 100 * SECOND), "no tick has ended since he was placed");
        settle.tick(100 * SECOND);
        settle.tick(100 * SECOND + SECOND / 20);
        assertTrue(refuses(settle, PILOT, DOUBLED, 100 * SECOND + PlacementSettle.SETTLE_NANOS - 1));
    }

    @Test
    void afterTheWindowValkyrienSkiesRulesAgain() {
        PlacementSettle settle = new PlacementSettle();
        settle.placed(PILOT, PLACED[0], PLACED[1], PLACED[2]);
        settle.tick(0);
        assertFalse(refuses(settle, PILOT, DOUBLED, PlacementSettle.SETTLE_NANOS + 1));
        assertFalse(settle.settling(PILOT, PlacementSettle.SETTLE_NANOS + 1), "and the record is gone");
        settle.tick(PlacementSettle.SETTLE_NANOS + 2);
        assertFalse(refuses(settle, PILOT, DOUBLED, PlacementSettle.SETTLE_NANOS + 3));
    }

    @Test
    void aSecondPlacementOpensTheWindowAgain() {
        PlacementSettle settle = new PlacementSettle();
        settle.placed(PILOT, PLACED[0], PLACED[1], PLACED[2]);
        settle.tick(0);
        settle.placed(PILOT, PLACED[0], PLACED[1], PLACED[2]);
        settle.tick(10 * SECOND);
        assertTrue(refuses(settle, PILOT, DOUBLED, 10 * SECOND + SECOND));
    }

    @Test
    void nobodyElseIsTouched() {
        PlacementSettle settle = new PlacementSettle();
        settle.placed(PILOT, PLACED[0], PLACED[1], PLACED[2]);
        settle.tick(0);
        assertFalse(refuses(settle, OTHER, DOUBLED, 1));
        settle.clear();
        assertFalse(refuses(settle, PILOT, DOUBLED, 1), "cleared at server stop");
    }

    @Test
    void anUnreadableReportIsLeftToVanilla() {
        // Vanilla disconnects a client that reports a non-finite position, after this check.
        PlacementSettle settle = new PlacementSettle();
        settle.placed(PILOT, PLACED[0], PLACED[1], PLACED[2]);
        settle.tick(0);
        assertFalse(refuses(settle, PILOT, new double[] {Double.NaN, PLACED[1], PLACED[2]}, 1));
    }
}
