package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 6.3, item 1, in the sweep: a fire-control array sees nothing the search array does not, and what it earns is
 * a tighter estimate of the contact in its narrow cone. ADR-0087 found small targets missed because the search
 * array's estimate was metres wide; a ship that fits one aims at a smaller box.
 */
class FireControlArraySweepTest {

    private static final WorldPoint ORIGIN = new WorldPoint(0, 64, 0);

    private static WorldPoint ahead(double metres) {
        return new WorldPoint(0.37, 64.61, -metres);
    }

    /** Thirty degrees off the bow: inside the search array's 240 degree cone, outside the fire-control's 20. */
    private static WorldPoint offTheBow(double metres) {
        return new WorldPoint(metres * Math.sin(Math.toRadians(30)), 64.61, -metres * Math.cos(Math.toRadians(30)));
    }

    private static SweepFixtures.World world(WorldPoint target, boolean search, boolean fireControl, boolean survey) {
        SweepFixtures.World fixture = new SweepFixtures.World();
        if (search) {
            SweepFixtures.searchArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
        }
        if (survey) {
            SweepFixtures.surveyArray(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorMode.ACTIVE);
        }
        if (fireControl) {
            fireControlArray(fixture);
        }
        fixture.world.at(SweepFixtures.OBSERVER_SHIP, ORIGIN);
        fixture.world.present(SweepFixtures.candidate(SweepFixtures.TARGET_SHIP, target, EmissionProfile.SILENT));
        return fixture;
    }

    static ComponentRecord fireControlArray(SweepFixtures.World fixture) {
        return SweepFixtures.install(fixture.registry, SweepFixtures.OBSERVER_SHIP, SensorTypes.FIRE_CONTROL_ARRAY,
                new BlockCell(0, 0, 3), new ModelVector(0, 0, -1), new ComponentHealth(100, 100),
                Optional.of(new SensorExtension(SensorTypes.FIRE_CONTROL_ARRAY, SensorMode.ACTIVE)));
    }

    private static ObserverContext seat(SweepFixtures.World fixture) {
        ObserverContext context = SweepFixtures.observer(1L, SweepFixtures.OBSERVER_SHIP, SweepFixtures.tactical());
        fixture.ledger.register(context);
        return context;
    }

    private static ContactRecord contact(SweepFixtures.World fixture, ObserverContext observer) {
        return fixture.ledger.knowledgeOf(observer.id()).orElseThrow().of(SweepFixtures.TARGET_SHIP).orElseThrow();
    }

    private static double sigmaAfter(SweepFixtures.World fixture, int ticks) {
        ObserverContext seat = seat(fixture);
        fixture.run(10L, ticks);
        ContactRecord record = contact(fixture, seat);
        assertEquals(ScanTier.BETTER, record.tier());
        return record.estimate().positionSigmaMetres();
    }

    @Test
    @DisplayName("fitted beside a search array, it narrows the estimate of a contact in its cone to a quarter")
    void itNarrowsTheEstimate() {
        double searchOnly = sigmaAfter(world(ahead(300.0), true, false, false), 120);
        double withFireControl = sigmaAfter(world(ahead(300.0), true, true, false), 120);
        assertTrue(withFireControl <= searchOnly * 0.3,
                "search alone " + searchOnly + " m, with fire control " + withFireControl + " m");
    }

    @Test
    @DisplayName("and the believed position is reduced on that tighter grid, so it lies nearer the truth")
    void theBelievedPositionIsNearerTheTruth() {
        SweepFixtures.World fixture = world(ahead(300.0), true, true, false);
        ObserverContext seat = seat(fixture);
        fixture.run(10L, 120);
        ContactRecord record = contact(fixture, seat);
        double error = record.estimate().position().distanceTo(ahead(300.0));
        assertTrue(error <= record.estimate().positionSigmaMetres(),
                "the estimate " + record.estimate().position() + " is " + error + " m from the truth");
    }

