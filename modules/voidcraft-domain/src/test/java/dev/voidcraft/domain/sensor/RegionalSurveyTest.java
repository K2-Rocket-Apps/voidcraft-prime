package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorCapability;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class RegionalSurveyTest {

    private static final ShipKey OWN = SweepFixtures.OBSERVER_SHIP;
    private static final ShipKey TARGET = SweepFixtures.TARGET_SHIP;
    private final SweepFixtures.World fixture = new SweepFixtures.World();
    private final ObserverContext science = SweepFixtures.observer(2L, OWN, SweepFixtures.science());

    private List<SubsystemIdentity> scan(double observerHalfLength) {
        SweepFixtures.surveyArray(fixture.registry, OWN, SensorMode.ACTIVE);
        SweepFixtures.equipTarget(fixture.registry, TARGET);
        fixture.world.at(OWN, new WorldPoint(0, 64, 0));
        WorldPoint there = new WorldPoint(0, 64, -200);
        fixture.world.at(TARGET, there);
        fixture.world.present(SweepFixtures.candidate(TARGET, there, EmissionProfile.SILENT));
        fixture.shields.put(OWN, shield(OWN, observerHalfLength));
        fixture.shields.put(TARGET, shield(TARGET, 12));
        fixture.ledger.register(science);
        fixture.run(10L, 400);
        return fixture.discovered.discoveryOf(science.id(), TARGET).orElseThrow().subsystems();
    }

    private static ShieldBankSnapshot shield(ShipKey ship, double length) {
        ShieldFieldGeometry g = SweepFixtures.geometry();
        ShieldFieldGeometry box = new ShieldFieldGeometry(ModelPoint.ORIGIN,
                new ModelVector(3, Math.min(4, length), length),
                g.surfaceEpsilonMetres(), g.maxNormalizedDistance(), g.interiorPolicy(), g.outsidePolicy(),
                g.tieOrder());
        return new ShieldBankSnapshot(ship, 1L, box, SweepFixtures.shields(ship).regions());
    }

    @Test
    void focusReportsExposedAndHiddenRegionsOnlyToTheRequestingSeat() {
        scan(3);
        assertTrue(fixture.sweep.setScanFocus(science.id(), TARGET, Optional.of(HullArea.BOW_LOWER)));
        fixture.run(410L, 60);
        assertEquals(dev.voidcraft.model.sensor.ScanFocusReadout.Phase.OUT_OF_VIEW,
                fixture.sweep.scanFocus(science.id(), OWN).orElseThrow().phase());
        assertTrue(fixture.sweep.setScanFocus(science.id(), TARGET, Optional.of(HullArea.STERN_UPPER)));
        fixture.run(470L, 60);
        assertEquals(dev.voidcraft.model.sensor.ScanFocusReadout.Phase.SURVEYING,
                fixture.sweep.scanFocus(science.id(), OWN).orElseThrow().phase());
    }

    @Test
    void focusedAnalysisPaysItsOwnHoldTimeAndLeavesTheOthersAgeAlone() {
        scan(3);
        var old = fixture.discovered.regionsOf(science.id(), TARGET).get(HullArea.STERN_UPPER);
        assertTrue(fixture.sweep.setScanFocus(science.id(), TARGET, Optional.of(HullArea.STERN_LOWER)));
        fixture.run(410L, 45);
        assertEquals(1, fixture.discovered.regionsOf(science.id(), TARGET).size(),
                "the original region's hold cannot buy a fresh one");
        fixture.run(455L, 300);
        var both = fixture.discovered.regionsOf(science.id(), TARGET);
        assertEquals(old, both.get(HullArea.STERN_UPPER));
        assertTrue(both.get(HullArea.STERN_LOWER).discoveredAt().tick() >= 410L + 240L);
        assertTrue(both.get(HullArea.STERN_LOWER).subsystems().isEmpty());
        assertTrue(fixture.discovered.resolve(science.id(), TARGET, 0).isEmpty());
        fixture.ledger.unregister(science.id());
        fixture.sweep.tick(new TickStamp(756L));
        assertTrue(fixture.discovered.regionsOf(science.id(), TARGET).isEmpty());
    }

    @Test
    void rotatedOffCentreHullUsesItsOwnAxesAndRejectsTheHiddenFace() {
        SurveyRegion.Partition box = new SurveyRegion.Partition(new ModelPoint(-20, 70, 1000),
                new ModelVector(60, 8, 10));
        assertEquals(HullArea.BOW_UPPER, box.containing(new BlockCell(-50, 73, 1002)));
        assertEquals(HullArea.MIDSHIPS_LOWER, box.containing(new BlockCell(-20, 68, 1002)));
        ShipFrame frame = new ShipFrame(SweepFixtures.frameAt(WorldPoint.ORIGIN).dimension(),
                new ModelPoint(-10, 70, 1000), new WorldPoint(0, 64, -200),
                Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2), 1.0);
        WorldPoint eye = new WorldPoint(0, 65, 0);
        WorldVector facing = new WorldVector(0, 0, -1);
        SensorCapability capability = new SensorCapability(1000, 30, ScanTier.DEEP, 20, 1, 240);
        assertEquals(HullArea.BOW_UPPER, SurveyRegion.select(box, frame, eye, facing, capability,
                Optional.empty()).orElseThrow().area());
        assertTrue(SurveyRegion.select(box, frame, eye, facing, capability,
                Optional.of(HullArea.STERN_UPPER)).isEmpty());
        assertTrue(SurveyRegion.select(box, frame, eye, facing.scaled(-1), capability, Optional.empty()).isEmpty());
    }

    @Test
    void threeTimesTheObserversSizeStillGetsAWholeAnalysis() {
        assertEquals(5, scan(4).size());
    }

    @Test
    void aboveThreeTimesOnlyTheNearSternIsAnalysed() {
        assertEquals(List.of(SubsystemClass.PROPULSION),
                scan(3.99).stream().map(SubsystemIdentity::subsystemClass).toList());
    }
}
