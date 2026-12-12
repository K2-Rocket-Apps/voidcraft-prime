package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionWarning.Band;
import dev.voidcraft.domain.collision.CollisionWarning.Contact;
import dev.voidcraft.domain.collision.CollisionWarning.Ground;
import dev.voidcraft.domain.collision.CollisionWarning.Result;
import dev.voidcraft.domain.collision.CollisionWarning.Sample;
import dev.voidcraft.domain.collision.CollisionWarning.Source;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import org.junit.jupiter.api.Test;

class CollisionWarningTest {

    private static final WorldPoint HERE = new WorldPoint(0, 100, 0);

    @Test
    void aHeadOnApproachGivesTheTimeAndClosingSpeed() {
        // 200 m apart closing at 30 + 10 m/s: the centres meet at 5 s, the 5 m spheres touch 190 m on, at 4.75 s.
        Contact ship = new Contact(42, new WorldPoint(0, 100, 200), new WorldVector(0, 0, -10), 5);
        Result result = CollisionWarning.assess(HERE, new WorldVector(0, 0, 30), 5, List.of(ship), List.of());
        assertEquals(Band.COLLISION, result.band());
        assertEquals(Source.CONTACT, result.source().orElseThrow());
        assertEquals(4.75, result.seconds(), 1e-9);
        assertEquals(40.0, result.closingSpeed(), 1e-9);
        assertEquals(42, result.contact().getAsLong());
    }

    @Test
    void aNearMissIsACautionAndAWideMissIsClear() {
        Contact near = new Contact(1, new WorldPoint(18, 100, 200), WorldVector.ZERO, 5);
        Result caution = CollisionWarning.assess(HERE, new WorldVector(0, 0, 30), 5, List.of(near), List.of());
        assertEquals(Band.CAUTION, caution.band());
        Contact wide = new Contact(1, new WorldPoint(60, 100, 200), WorldVector.ZERO, 5);
        assertEquals(Band.CLEAR,
                CollisionWarning.assess(HERE, new WorldVector(0, 0, 30), 5, List.of(wide), List.of()).band());
    }

    @Test
    void aCollisionBeyondTheShortHorizonIsOnlyACaution() {
        Contact far = new Contact(1, new WorldPoint(0, 100, 300), WorldVector.ZERO, 5);
        Result result = CollisionWarning.assess(HERE, new WorldVector(0, 0, 30), 5, List.of(far), List.of());
        assertEquals(Band.CAUTION, result.band());
        assertEquals(290.0 / 30, result.seconds(), 1e-9);
    }

    @Test
    void anOpeningOrParkedContactGivesNoWarning() {
        Contact behind = new Contact(1, new WorldPoint(0, 100, -50), WorldVector.ZERO, 5);
        Contact beside = new Contact(2, new WorldPoint(8, 100, 0), WorldVector.ZERO, 5);
        assertEquals(Band.CLEAR, CollisionWarning.assess(HERE, new WorldVector(0, 0, 30), 5,
                List.of(behind), List.of()).band());
        assertEquals(Band.CLEAR, CollisionWarning.assess(HERE, WorldVector.ZERO, 5, List.of(beside),
                List.of()).band());
    }

    @Test
    void terrainWarnsByTheTimeToTheFirstSolidSample() {
        List<Sample> probe = List.of(new Sample(16, Ground.CLEAR), new Sample(32, Ground.CLEAR),
                new Sample(48, Ground.SOLID), new Sample(64, Ground.UNKNOWN));
        Result result = CollisionWarning.assess(HERE, new WorldVector(0, -12, 0), 5, List.of(), probe);
        assertEquals(Band.COLLISION, result.band());
        assertEquals(Source.TERRAIN, result.source().orElseThrow());
        assertEquals(4.0, result.seconds(), 1e-9);
        assertEquals(12.0, result.closingSpeed(), 1e-9);
        assertFalse(result.terrainNoData());
    }

    @Test
    void unloadedTerrainIsNoDataNeverClear() {
        List<Sample> probe = List.of(new Sample(16, Ground.CLEAR), new Sample(32, Ground.UNKNOWN),
                new Sample(48, Ground.SOLID));
        Result result = CollisionWarning.assess(HERE, new WorldVector(0, -12, 0), 5, List.of(), probe);
        assertEquals(Band.CLEAR, result.band());
        assertTrue(result.terrainNoData());
    }

    @Test
    void theGravestWarningWinsAndTiesGoToTheSoonest() {
        Contact caution = new Contact(1, new WorldPoint(18, 100, 100), WorldVector.ZERO, 5);
        Contact collision = new Contact(2, new WorldPoint(0, 100, 120), WorldVector.ZERO, 5);
        Contact sooner = new Contact(3, new WorldPoint(0, 100, 60), WorldVector.ZERO, 5);
        Result result = CollisionWarning.assess(HERE, new WorldVector(0, 0, 30), 5,
                List.of(caution, collision, sooner), List.of());
        assertEquals(Band.COLLISION, result.band());
        assertEquals(3, result.contact().getAsLong());
    }
}
