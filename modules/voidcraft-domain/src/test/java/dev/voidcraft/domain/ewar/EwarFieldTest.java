package dev.voidcraft.domain.ewar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ewar.EwarMath;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #36: the field answers the two questions the jammed systems ask, keyed so that neither
 * answer can name where the jamming came from.
 */
class EwarFieldTest {

    private static final TickStamp NOW = new TickStamp(40L);
    private static final ShipKey VICTIM = new ShipKey(200L);
    private static final ShipKey OTHER = new ShipKey(300L);
    private static final ObserverId SEAT = new ObserverId(11L);
    private static final ObserverId OTHER_SEAT = new ObserverId(12L);

    @Test
    @DisplayName("an empty field reports no interference against anything")
    void anEmptyFieldReportsNothing() {
        assertEquals(0, EwarField.EMPTY.againstSuite(VICTIM, NOW));
        assertEquals(0, EwarField.EMPTY.againstLock(SEAT, VICTIM, NOW));
        assertEquals(0, EwarField.EMPTY.size());
    }

    @Test
    @DisplayName("barrage noise is keyed by the hull whose suite it lands on")
    void barrageIsKeyedByTheAffectedHull() {
        EwarField field = EwarField.builder(NOW).barrage(VICTIM, 400).build();
        assertEquals(400, field.againstSuite(VICTIM, NOW));
        assertEquals(0, field.againstSuite(OTHER, NOW));
    }

    @Test
    @DisplayName("targeted jamming is keyed by the seat and the ship its lock is on")
    void targetedIsKeyedByTheSeatAndTheTarget() {
        EwarField field = EwarField.builder(NOW).targeted(SEAT, VICTIM, 600).build();
        assertEquals(600, field.againstLock(SEAT, VICTIM, NOW));
        assertEquals(0, field.againstLock(OTHER_SEAT, VICTIM, NOW));
        assertEquals(0, field.againstLock(SEAT, OTHER, NOW));
    }

    @Test
    @DisplayName("neither keying answers the other's question")
    void theTwoKeyingsDoNotLeakIntoEachOther() {
        EwarField field = EwarField.builder(NOW)
                .barrage(VICTIM, 400)
                .targeted(SEAT, OTHER, 600)
                .build();
        assertEquals(0, field.againstLock(SEAT, VICTIM, NOW));
        assertEquals(0, field.againstSuite(OTHER, NOW));
    }

    @Test
    @DisplayName("two sources on one hull combine diminishingly rather than additively")
    void sourcesCombineDiminishingly() {
        EwarField field = EwarField.builder(NOW)
                .barrage(VICTIM, 600)
                .barrage(VICTIM, 600)
                .build();
        assertEquals(EwarMath.combine(600, 600), field.againstSuite(VICTIM, NOW));
        assertTrue(field.againstSuite(VICTIM, NOW) < 1200,
                "addition with a clamp would make the second jammer free");
        assertTrue(field.againstSuite(VICTIM, NOW) > 600,
                "and the second jammer must still be worth fitting");
    }

    @Test
    @DisplayName("no number of sources can push a hull past complete interference")
    void interferenceIsNeverMoreThanTotal() {
        EwarField.Builder builder = EwarField.builder(NOW);
        for (int source = 0; source < 40; source++) {
            builder.barrage(VICTIM, 900);
        }
        assertTrue(builder.build().againstSuite(VICTIM, NOW) <= 1000);
    }

    @Test
    @DisplayName("a contribution outside the permille range is refused where it was measured")
    void anOutOfRangeContributionIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> EwarField.builder(NOW).barrage(VICTIM, 1001));
        assertThrows(IllegalArgumentException.class,
                () -> EwarField.builder(NOW).targeted(SEAT, VICTIM, -1));
    }

    @Test
    @DisplayName("the band a crew may be told is derived from their own suite's shortfall")
    void theBandIsDerivedFromTheSuiteAnswer() {
        EwarField field = EwarField.builder(NOW).barrage(VICTIM, 800).build();
        assertEquals(InterferenceBand.SEVERE, field.bandAgainstSuite(VICTIM, NOW));
        assertEquals(InterferenceBand.NONE, field.bandAgainstSuite(OTHER, NOW));
    }

    @Test
    @DisplayName("a field remembers the tick it measured")
    void aFieldRemembersItsTick() {
        assertEquals(NOW, EwarField.builder(NOW).build().builtAt());
    }
}
