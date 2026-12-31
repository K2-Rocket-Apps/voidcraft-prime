package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 6.4 for the structural scanner: an in-process sweep showing it earns exactly what its row allows. DEEP on a
 * contact held in its 30 degree cone inside 400 m; nothing past its reach, nothing outside its cone, nothing unpowered.
 */
class StructuralScannerSweepTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);

    private static WorldPoint ahead(double metres) {
        return new WorldPoint(0.37, 64.61, -metres);
    }

    /** Twenty-five degrees off the bow: outside the scanner's half-cone of fifteen. */
    private static WorldPoint offTheBow(double metres) {
        return new WorldPoint(metres * Math.sin(Math.toRadians(25)), 64.61, -metres * Math.cos(Math.toRadians(25)));
    }

    private static SweepFixtures.World world(WorldPoint target) {
        SweepFixtures.World fixture = new SweepFixtures.World();
        scanner(fixture);
        fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
        fixture.world.present(SweepFixtures.candidate(SweepFixtures.TARGET_SHIP, target, EmissionProfile.SILENT));
        return fixture;
    }

    static ComponentRecord scanner(SweepFixtures.World fixture) {
        return SweepFixtures.install(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorTypes.STRUCTURAL_SCANNER,
                new BlockCell(0, 0, 5), new ModelVector(0, 0, -1), new ComponentHealth(100, 100),
                Optional.of(new SensorExtension(SensorTypes.STRUCTURAL_SCANNER, SensorMode.ACTIVE)));
    }

    private static Optional<ContactRecord> heldBy(SweepFixtures.World fixture, int ticks) {
        ObserverContext seat = SweepFixtures.observer(1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.science());
        fixture.ledger.register(seat);
        fixture.run(10L, ticks);
        return fixture.ledger.knowledgeOf(seat.id()).orElseThrow().of(SweepFixtures.TARGET_SHIP);
    }

    @Test
    @DisplayName("held in its cone well inside its reach, a contact is analysed: DEEP, from the scanner alone")
    void itAnalysesInsideItsReach() {
        // The deep floor is 650 permille of a head-on return and the signal falls linearly to nothing at 400 m, so a
        // silent hull is analysed inside about 140 m: the scanner is brought close, as plan 6.3 says.
        ContactRecord record = heldBy(world(ahead(100.0)), 800).orElseThrow(
                () -> new AssertionError("the scanner never acquired a contact 100 m off its bow"));
        assertEquals(ScanTier.DEEP, record.tier());
    }

    @Test
    @DisplayName("its signal falls to nothing at 400 m, so at 300 m it detects and no more")
    void nearItsEdgeItDetects() {
        ContactRecord record = heldBy(world(ahead(300.0)), 800).orElseThrow(
                () -> new AssertionError("300 m is inside the scanner's reach"));
        assertEquals(ScanTier.BASIC, record.tier(), "a crew brings the scanner close; that is the instrument");
    }

    @Test
    @DisplayName("past its 400 m it returns nothing")
    void nothingPastItsReach() {
        assertTrue(heldBy(world(ahead(480.0)), 800).isEmpty());
    }

    @Test
    @DisplayName("outside its 30 degree cone it returns nothing")
    void nothingOutsideItsCone() {
        assertTrue(heldBy(world(offTheBow(300.0)), 800).isEmpty());
    }

    @Test
    @DisplayName("unpowered it returns nothing")
    void nothingUnpowered() {
        SweepFixtures.World fixture = world(ahead(300.0));
        ComponentRecord scanner = fixture.registry.byCapability(SweepFixtures.OBSERVER_SHIP, SensorTypes.SENSOR_ARRAY)
                .get(0);
        fixture.power.shed(scanner.key());
        assertTrue(heldBy(fixture, 800).isEmpty());
    }
}
