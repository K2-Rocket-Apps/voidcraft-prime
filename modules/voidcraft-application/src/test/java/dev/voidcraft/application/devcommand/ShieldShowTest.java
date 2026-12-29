package dev.voidcraft.application.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.devcommand.ShieldShow.Cue;
import dev.voidcraft.application.devcommand.ShieldShow.CueKind;
import dev.voidcraft.application.devcommand.ShieldShow.Run;
import dev.voidcraft.application.devcommand.ShieldShow.Step;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldHitEnergyScale;
import dev.voidcraft.model.shield.ShieldHitSource;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;

/** The schedule behind {@code /voidcraftdev shield show}, apart from any server. */
class ShieldShowTest {

    @Test
    void noWeaponOrAllShowsEveryWeaponInOrderThenTheFallAndTheReturn() {
        List<Step> expected = List.of(Step.BEAM, Step.PHASER, Step.SPINAL, Step.TORPEDO, Step.MISSILE,
                Step.NULLSTAR, Step.FLAK, Step.COLLISION, Step.FALL, Step.RETURN);
        assertEquals(expected, ShieldShow.stepsFor(Optional.empty()));
        assertEquals(expected, ShieldShow.stepsFor(Optional.of("all")));
        assertEquals(expected, ShieldShow.stepsFor(Optional.of("ALL")));
    }

    @Test
    void oneNamedWeaponShowsOnlyThatOne() {
        assertEquals(List.of(Step.TORPEDO), ShieldShow.stepsFor(Optional.of("torpedo")));
        assertEquals(List.of(Step.RETURN), ShieldShow.stepsFor(Optional.of("return")));
    }

    @Test
    void aFallAskedForAloneIsAlwaysFollowedByItsReturn() {
        assertEquals(List.of(Step.FALL, Step.RETURN), ShieldShow.stepsFor(Optional.of("fall")));
    }

    @Test
    void anUnknownWeaponIsRefusedNamingWhatIsKnown() {
        DevCommandGatewayException refused = org.junit.jupiter.api.Assertions.assertThrows(
                DevCommandGatewayException.class, () -> ShieldShow.stepsFor(Optional.of("laser")));
        assertTrue(refused.getMessage().contains("laser"), refused.getMessage());
        assertTrue(refused.getMessage().contains("nullstar"), refused.getMessage());
    }

    @Test
    void everyWeaponNameAndAllAndStopTabComplete() {
        List<String> words = ShieldShow.words();
        for (Step step : Step.values()) {
            assertTrue(words.contains(step.word()), step.word());
        }
        assertTrue(words.contains("all"));
        assertTrue(words.contains("stop"));
    }

    @Test
    void defaultEnergiesAreTheOnesAskedFor() {
        assertEquals(0.55, Step.BEAM.defaultEnergy());
        assertEquals(0.55, Step.PHASER.defaultEnergy());
        assertEquals(0.95, Step.SPINAL.defaultEnergy());
        assertEquals(0.8, Step.TORPEDO.defaultEnergy());
        assertEquals(0.55, Step.MISSILE.defaultEnergy());
        assertEquals(1.0, Step.NULLSTAR.defaultEnergy());
        assertEquals(0.2, Step.FLAK.defaultEnergy());
        assertEquals(0.7, Step.COLLISION.defaultEnergy());
    }

    @Test
    void eachWeaponNamesTheSourceARealHitOfItWould() {
        assertEquals(ShieldHitSource.BEAM, Step.BEAM.source());
        assertEquals(ShieldHitSource.PHASER, Step.PHASER.source());
        assertEquals(ShieldHitSource.SPINAL, Step.SPINAL.source());
        assertEquals(ShieldHitSource.TORPEDO, Step.TORPEDO.source());
        assertEquals(ShieldHitSource.MISSILE, Step.MISSILE.source());
        assertEquals(ShieldHitSource.NULLSTAR, Step.NULLSTAR.source());
        assertEquals(ShieldHitSource.FLAK, Step.FLAK.source());
        assertEquals(ShieldHitSource.COLLISION, Step.COLLISION.source());
    }

    @Test
    void theEnergySentIsTheScaleRunBackwards() {
        for (double energy : new double[] {0.05, 0.2, 0.55, 0.8, 0.95}) {
            int joules = ShieldShow.absorbedEnergyFor(energy);
            assertEquals(energy, ShieldHitEnergyScale.of(joules), 0.002, "energy " + energy);
        }
        assertEquals(ShieldHitEnergyScale.FULL_ENERGY, ShieldShow.absorbedEnergyFor(1.0));
        assertEquals(0.0, ShieldHitEnergyScale.of(ShieldShow.absorbedEnergyFor(0.0)));
        assertEquals(ShieldHitEnergyScale.FULL_ENERGY, ShieldShow.absorbedEnergyFor(7.0));
    }