    @Test
    @DisplayName("a contact outside its narrow cone keeps the search array's estimate")
    void outsideItsConeItAddsNothing() {
        double searchOnly = sigmaAfter(world(offTheBow(300.0), true, false, false), 120);
        double withFireControl = sigmaAfter(world(offTheBow(300.0), true, true, false), 120);
        assertEquals(searchOnly, withFireControl, 1.0e-9);
    }

    @Test
    @DisplayName("alone, it holds a contact at a classification however long it looks, and never analyses it")
    void itNeverAnalyses() {
        SweepFixtures.World fixture = world(ahead(200.0), false, true, false);
        ObserverContext seat = seat(fixture);
        fixture.run(10L, 800);
        assertEquals(ScanTier.BETTER, contact(fixture, seat).tier());
    }

    @Test
    @DisplayName("an unpowered fire-control array narrows nothing")
    void unpoweredItNarrowsNothing() {
        SweepFixtures.World fixture = world(ahead(300.0), true, true, false);
        ComponentRecord array = fixture.registry.byCapability(SweepFixtures.OBSERVER_SHIP, SensorTypes.SENSOR_ARRAY)
                .stream().filter(record -> record.typeId().equals(SensorTypes.FIRE_CONTROL_ARRAY))
                .findFirst().orElseThrow();
        fixture.power.shed(array.key());
        double searchOnly = sigmaAfter(world(ahead(300.0), true, false, false), 120);
        assertEquals(searchOnly, sigmaAfter(fixture, 120), 1.0e-9);
    }

    @Test
    @DisplayName("an analysis is kept at DEEP, and the fire-control array still tightens its estimate")
    void anAnalysisKeepsItsDepthAndGetsTheTighterEstimate() {
        SweepFixtures.World surveyOnly = world(ahead(200.0), false, false, true);
        ObserverContext surveySeat = seat(surveyOnly);
        surveyOnly.run(10L, 600);
        ContactRecord analysed = contact(surveyOnly, surveySeat);
        assertEquals(ScanTier.DEEP, analysed.tier());

        SweepFixtures.World fixture = world(ahead(200.0), false, true, true);
        ObserverContext seat = seat(fixture);
        fixture.run(10L, 600);
        ContactRecord record = contact(fixture, seat);
        assertEquals(ScanTier.DEEP, record.tier(), "a shallower look must not take the analysis away");
        assertTrue(record.estimate().positionSigmaMetres() < analysed.estimate().positionSigmaMetres() * 0.6,
                "survey alone " + analysed.estimate().positionSigmaMetres() + " m, with fire control "
                        + record.estimate().positionSigmaMetres() + " m");
        DisclosedValue.Vector plotted = (DisclosedValue.Vector) record.believed().stream()
                .filter(field -> field.field() == KnowledgeField.ESTIMATED_POSITION)
                .findFirst().orElseThrow().value();
        WorldPoint believed = record.estimate().position();
        assertEquals(Math.rint(believed.x() * 100.0), plotted.x(), 1.0,
                "the plotted position must be the estimate the record holds, not the older one");
        assertEquals(Math.rint(believed.z() * 100.0), plotted.z(), 1.0);
    }

    @Test
    @DisplayName("while a decoy holds the pair, the fire-control array's look does not put the truth back")
    void aDecoyIsNotUndoneByTheFireControlArray() {
        SweepFixtures.World fixture = world(ahead(200.0), false, true, true);
        ObserverContext seat = seat(fixture);
        fixture.run(10L, 600);
        assertEquals(ScanTier.DEEP, contact(fixture, seat).tier());
        ContactEstimate decoy = new ContactEstimate(new WorldPoint(500.0, 64.0, -900.0), WorldVector.ZERO,
                40.0, 10.0, 20.0);
        fixture.spoof.apply(new SpoofEffect(SweepFixtures.OBSERVER_SHIP, SweepFixtures.TARGET_SHIP, ScanTier.DEEP,
                Optional.of(decoy), new Confidence(1000), Set.of(), new TickStamp(100_000L)));
        fixture.run(610L, 200);
        assertEquals(decoy.position(), contact(fixture, seat).estimate().position());
    }
}
