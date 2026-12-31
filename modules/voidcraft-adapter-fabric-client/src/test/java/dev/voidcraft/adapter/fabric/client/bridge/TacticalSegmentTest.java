package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.tactical.TargetPageModel.Shield.Presence;
import dev.voidcraft.client.tactical.holo.BoxMesh;
import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.contract.sensor.ScanProgressProjection;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.station.CommandDomain;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TacticalSegmentTest {
    @Test
    void targetFlashFallsLinearlyToZeroInFourTenthsOfASecond() {
        assertEquals(0, TacticalImpacts.flash(-.001));
        assertEquals(.9, TacticalImpacts.flash(0), 1e-9);
        assertEquals(.45, TacticalImpacts.flash(.2), 1e-9);
        assertEquals(0, TacticalImpacts.flash(.4));
        assertEquals(0, TacticalImpacts.flash(3));
    }

    @Test
    void aLargeVolleyKeepsTheLastFortyBurstsAndExpiresThemWithoutAnotherHealthReport() {
        var hits = new TacticalImpacts();
        var cell = new DisclosedValue.Vector(4, 3, 2, 1);
        var kind = SubsystemClass.WEAPON;
        for (int i = 0; i <= 48; i++) {
            hits.observe(List.of(new TargetDesk.Part(0, kind, 100 - i, cell)), 100 + i, null);
        }
        assertEquals(40, hits.count());
        assertEquals(109, hits.burst(0).at());
        assertEquals(148, hits.burst(39).at());
        hits.observe(List.of(new TargetDesk.Part(0, kind, 52, cell)), 2349, null);
        assertEquals(0, hits.count());
    }

    @Test
    void consecutiveImpactsKeepTheirOwnBearingAndLifetimeUntilTheCellIsWithdrawn() {
        var hits = new TacticalImpacts();
        var cell = new DisclosedValue.Vector(4, 3, 2, 1);
        var kind = SubsystemClass.WEAPON;
        var bow = new ModelVector(0, 0, 1);
        var port = new ModelVector(1, 0, 0);
        hits.observe(List.of(new TargetDesk.Part(0, kind, 100, cell)), 100, null);
        hits.observe(List.of(new TargetDesk.Part(0, kind, 70, cell)), 150, bow);
        hits.observe(List.of(new TargetDesk.Part(0, kind, 0, cell)), 230, port);
        assertEquals(2, hits.count());
        assertEquals(bow, hits.burst(0).face());
        assertFalse(hits.burst(0).dead());
        assertEquals(port, hits.burst(1).face());
        assertTrue(hits.burst(1).dead());
        assertTrue(hits.hot(0, 369));
        assertFalse(hits.hot(0, 370));
        hits.observe(List.of(new TargetDesk.Part(0, kind, 0, cell)), 2351, null);
        assertEquals(1, hits.count());
        assertEquals(port, hits.burst(0).face());
        hits.observe(List.of(), 2352, null);
        assertEquals(0, hits.count());
        assertFalse(hits.recent(0, 2352, 3000));
    }

    @Test
    void repairsAndChangesOfIdentityCannotCreateOrRetainCinders() {
        var hits = new TacticalImpacts();
        var first = new DisclosedValue.Vector(1, 2, 3, 1);
        var second = new DisclosedValue.Vector(1, 2, 4, 1);
        var kind = SubsystemClass.POWER_PLANT;
        hits.observe(List.of(new TargetDesk.Part(0, kind, 85, first)), 100, null);
        hits.observe(List.of(new TargetDesk.Part(0, kind, 75, second)), 110, null);
        assertEquals(0, hits.count());
        hits.observe(List.of(new TargetDesk.Part(0, kind, 55, second)), 120, null);
        assertEquals(1, hits.count());
        hits.observe(List.of(new TargetDesk.Part(0, kind, 80, second)), 130, null);
        assertEquals(0, hits.count());
        hits.observe(List.of(new TargetDesk.Part(0, kind, -1, second)), 140, null);
        hits.observe(List.of(new TargetDesk.Part(0, kind, 40, second)), 150, null);
        assertEquals(0, hits.count());
    }

    @Test
    void incomingRingFitsThePickedShellAndDropsItWhenTheReportExpires() {
        var token = new ContactToken(5);
        var shell = new HullSilhouetteProjection(token, 12, 6, 32, java.util.BitSet.valueOf(new long[] {1}));
        var current = List.of(new ContactProjection(token, ContactState.TRACKED, ScanTier.DEEP, Confidence.FULL,
                35, Provenance.OWN_SENSORS, Set.of(CommandDomain.WEAPONS), List.of()));
        var ring = BridgeTable.previewRing(5, shell, current, 5);
        assertEquals((12 * .62 + 32 * .05) * 1.95 / 32, ring.rx(), 1e-9);
        assertEquals(.62 * 1.95, ring.rz(), 1e-9);
        assertEquals(-3 * 1.95 / 32, ring.height(0), 1e-9);
        assertEquals(3 * 1.95 / 32, ring.height(.9), 1e-9);
        assertTrue(BridgeTable.previewRing(5, shell, current, 6) == null);
        assertTrue(BridgeTable.previewRing(5, shell, List.of(), 0) == null);
        assertTrue(BridgeTable.previewRing(0, shell, current, 0) == null);
        assertTrue(BridgeTable.previewRing(2, shell, current, 0) == null);
        assertTrue(BridgeTable.previewRing(5, null, current, 0) == null);
    }

    @Test
    void scanSheetFollowsLiveSeatProgressAndStopsAtTheTierLimit() {
        var token = new ContactToken(5);
        var other = new ContactToken(6);
        var report = new ContactProjection(token, ContactState.TRACKED, ScanTier.BETTER, Confidence.FULL,
                35, Provenance.OWN_SENSORS, Set.of(CommandDomain.WEAPONS), List.of());
        var first = new ScanProgressProjection(other, ScanTier.BETTER, ScanTier.DEEP, 880, 1, 5);
        var second = new ScanProgressProjection(token, ScanTier.BETTER, ScanTier.DEEP, 370, 1, 5);
        var full = new ScanProgressProjection(token, ScanTier.BETTER, ScanTier.BETTER, 1000, 1, 5);
        var old = new ScanProgressProjection(token, ScanTier.BASIC, ScanTier.DEEP, 730, 1, 5);
        var progress = List.of(first, second);
        assertEquals(-.37, TacticalReveal.scanPlane(5, report, progress, 5), 1e-9);
        assertTrue(Double.isNaN(TacticalReveal.scanPlane(6, report, progress, 5)));
        assertTrue(Double.isNaN(TacticalReveal.scanPlane(5, report, progress, 6)));
        assertTrue(Double.isNaN(TacticalReveal.scanPlane(5, report, List.of(first), 0)));
        assertTrue(Double.isNaN(TacticalReveal.scanPlane(5, report, List.of(full), 0)));
        assertTrue(Double.isNaN(TacticalReveal.scanPlane(5, report, List.of(old), 0)));
        assertTrue(Double.isNaN(TacticalReveal.scanPlane(5, report, List.of(), 0)));
        assertTrue(Double.isNaN(TacticalReveal.scanPlane(5, null, progress, 0)));
        var basic = new ContactProjection(token, ContactState.TRACKED, ScanTier.BASIC, Confidence.FULL,
                0, Provenance.OWN_SENSORS, Set.of(CommandDomain.WEAPONS), List.of());
        assertEquals(.27, TacticalReveal.scanPlane(5, basic, List.of(old), 0), 1e-9);
        var deep = new ContactProjection(token, ContactState.TRACKED, ScanTier.DEEP, Confidence.FULL,
                0, Provenance.OWN_SENSORS, Set.of(CommandDomain.WEAPONS), List.of());
        var done = new ScanProgressProjection(token, ScanTier.DEEP, ScanTier.DEEP, 1000, 1, 5);
        assertTrue(Double.isNaN(TacticalReveal.scanPlane(5, deep, List.of(done), 0)));
    }

    @Test
    void deepRevealCrossesOnlyNewlyDisclosedThirdsAndNeverLoops() {
        var light = new TacticalReveal.Discovery();
        light.observe(5, 3, 100);
        assertTrue(Double.isNaN(light.position(200)));
        light.observe(5, 3 | 4 | 16 | 32, 300);
        assertEquals(1, light.position(300), 1e-8);
        assertEquals(.66, light.position(800), 1e-8);
        light.observe(5, 3 | 4 | 16 | 32, 810);
        assertEquals(.32, light.position(1300), 1e-8);
        assertTrue(Double.isNaN(light.position(2300)));
        light.observe(5, 3 | 4 | 16 | 32, 2400);
        assertTrue(Double.isNaN(light.position(2400)));
    }

    @Test
    void aSecondBatchDoesNotRestartTheCurrentThird() {
        var light = new TacticalReveal.Discovery();
        light.observe(5, 0, 0);
        light.observe(5, 4, 100);
        light.observe(5, 4 | 32, 450);
        assertEquals(-.0066666667, light.position(600), 1e-8);
        assertEquals(.9866666667, light.position(1100), 1e-8);
        assertTrue(Double.isNaN(light.position(2100)));
    }

    @Test
    void deepRevealCancelsOnWithdrawalOrTargetChange() {
        var light = new TacticalReveal.Discovery();
        light.observe(5, 0, 100);
        light.observe(5, 1, 120);
        assertEquals(-1. / 3, light.position(120), 1e-8);
        light.observe(5, 0, 140);
        assertTrue(Double.isNaN(light.position(140)));
        light.observe(5, 2, 160);
        light.observe(6, 2, 180);
        assertTrue(Double.isNaN(light.position(180)));
        light.observe(6, 6, 200);
        assertEquals(1. / 3, light.position(200), 1e-8);
        light.clear();
        assertTrue(Double.isNaN(light.position(220)));
        light.observe(6, 6, 240);
        assertTrue(Double.isNaN(light.position(240)));
    }

    @Test
    void aConfirmedLoweringFadesButUnknownShieldsAndNewTargetsDoNotCarryAfterglow() {
        assertEquals(.3, BridgeTable.targetGlow(Presence.RAISED, false, 0, .1, true), 1e-9);
        assertEquals(.1, BridgeTable.targetGlow(Presence.RAISED, true, 0, .1, true), 1e-9);
        assertEquals(.3 * Math.exp(-.5),
                BridgeTable.targetGlow(Presence.NONE_DETECTED, false, .3, .1, false), 1e-9);
        assertEquals(0, BridgeTable.targetGlow(Presence.NONE_DETECTED, false, .3, .1, true));
        assertEquals(0, BridgeTable.targetGlow(Presence.UNKNOWN, false, .3, .1, false));
    }

    @Test
    void fittedShellUsesTheSameCellPaddingAtBothScanResolutions() {
        for (int size : new int[] {16, 32}) {
            var mesh = BoxMesh.closeUp(6, 2, size, (x, y, z) -> true);
            var surface = new TacticalSurface(mesh, null);
            double rx = 3 + 1.5, ry = size * .16 + 1.5, rz = size * .5 + 1.5;
            double far = Math.sqrt(Math.pow(2.5 / rx, 2) + Math.pow(.5 / ry, 2) + Math.pow((size * .5 - .5) / rz, 2));
            double factor = (Math.max(.9, far) * 1.06 + .02) * 2 / size;
            assertEquals(rx * factor, surface.radius[0], 1e-6);
            assertEquals(ry * factor, surface.radius[1], 1e-6);
            assertEquals(rz * factor, surface.radius[2], 1e-6);
        }
    }

    @Test
    void tallHullsLiftOffTheTableWithoutChangingTheEntranceScale() {
        var ring = BridgeTable.RiseRing.of(.5, 1, .8);
        double lift = BridgeTable.lift(false, ring.halfHeight(), 0, false);
        assertEquals(.16, lift + .62 - BridgeTable.hullScale(false), 1e-9);
        assertEquals(.18, BridgeTable.lift(true, 1, 0, false) + .62 - BridgeTable.hullScale(true), 1e-9);
        assertEquals(.975, BridgeTable.hullScale(false), 1e-9);
        assertEquals(.95, BridgeTable.hullScale(true), 1e-9);
        assertEquals(-.06, BridgeTable.lift(false, .1, 0, false), 1e-9);
        assertEquals(-.11, BridgeTable.lift(false, .1, 0, true), 1e-9);
    }

    @Test
    void shieldPathNeedsTheObservedFaceAndOnlyOpensOnZeroCharge() {
        assertTrue(BridgeTable.shieldPath(-1, 0, 1, false) == null);
        assertTrue(BridgeTable.shieldPath(6, 0, 1, false) == null);
        assertTrue(BridgeTable.shieldPath(0, -.001, 1, false) == null);
        var blocked = BridgeTable.shieldPath(1, .001, Math.PI / 4, false);
        assertFalse(blocked.open());
        assertEquals(.4, blocked.pulse(), 1e-9);
        assertEquals(1, BridgeTable.shieldPath(1, 1, Math.PI / 4, true).pulse());
        var open = BridgeTable.shieldPath(4, 0, .5, false);
        assertTrue(open.open());
        assertEquals(1, open.axis().y());
        assertEquals(1, open.pulse());
        assertEquals(.4, open.travel(), 1e-9);
        assertEquals(0, BridgeTable.shieldPath(4, 0, .5, true).travel());
    }

    @Test
    void shieldApproachHasSixDashesOrTwelveContiguousSteps() {
        var blocked = BridgeTable.shieldPath(0, 1, 0, false);
        var open = BridgeTable.shieldPath(0, 0, 0, false);
        assertEquals(1.15 * 1.95, blocked.radius(0), 1e-9);
        assertEquals(.62 * 1.95, blocked.radius(1), 1e-9);
        for (int i = 0; i < 12; i++) {
            assertEquals(i % 2 == 0, blocked.lit(i));
            assertTrue(open.lit(i));
        }
    }

    @Test
    void disabledHullPitchesAndRollsAroundItsOwnCentreWhileTheDeskRemainsLevel() {
        var desk = HoloCam.orbit(3, 4, 800, 410, 2.35, .36, 3.7, .08, -.14, .04, 1.2);
        double roll = .34, pitch = roll * .35;
        var tilted = desk.inHull(pitch, roll);
        double[] expected = new double[4], actual = new double[4];
        for (double x : new double[] {-.52, 0, .48}) {
            double y = .12, z = -.78;
            double tx = x * Math.cos(roll) - y * Math.sin(roll);
            double level = x * Math.sin(roll) + y * Math.cos(roll);
            double ty = level * Math.cos(pitch) + z * Math.sin(pitch);
            double tz = z * Math.cos(pitch) - level * Math.sin(pitch);
            assertTrue(desk.project(tx, ty, tz, expected));
            assertTrue(tilted.project(x, y, z, actual));
            for (int i = 0; i < 4; i++) {
                assertEquals(expected[i], actual[i], 1e-9);
            }
        }
        tilted.toCamera(tilted.eyeX(), tilted.eyeY(), tilted.eyeZ(), actual);
        for (int i = 0; i < 3; i++) {
            assertEquals(0, actual[i], 1e-9);
        }
    }

    @Test
    void onlyAConfirmedDisableCanStartTheListAndRepairOrReducedMotionClearsIt() {
        assertEquals(.0119, BridgeTable.listStep(0, .1, true, false), 1e-9);
        assertEquals(.0119, BridgeTable.listStep(0, 2, true, false), 1e-9);
        assertEquals(.34, BridgeTable.listStep(.34, .03, true, false), 1e-9);
        assertEquals(0, BridgeTable.listStep(.24, .1, false, false));
        assertEquals(0, BridgeTable.listStep(.24, .1, true, true));
    }

    @Test
    void shaderAndDeskShareTheFirstFrameAndCappedStepsAcrossLongPauses() {
        var clock = new BridgeGlass.KeyMotion();
        assertEquals(0, clock.begin(874_000));
        assertEquals(16, clock.begin(874_016));
        assertEquals(116, clock.begin(1_001_000));
        assertEquals(116, clock.begin(1_001_000));
        assertEquals(0, new BridgeGlass.KeyMotion().begin(1_001_000));
    }

    @Test
    void contactHeaderTypesAtThirtyMillisecondsPerCharacterUnlessMotionIsReduced() {
        String name = "#1 HOSTILE";
        assertEquals("", BridgeTactical.contactTitle(name, 29, false));
        assertEquals("#", BridgeTactical.contactTitle(name, 30, false));
        assertEquals("#1", BridgeTactical.contactTitle(name, 60, false));
        assertEquals(name, BridgeTactical.contactTitle(name, 600, false));
        assertEquals(name, BridgeTactical.contactTitle(name, 0, true));
        assertEquals(name, BridgeTactical.contactTitle(name, -1, false));
    }

    @Test
    void reactorCountUsesTheSameZeroReadingAsTheSeatAndNeverTheSimulatorCutoff() {
        var rows = java.util.stream.LongStream.of(0, 1, 44, 45, 46, 800)
                .mapToObj(hp -> new TargetDesk.Part(0, SubsystemClass.POWER_PLANT, hp,
                        new DisclosedValue.Vector(11, 20, 15, 1)))
                .toList();
        assertEquals(new TacticalContactSheet.Plants(5, 6, true), TacticalContactSheet.Plants.read(rows));
    }

    @Test
    void infoRegionsRequireAMatchingCellAndNeverRememberWithdrawnReports() {
        var marker = new HullSilhouetteProjection.Marker(11, 20, 15, -.77f, .2f, .29f);
        var hull = new HullSilhouetteProjection(new ContactToken(4), 16, 5, 8, new java.util.BitSet(),
                java.util.List.of(marker));
        var observed = new TargetDesk.Part(0, SubsystemClass.POWER_PLANT, 70,
                new DisclosedValue.Vector(11, 20, 15, 1));
        var another = new TargetDesk.Part(0, SubsystemClass.POWER_PLANT, -1,
                new DisclosedValue.Vector(11, 20, 19, 1));
        assertEquals(2, TacticalContactSheet.regions(hull, java.util.List.of(observed)));
        var square = new HullSilhouetteProjection(new ContactToken(4), 16, 5, 16, new java.util.BitSet(),
                List.of(marker));
        assertEquals(2, TacticalContactSheet.regions(square, List.of(observed)));
        assertEquals(2, TacticalContactSheet.area(-1. / 3, -.1));
        assertEquals(4, TacticalContactSheet.area(1. / 3, -.1));
        assertEquals(0, TacticalContactSheet.regions(hull, java.util.List.of(another)));
        assertEquals(0, TacticalContactSheet.regions(null, java.util.List.of(observed)));
        assertEquals(0, TacticalContactSheet.regions(hull, java.util.List.of()));
        assertFalse(TacticalContactSheet.Plants.read(java.util.List.of(observed, another)).known());
    }

    @Test
    void infoSheetUsesOnlyTheCurrentContactsDisclosedMarkerAreas() {
        var seen = new TacticalContactSheet();
        seen.open(14, 1000);
        assertTrue(seen.visible(14, true));
        assertEquals(.875, seen.arrival(1120, false), 1e-9);
        assertEquals(1, seen.arrival(1000, true));
        assertFalse(seen.visible(15, true));
        assertFalse(seen.visible(14, true));
        seen.open(14, 1400);
        assertFalse(seen.visible(14, false));
        assertFalse(seen.visible(14, true));
        assertEquals(0, TacticalContactSheet.area(-.7, -.2));
        assertEquals(3, TacticalContactSheet.area(0, .1));
        assertEquals(5, TacticalContactSheet.area(.95, .4));
        assertFalse(TacticalContactSheet.moved(1, 1, .36, 0));
        assertTrue(TacticalContactSheet.moved(1, .61, .36, 0));
        assertTrue(TacticalContactSheet.moved(1.2, 1, .36, 0));
    }

    @Test
    void readoutStartsBeforeTheContactCardAndKeepsItsOffsetOnHandoff() {
        var motion = new BridgeTactical.AssessmentMotion();
        assertEquals(0, motion.step(.10, 64, .02, false));
        assertEquals(0, motion.height);
        assertEquals(0, motion.step(.15, 64, .05, false));
        double open = motion.step(.20, 64, .05, false);
        assertEquals(64 * (1 - Math.exp(-.6)), motion.height, 1e-9);
        assertEquals(motion.height * (1 - Math.pow(6. / 7, 3)), open, 1e-9);
        motion.step(1, 64, 1, false);
        double offset = motion.height;
        assertEquals(0, motion.step(.09, 53, .09, false));
        assertEquals(offset, motion.height);
        assertEquals(53 + (offset - 53) * Math.exp(-1.2), motion.step(.5, 53, .1, false), 1e-9);
        assertEquals(163, motion.step(0, 163, 0, true));
    }

    @Test
    void assessmentOpensOnlyTheRowsTheScanCanShow() {
        assertEquals(53, BridgeTactical.assessmentHeight(false, false));
        assertEquals(53, BridgeTactical.assessmentHeight(false, true));
        assertEquals(64, BridgeTactical.assessmentHeight(true, false));
        assertEquals(163, BridgeTactical.assessmentHeight(true, true));
    }

    @Test
    void assessmentMetersStartAtTheReadingAndForgetWithdrawnValues() {
        assertEquals(.8, BridgeTactical.meterStep(-1, .8, .02, 8, false));
        assertEquals(.2 + .6 * Math.exp(-.16), BridgeTactical.meterStep(.8, .2, .02, 8, false), 1e-9);
        assertEquals(.2 + .6 * Math.exp(-.12), BridgeTactical.meterStep(.8, .2, .02, 6, false), 1e-9);
        assertEquals(-1, BridgeTactical.meterStep(.8, -1, .02, 8, false));
        assertEquals(.2, BridgeTactical.meterStep(.8, .2, .02, 8, true));
    }

    @Test
    void assessmentLampOnlyPulsesOnAConfirmedActiveEmitter() {
        assertEquals(0, BridgeTactical.polarLamp(-1, 0, false));
        assertEquals(0, BridgeTactical.polarLamp(0, 0, false));
        assertEquals(.75, BridgeTactical.polarLamp(1, 0, false));
        assertEquals(1, BridgeTactical.polarLamp(1, Math.PI / 6, false));
        assertEquals(.5, BridgeTactical.polarLamp(1, Math.PI / 2, false));
        assertEquals(.75, BridgeTactical.polarLamp(1, Math.PI / 2, true));
    }

    @Test
    void gunDeckLightsAllEightFamiliesWhenNoLayerOverridesThem() {
        var examples = java.util.List.of("phaser_array_light", "shield_emitter", "main_engine",
                "reactor_core_capital", "hull_camera", "lift_engine", "decoy_launcher", "computer_core");
        for (int i = 0; i < examples.size(); i++) {
            assertEquals(i + 1, TacticalOwnBlocks.slot("voidcraft", examples.get(i)));
            assertEquals(0, TacticalOwnBlocks.slot("other", examples.get(i)));
            assertEquals(.9, TacticalSurface.ownEmission(i, 0), 1e-9);
            assertEquals(i == 1 ? 1 : 0, TacticalSurface.ownEmission(i, 1), 1e-9);
            assertEquals(i == 1 ? .36 : 0, TacticalSurface.ownEmission(i, .36), 1e-9);
        }
        assertEquals(0, TacticalOwnBlocks.slot("voidcraft", "hull_slope"));
        assertEquals(0, TacticalOwnBlocks.slot("voidcraft", "power_conduit"));
        assertEquals(0, TacticalOwnBlocks.slot("voidcraft", "launcher_magazine"));
    }

    @Test
    void ownHullUsesTheBridgeMaterialPaletteAndWeightedLight() {
        assertEquals(0x636a73, TacticalPigment.rgb("voidcraft", "hull_slope"));
        assertEquals(0x1c2026, TacticalPigment.rgb("voidcraft", "hull_marking"));
        assertEquals(0xfff1cf, TacticalPigment.rgb("voidcraft", "light_strip"));
        assertEquals(0x080a0f, TacticalPigment.rgb("minecraft", "black_concrete"));
        assertEquals(0x8a8a8a, TacticalPigment.rgb("other", "light_strip"));
        assertEquals(.8, TacticalPigment.light(0), 1e-9);
        assertEquals(1.2, TacticalPigment.light(0xffffff), 1e-9);
        assertEquals(1.02, TacticalPigment.light(0x00ff00), 1e-9);
    }

    @Test
    void passiveDefencesAndFlakBelongToThePinkLayerOnly() {
        for (var path : java.util.List.of("decoy_launcher", "flak_cannon_light", "jammer_array",
                "pointdefense_mount", "hull_field_emitter", "transporter_inhibitor_strategic")) {
            assertTrue(TacticalOwnBlocks.defense("voidcraft", path));
            assertFalse(TacticalOwnBlocks.shield("voidcraft", path));
            assertFalse(TacticalOwnBlocks.defense("other", path));
        }
        assertTrue(TacticalOwnBlocks.shield("voidcraft", "shield_emitter_light"));
        assertFalse(TacticalOwnBlocks.shield("other", "shield_emitter"));
        assertFalse(TacticalOwnBlocks.shield("voidcraft", "cloaking_device"));
        assertFalse(TacticalOwnBlocks.defense("voidcraft", "beam_mount"));
    }

    @Test
    void outlineStrengthFollowsGlassOnlyOnTargetsAndFadesWhenDisabled() {
        assertEquals(.7, TacticalFolds.opacity(true, .72, 0), 1e-9);
        assertEquals(.7, TacticalFolds.opacity(false, 0, 0), 1e-9);
        assertEquals(.49, TacticalFolds.opacity(false, 1, 0), 1e-9);
        assertEquals(.49 * .685, TacticalFolds.opacity(false, 1, .45), 1e-9);
    }

    @Test
    void tableShowsOnlyTheDisclosedTargetHullBand() {
        assertEquals(-1f, BridgeTable.integrity(false, 16, 16));
        assertEquals(-1f, BridgeTable.integrity(true, 0, 0));
        assertEquals(-1f, BridgeTable.integrity(true, 0, 16));
        assertEquals(-1f, BridgeTable.integrity(true, 17, 16));
        assertEquals(.625f, BridgeTable.integrity(true, 10, 16));
        assertEquals(1f, BridgeTable.integrity(true, 16, 16));
    }

    @Test
    void tableLightsFollowTheirOwnRiseRatesRegardlessOfFrameCount() {
        for (int i = 0; i < 26; i++) {
            double first = BridgeTable.moteHeight(i, 0);
            double speed = .03 + .05 * BridgeTable.rnd(i * 5 + 4);
            assertEquals(BridgeTable.rnd(i * 5 + 1), first, 1e-9);
            assertEquals((first + speed * 1.75) % 1, BridgeTable.moteHeight(i, 1.75), 1e-9);
            assertEquals(first, BridgeTable.moteHeight(i, 1 / speed), 1e-9);
        }
    }

    @Test
    void infoPausesSpinButTheCutSliderDoesNotCountAsAHandOnTheCamera() {
        var orbit = new BridgeTable.Orbit();
        orbit.reset(1000, false);
        assertEquals(.004, orbit.advance(3100, .04, false, false, false), 1e-9);
        assertEquals(0, orbit.advance(3140, .04, false, false, true));
        assertEquals(.004, orbit.advance(3180, .04, false, false, false), 1e-9);
        assertEquals(.004, orbit.advance(3220, .04, true, true, false), 1e-9);
        assertEquals(0, orbit.advance(3260, .04, true, false, false));
        assertEquals(0, orbit.advance(8260, .04, false, false, false));
        assertEquals(.004, orbit.advance(8300, .04, false, false, false), 1e-9);
    }

    @Test
    void orbitStopsOnInputEvenWhenTheMouseIsReleasedBeforeTheNextFrame() {
        var orbit = new BridgeTable.Orbit();
        orbit.reset(1000, false);
        assertTrue(orbit.entering(2999));
        assertFalse(orbit.idle(3000));
        assertTrue(orbit.idle(3001));
        orbit.touch(3050);
        assertFalse(orbit.entering(3051));
        assertFalse(orbit.idle(8050));
        assertTrue(orbit.idle(8051));
        orbit.reset(9000, false);
        assertTrue(orbit.entering(9000));
        assertFalse(orbit.entering(11100));
        orbit.reset(12000, true);
        assertTrue(orbit.idle(12001));
        assertFalse(orbit.entering(12001));
    }

    @Test
    void orbitPanUsesTheSameGlideAsRotationAndClearsOnAnotherShip() {
        var orbit = new BridgeTable.Orbit();
        orbit.pan(90, -60, .25);
        assertEquals(22.5, orbit.x);
        assertEquals(-15, orbit.y);
        orbit.pan(90, -60, 1);
        assertEquals(90, orbit.x);
        orbit.reset(3000, false);
        assertEquals(0, orbit.x);
        assertEquals(0, orbit.y);
    }

    @Test
    void observerMarkUsesTheDisclosedHorizontalFaceInTheShipCamera() {
        var cam = dev.voidcraft.client.tactical.holo.HoloCam.orbit(0, 0, 400, 300, 0, .35, 4, 0, 0, 0, 1.3);
        var box = new Box(0, 0, 400, 300);
        double[] point = new double[4];
        double[] expected = new double[4];
        for (var side : dev.voidcraft.model.shield.ShieldRegion.values()) {
            boolean shown = BridgeTable.observerSpot(cam, box, side.ordinal(), .8, -.06, 1, point);
            var normal = side.outwardAxis();
            assertEquals(normal.y() == 0, shown);
            if (shown) {
                assertTrue(cam.project(1.55 * normal.x(), -.70, 1.55 * normal.z(), expected));
                assertEquals(expected[0], point[0], 1e-6);
                assertEquals(expected[1], point[1], 1e-6);
            }
        }
        assertFalse(BridgeTable.observerSpot(cam, box, -1, 1, 0, 1, point));
        assertFalse(BridgeTable.observerSpot(cam, box, 6, 1, 0, 1, point));
        assertFalse(BridgeTable.observerSpot(cam, new Box(0, 0, 100, 100), 1, 1, 0, 1, point));
    }

    @Test
    void onlyCompletedOrdersHoldTheShotInsetOpenForFourSeconds() {
        assertEquals(Math.exp(-.9), BridgeTactical.insetStep(1, .1, false, false, -1), 1e-9);
        assertEquals(0, BridgeTactical.insetStep(1, .1, true, false, -1));
        assertEquals(1, BridgeTactical.insetStep(0, .1, true, true, -1));
        assertEquals(1, BridgeTactical.insetStep(1, .1, false, false, 3999));
        assertEquals(Math.exp(-.9), BridgeTactical.insetStep(1, .1, false, false, 4000), 1e-9);
    }

    @Test
    void anUnresolvedSlotCanBridgeOnlyAShortGapOnTheSameDisclosedCell() {
        var cell = new dev.voidcraft.model.sensor.DisclosedValue.Vector(2, 3, 4, 1);
        var parts = java.util.List.of(new TargetDesk.Part(0,
                dev.voidcraft.model.sensor.SubsystemClass.POWER_PLANT, 0, cell));
        assertTrue(TacticalMarks.canBridge(cell, parts, 200, true));
        assertFalse(TacticalMarks.canBridge(cell, parts, 350, true));
        assertFalse(TacticalMarks.canBridge(cell, parts, 200, false));
        assertFalse(TacticalMarks.canBridge(cell, java.util.List.of(), 200, true));
    }

    @Test
    void groupTagsFitInDeskUnitsAndKeepThePartCountAtFullSize() {
        assertEquals("EMITTER", TacticalMarks.tagText("EMITTER", 1));
        assertEquals("GUN X3", TacticalMarks.tagText("GUN", 3));
        String tag = TacticalMarks.tagText("STARBOARD AUXILIARY DEFENSE GUN", 125);
        assertTrue(tag.endsWith("... X125"));
        assertTrue(BridgeGlass.length(tag) <= 86);
    }

    @Test
    void handoffSurvivesAnEmptyDamageFrameButExpiresFromTheLastVisibleSample() {
        var cell = new dev.voidcraft.model.sensor.DisclosedValue.Vector(2, 3, 4, 1);
        var next = new dev.voidcraft.model.sensor.DisclosedValue.Vector(5, 3, 4, 1);
        var type = dev.voidcraft.model.sensor.SubsystemClass.POWER_PLANT;
        var parts = java.util.List.of(new TargetDesk.Part(0, type, 0, cell), new TargetDesk.Part(1, type, 95, next));
        var frame = new TacticalMarks.LockFrame();
        frame.follow(75, 90, 8, 8, .016, false);
        frame.confirm(cell, 1000);
        frame.validate(parts, 1050, true);
        frame.validate(parts, 1100, true);
        frame.confirm(next, 1100);
        frame.follow(200, 20, 8, 8, .016, false);
        assertEquals(75, frame.fromX());
        assertEquals(90, frame.fromY());
        assertEquals(.8, frame.beamAlpha(1100), 1e-9);
        frame.validate(parts, 1275, true);
        frame.confirm(next, 1275);
        assertEquals(.4, frame.beamAlpha(1275), 1e-9);
        assertEquals(0, frame.beamAlpha(1450));
        frame.validate(parts, 1625, true);
        frame.confirm(cell, 1625);
        frame.follow(20, 30, 8, 8, .016, false);
        assertEquals(0, frame.beamAlpha(1625));
        assertEquals(20, frame.x());
    }

    @Test
    void aRetractedSourceOrLostLockCancelsTheBeamEvenWithALiveDestination() {
        var a = new dev.voidcraft.model.sensor.DisclosedValue.Vector(2, 3, 4, 1);
        var b = new dev.voidcraft.model.sensor.DisclosedValue.Vector(5, 3, 4, 1);
        var type = dev.voidcraft.model.sensor.SubsystemClass.POWER_PLANT;
        var target = new TargetDesk.Part(1, type, 95, b);
        var parts = java.util.List.of(new TargetDesk.Part(0, type, 0, a), target);
        var frame = new TacticalMarks.LockFrame();
        frame.follow(75, 90, 8, 8, .016, false);
        frame.confirm(a, 100);
        frame.validate(parts, 120, true);
        frame.confirm(b, 120);
        assertTrue(frame.beamAlpha(120) > 0);
        frame.validate(java.util.List.of(target), 140, true);
        assertEquals(0, frame.beamAlpha(140));
        frame.validate(parts, 160, false);
        frame.confirm(a, 180);
        assertEquals(0, frame.beamAlpha(180));
        frame.validate(java.util.List.of(target), 200, true);
        frame.confirm(b, 200);
        assertEquals(0, frame.beamAlpha(200));
    }

    @Test
    void keepTheLastConfirmedAnchorWhileTheServerMovesOffADeadCell() {
        assertTrue(TacticalMarks.keepPin(0, 21, 21, true));
        assertFalse(TacticalMarks.keepPin(0, 21, 20, true));
        assertFalse(TacticalMarks.keepPin(0, 21, 21, false));
        assertFalse(TacticalMarks.keepPin(0, 21, -1, true));
        assertTrue(TacticalMarks.keepPin(100, 20, 21, true));
    }

    @Test
    void firingContractsFromTheSelectionAndHoldingReturnsToIt() {
        var frame = new TacticalMarks.LockFrame();
        frame.follow(100, 120, 70, 40, .02, false);
        assertEquals(100, frame.x());
        frame.follow(200, 20, 10, 10, .02, false);
        assertEquals(107.0564, frame.x(), 1e-6);
        assertEquals(112.9436, frame.y(), 1e-6);
        assertEquals(66.03136, frame.width(), 1e-6);
        assertEquals(38.01568, frame.height(), 1e-6);
        for (int i = 0; i < 50; i++) {
            frame.follow(100, 120, 70, 40, .02, false);
        }
        assertEquals(100, frame.x(), .001);
        assertEquals(70, frame.width(), .001);
    }

    @Test
    void reducedMotionAndLostDisclosureNeverCarryOverTheOldFrame() {
        var frame = new TacticalMarks.LockFrame();
        frame.follow(100, 120, 70, 40, .02, false);
        frame.follow(200, 20, 10, 10, .02, true);
        assertEquals(200, frame.x());
        assertEquals(10, frame.width());
        frame.clear();
        frame.follow(300, 150, 60, 25, .02, false);
        assertEquals(300, frame.x());
        assertEquals(25, frame.height());
    }

    @Test
    void controlGroupsUseTheDeskDelayAndCubicEase() {
        assertEquals(0, BridgeGlass.rowProgress(.03, 0), 1e-9);
        assertEquals(.875, BridgeGlass.rowProgress(.18, 0), 1e-9);
        assertEquals(.875, BridgeGlass.rowProgress(.225, 1), 1e-9);
        assertEquals(0, BridgeGlass.rowProgress(.15, 3), 1e-9);
        assertEquals(1, BridgeGlass.rowProgress(.465, 3), 1e-9);
        assertEquals(1, BridgeGlass.rowProgress(1, 3));
    }

    @Test
    void pageSweepOnlyRunsInsideTheTransitionAndRespectsBothAccessibilityOptions() {
        assertEquals(-1, BridgeGlass.sweepProgress(-.01, false, false));
        assertEquals(0, BridgeGlass.sweepProgress(0, false, false));
        assertEquals(.5, BridgeGlass.sweepProgress(.19, false, false), 1e-9);
        assertEquals(-1, BridgeGlass.sweepProgress(.38, false, false));
        assertEquals(-1, BridgeGlass.sweepProgress(.19, true, false));
        assertEquals(-1, BridgeGlass.sweepProgress(.19, false, true));
    }

    @Test
    void onlyChangedMaterialAssignmentsInvalidateTheHullBuffer() {
        var snapshot = new TacticalSurface.Upload();
        int[] material = {0, 1, 0};
        assertTrue(snapshot.changed(material));
        snapshot.remember(material);
        assertFalse(snapshot.changed(material));
        material[1] += 9;
        assertTrue(snapshot.changed(material));
        snapshot.remember(material);
        material[1] = 0;
        assertTrue(snapshot.changed(material));
        snapshot.remember(material);
        assertFalse(snapshot.changed(material.clone()));
    }

    @Test
    void allSwatchesRoundTripWithEverySystemAndSurfaceNormal() {
        for (int dye = 0; dye < TacticalPigment.COUNT; dye++) {
            for (int system = 0; system <= 8; system++) {
                for (int normal = 0; normal < 6; normal++) {
                    int argb = TacticalSurface.vertexMaterial(9 * dye + system, normal);
                    int code = Math.round((argb >>> 24) / 255f * 255f);
                    assertEquals(normal, code % 6);
                    assertEquals(system, code / 6);
                    assertEquals(TacticalPigment.brightness(dye), TacticalPigment.light(argb & 0xffffff), 1e-9);
                }
            }
        }
    }

    @Test
    void bridgeFontCoalescesTheFullHeightOfStraightStemsWithoutFillingCounters() {
        assertEquals(0, BridgeGlass.strokes(' ').length);
        assertEquals(3, BridgeGlass.strokes('I').length);
        int[] rows = new int[8];
        for (var rect : BridgeGlass.strokes('O')) {
            int bits = ((1 << rect.width()) - 1) << (5 - rect.x() - rect.width());
            for (int row = rect.y(); row < rect.y() + rect.height(); row++) {
                assertEquals(0, rows[row] & bits);
                rows[row] |= bits;
            }
        }
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[] {14, 17, 17, 17, 17, 17, 14, 0}, rows);
    }

    @Test
    void readoutRowsFollowTheContactHeaderAtThirtyFiveMillisecondIntervals() {
        assertEquals(0, BridgeGlass.readoutRow(.18, 0, false), 1e-9);
        assertEquals(.875, BridgeGlass.readoutRow(.305, 0, false), 1e-9);
        assertEquals(0, BridgeGlass.readoutRow(.32, 4, false), 1e-9);
        assertEquals(1, BridgeGlass.readoutRow(.57, 4, false), 1e-9);
        assertEquals(1, BridgeGlass.readoutRow(0, 7, true));
    }

    @Test
    void gunSelectorTravelsTheFullDistanceAndResetsWhenModesAreMixed() {
        var keys = new BridgeGlass.KeyMotion();
        var guns = new Box(0, 0, 240, 20);
        keys.begin(100);
        assertEquals(0, keys.slide(guns, 0, false));
        keys.begin(120);
        assertEquals(.1626, keys.slide(guns, 2, false), 1e-9);
        keys.begin(140);
        assertEquals(-1, keys.slide(guns, -1, false));
        keys.begin(160);
        assertEquals(1, keys.slide(guns, 1, false));
        keys.begin(180);
        assertEquals(2, keys.slide(guns, 2, true));
    }

    @Test
    void segmentsKeepIndependentSpringStateAndSnapUnderReducedMotion() {
        var keys = new BridgeGlass.KeyMotion();
        var policy = new Box(0, 0, 120, 21);
        var spread = new Box(126, 0, 120, 21);
        keys.begin(100);
        assertEquals(0, keys.slide(policy, false, false));
        assertEquals(1, keys.slide(spread, true, false));
        keys.begin(120);
        assertEquals(.0813, keys.slide(policy, true, false), 1e-9);
        assertEquals(1, keys.slide(spread, true, false));
        keys.begin(140);
        assertEquals(0, keys.slide(policy, false, true));
        keys.begin(160);
        assertEquals(0, keys.slide(policy, false, false));
        assertEquals(0, keys.slide(spread, false, false));
    }
}