    @Test
    void weaponsAreAboutFourSecondsApartEachAnnouncedAsItStarts() {
        List<Cue> cues = ShieldShow.schedule(ShieldShow.stepsFor(Optional.empty()), OptionalDouble.empty());
        List<Cue> announced = cues.stream().filter(cue -> cue.kind() == CueKind.ANNOUNCE).toList();
        assertEquals(10, announced.size());
        for (int i = 0; i < announced.size(); i++) {
            assertEquals(i * ShieldShow.SLOT_TICKS, announced.get(i).tick());
        }
        assertEquals(80, ShieldShow.SLOT_TICKS);
    }

    @Test
    void aHeldWeaponRepeatsAtOneSpotEveryFiveTicksForAboutASecondAndAHalf() {
        for (Step held : List.of(Step.BEAM, Step.PHASER, Step.COLLISION)) {
            List<Cue> hits = hits(ShieldShow.schedule(List.of(held), OptionalDouble.empty()));
            assertEquals(List.of(0, 5, 10, 15, 20, 25), hits.stream().map(Cue::tick).toList(), held.word());
            assertTrue(hits.stream().allMatch(hit -> hit.pellet() == 0), held.word());
            assertTrue(hits.stream().allMatch(hit -> hit.energy() == held.defaultEnergy()), held.word());
        }
    }

    @Test
    void aSingleShotWeaponHitsOnce() {
        for (Step single : List.of(Step.SPINAL, Step.TORPEDO, Step.MISSILE, Step.NULLSTAR)) {
            List<Cue> hits = hits(ShieldShow.schedule(List.of(single), OptionalDouble.empty()));
            assertEquals(1, hits.size(), single.word());
            assertEquals(0, hits.get(0).tick());
        }
    }

    @Test
    void flakIsAHandfulOfSmallHitsAtDifferentSpots() {
        List<Cue> hits = hits(ShieldShow.schedule(List.of(Step.FLAK), OptionalDouble.empty()));
        assertEquals(ShieldShow.FLAK_PELLETS, hits.size());
        assertEquals(hits.size(), hits.stream().map(Cue::pellet).distinct().count());
        assertTrue(hits.stream().allMatch(hit -> hit.energy() == 0.2));
    }

    @Test
    void anEnergyGivenReplacesEveryHitsDefault() {
        List<Cue> hits = hits(ShieldShow.schedule(ShieldShow.stepsFor(Optional.empty()), OptionalDouble.of(0.3)));
        assertFalse(hits.isEmpty());
        assertTrue(hits.stream().allMatch(hit -> hit.energy() == 0.3));
    }

    @Test
    void theFallIsACollapseAndTheReturnARecoveryASlotLater() {
        List<Cue> cues = ShieldShow.schedule(List.of(Step.FALL, Step.RETURN), OptionalDouble.empty());
        Cue fall = cues.stream().filter(cue -> cue.kind() == CueKind.COLLAPSE).findFirst().orElseThrow();
        Cue back = cues.stream().filter(cue -> cue.kind() == CueKind.RECOVERY).findFirst().orElseThrow();
        assertEquals(0, fall.tick());
        assertEquals(ShieldShow.SLOT_TICKS, back.tick());
        assertTrue(hits(cues).isEmpty());
    }

    @Test
    void aRunHandsOutEachCueOnItsTickAndThenFinishes() {
        Run run = new Run(ShieldShow.schedule(List.of(Step.BEAM), OptionalDouble.empty()));
        List<Integer> hitTicks = new ArrayList<>();
        int tick = 0;
        while (!run.finished() && tick < 1_000) {
            for (Cue cue : run.advance()) {
                assertEquals(tick, cue.tick());
                if (cue.kind() == CueKind.HIT) {
                    hitTicks.add(tick);
                }
            }
            tick++;
        }
        assertTrue(run.finished());
        assertEquals(List.of(0, 5, 10, 15, 20, 25), hitTicks);
        assertTrue(run.stop().isEmpty(), "nothing is owed when no fall was shown");
    }

    @Test
    void stoppingAfterTheFallHandsBackTheReturnSoNoShieldIsLeftDark() {
        Run run = new Run(ShieldShow.schedule(List.of(Step.FALL, Step.RETURN), OptionalDouble.empty()));
        assertTrue(run.advance().stream().anyMatch(cue -> cue.kind() == CueKind.COLLAPSE));
        assertTrue(run.owesRecovery());
        for (int i = 0; i < 10; i++) {
            run.advance();
        }
        Optional<Cue> owed = run.stop();
        assertTrue(owed.isPresent());
        assertEquals(CueKind.RECOVERY, owed.get().kind());
        assertTrue(run.finished());
        assertFalse(run.owesRecovery());
        assertTrue(run.advance().isEmpty());
        assertTrue(run.stop().isEmpty(), "the return is owed once");
    }

    @Test
    void aReturnShownOnScheduleIsNotOwedAgain() {
        Run run = new Run(ShieldShow.schedule(List.of(Step.FALL, Step.RETURN), OptionalDouble.empty()));
        while (!run.finished()) {
            run.advance();
        }
        assertFalse(run.owesRecovery());
        assertTrue(run.stop().isEmpty());
    }

    @Test
    void stoppingBeforeTheFallOwesNothing() {
        Run run = new Run(ShieldShow.schedule(ShieldShow.stepsFor(Optional.empty()), OptionalDouble.empty()));
        run.advance();
        assertTrue(run.stop().isEmpty());
        assertTrue(run.finished());
    }

    @Test
    void theStruckSideIsTheOneFacingTheCaller() {
        ShieldFieldGeometry box = ShieldFieldGeometry.standard();
        assertEquals(box.origin(), ModelPoint.ORIGIN);
        ShieldRegion forward = ShieldShow.facingRegion(box, ModelPoint.ORIGIN.plus(ShieldRegion.FORWARD.outwardAxis()
                .scaled(200.0)));
        assertEquals(ShieldRegion.FORWARD, forward);
        for (ShieldRegion region : ShieldRegion.values()) {
            ModelPoint far = ModelPoint.ORIGIN.plus(region.outwardAxis().scaled(500.0));
            assertEquals(region, ShieldShow.facingRegion(box, far), region.name());
        }
    }

    @Test
    void theFacingSideIsJudgedAgainstTheBoxShapeNotRawDistance() {
        // 16 x 8 x 16 half extents: a caller 12 m out along y and 14 m along x is past the y face in
        // proportion (12/8) but inside the x face (14/16), so she faces the dorsal or ventral side.
        ShieldFieldGeometry box = ShieldFieldGeometry.standard();
        ModelPoint caller = new ModelPoint(14.0, 12.0, 0.0);
        ShieldRegion region = ShieldShow.facingRegion(box, caller);
        assertEquals(1.0, Math.abs(region.outwardAxis().y()), region.name());
    }

    @Test
    void theAimIsOnTheFacingFaceTowardTheCallerButClearOfItsEdges() {
        ShieldFieldGeometry box = ShieldFieldGeometry.standard();
        ModelPoint caller = new ModelPoint(40.0, 30.0, 200.0);
        ShieldRegion region = ShieldShow.facingRegion(box, caller);
        assertEquals(ShieldRegion.FORWARD, region);
        ModelPoint aim = ShieldShow.aimPoint(box, region, caller);
        assertEquals(16.0, aim.z(), 1e-9, "on the forward face of a 16 m half-depth box");
        assertEquals(8.0, aim.x(), 1e-9, "toward the caller, at most half way to the edge");
        assertEquals(4.0, aim.y(), 1e-9, "toward the caller, at most half way to the edge");
        ModelPoint ahead = ShieldShow.aimPoint(box, region, new ModelPoint(2.0, -1.0, 90.0));
        assertEquals(new ModelPoint(2.0, -1.0, 16.0), ahead);
    }

    @Test
    void flakPelletsLandAroundTheAimOnTheFaceAndTheFirstOnTheAim() {
        ModelPoint aim = new ModelPoint(3.0, 2.0, 16.0);
        assertEquals(aim, ShieldShow.pelletPoint(ShieldRegion.FORWARD, aim, 0));
        for (int pellet = 1; pellet < ShieldShow.FLAK_PELLETS; pellet++) {
            ModelPoint at = ShieldShow.pelletPoint(ShieldRegion.FORWARD, aim, pellet);
            assertNotEquals(aim, at);
            double along = at.minus(aim).dot(ShieldRegion.FORWARD.outwardAxis());
            assertEquals(0.0, along, 1e-9, "a pellet stays on the face's plane");
            assertTrue(at.minus(aim).length() < 3.0, "a pellet stays near the aim");
        }
    }

    @Test
    void theNearestShipIsMeasuredToHerHullNotToHerCentre() {
        BlockRegion longHull = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(199, 9, 9));
        BlockRegion smallHull = BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(9, 9, 9));
        ModelPoint nearTheLongHullsTail = new ModelPoint(195.0, 5.0, 20.0);
        assertEquals(10.0, ShieldShow.distanceToHull(longHull, nearTheLongHullsTail), 1e-9);
        assertEquals(0.0, ShieldShow.distanceToHull(smallHull, new ModelPoint(5.0, 5.0, 5.0)));
        assertEquals(1.0, ShieldShow.distanceToHull(smallHull, new ModelPoint(11.0, 5.0, 5.0)), 1e-9);
    }

    private static List<Cue> hits(List<Cue> cues) {
        return cues.stream().filter(cue -> cue.kind() == CueKind.HIT).toList();
    }
}
