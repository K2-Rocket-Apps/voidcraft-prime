package dev.voidcraft.client.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.tractor.TractorSoundCues.Sound;
import dev.voidcraft.client.tractor.TractorSoundCues.Where;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupCue;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.LongPredicate;
import org.junit.jupiter.api.Test;

/** What a player hears of the tractor beam, decided from what the server said, once a group, never old news. */
class TractorSoundCuesTest {

    private static final long COSCO = 7L;
    private static final long STRAKE = 9L;
    private static final BlockCell E1 = new BlockCell(100, 64, 200);
    private static final BlockCell E2 = new BlockCell(104, 64, 200);
    private static final BlockCell E3 = new BlockCell(108, 64, 200);
    private static final LongPredicate SEEN = ship -> false;

    private final TractorSoundCues cues = new TractorSoundCues();
    /** What the client knows of the Cosco's emitters, as TractorEmitterStates would hold it. */
    private final Map<BlockCell, TractorEmitterSample> known = new HashMap<>();
    private final List<Sound> heard = new ArrayList<>();

    private static TractorEmitterSample at(BlockCell cell, TractorEmitterPhase phase, int phaseTicks, int elapsed,
            int group, int flags) {
        return new TractorEmitterSample(cell, 1, phase, phaseTicks, elapsed,
                phase == TractorEmitterPhase.COLD ? TractorMode.RELEASE : TractorMode.HOLD, group, flags, 0, 100);
    }

    private static TractorEmitterSample at(TractorEmitterPhase phase, int phaseTicks, int elapsed) {
        return at(E1, phase, phaseTicks, elapsed, 0, 0);
    }

    /** One emitter packet for the Cosco, heard on that tick, then kept as the store keeps it. */
    private void told(long tick, TractorEmitterSample... samples) {
        heard.addAll(cues.emitters(COSCO, Map.copyOf(known), List.of(samples), false, tick));
        for (TractorEmitterSample sample : samples) {
            known.put(sample.cell(), sample);
        }
    }

    private void ticks(long from, long to) {
        for (long tick = from; tick <= to; tick++) {
            heard.addAll(cues.due(tick, (ship, cell) -> known.get(cell) != null
                    && known.get(cell).phase().beamOut(), SEEN));
        }
    }

    private List<CombatCue> cuesHeard() {
        return heard.stream().map(Sound::cue).toList();
    }

    private static TractorGroupCue group(TractorGroupEventKind kind, Optional<TractorFaultCode> reason) {
        return group(kind, reason, 0);
    }

    private static TractorGroupCue group(TractorGroupEventKind kind, Optional<TractorFaultCode> reason, int flags) {
        return new TractorGroupCue(kind, COSCO, STRAKE, 1, 900L, Optional.of(E1), List.of(E1), List.of(),
                TractorMode.HOLD, 10, 400, 0, reason, flags);
    }

    private static TractorEmitterSample hot(int heat) {
        return new TractorEmitterSample(E1, 1, TractorEmitterPhase.HOLDING, 0, 0, TractorMode.HOLD, 1, 0, 4, heat);
    }

    /** A group event, heard, then the ticks after it; nothing is held. */
    private void event(long tick, TractorGroupCue cue) {
        heard.addAll(cues.cue(cue, SEEN, (source, target) -> false, tick));
    }

    private Optional<Sound> first(CombatCue cue) {
        return heard.stream().filter(sound -> sound.cue() == cue).findFirst();
    }

    @Test
    void aColdEmitterIsHeardBootingChargingFiringLatchingAndClosingInThatOrder() {
        told(100, at(TractorEmitterPhase.BOOTING, 36, 0));
        ticks(101, 135);
        told(136, at(TractorEmitterPhase.CHARGING, 24, 0));
        ticks(137, 159);
        told(160, at(TractorEmitterPhase.LATCHING, 28, 0));
        ticks(161, 179);
        told(180, at(TractorEmitterPhase.HOLDING, 0, 0));
        ticks(181, 199);
        told(300, at(TractorEmitterPhase.WARM, 100, 0));
        told(400, at(TractorEmitterPhase.CLOSING, 24, 0));
        told(424, at(TractorEmitterPhase.COLD, 0, 0));
        assertEquals(List.of(CombatCue.TRACTOR_BOOT, CombatCue.TRACTOR_CHARGE, CombatCue.TRACTOR_FIRE,
                CombatCue.TRACTOR_LATCH, CombatCue.TRACTOR_CLOSE), cuesHeard());
    }

    @Test
    void theBeamLandsAQuarterOfASecondAndMoreAfterItFires() {
        told(160, at(TractorEmitterPhase.LATCHING, 28, 0));
        ticks(161, 160 + TractorSoundCues.REACH_TICKS - 1);
        assertEquals(List.of(CombatCue.TRACTOR_FIRE), cuesHeard(), "nothing lands before the reach");
        ticks(160 + TractorSoundCues.REACH_TICKS, 200);
        assertEquals(List.of(CombatCue.TRACTOR_FIRE, CombatCue.TRACTOR_LATCH), cuesHeard());
        assertEquals(Where.EMITTER, heard.get(0).where(), "it fires from the emitter");
        assertEquals(Where.HULL, heard.get(1).where(), "it lands on her hull");
    }

    @Test
    void theChargeIsTimedToEndAsTheBeamFires() {
        told(136, at(TractorEmitterPhase.CHARGING, 24, 1));
        Sound charge = heard.get(0);
        assertEquals(CombatCue.TRACTOR_CHARGE, charge.cue());
        assertEquals(23, charge.ticks(), "24 ticks less the one already run");
        assertEquals(E1, charge.emitter());
    }

    @Test
    void aQuickStartIsTheQuickCharge() {
        told(10, at(E1, TractorEmitterPhase.CHARGING, 20, 0, 0, TractorEmitterSample.QUICK));
        assertEquals(List.of(CombatCue.TRACTOR_CHARGE_QUICK), cuesHeard());
    }

    @Test
    void aClientThatComesInRangeHearsNoOldNews() {
        told(500, at(TractorEmitterPhase.CHARGING, 24, 12));
        told(520, at(E2, TractorEmitterPhase.HOLDING, 0, 0, 1, 0));
        told(520, at(E3, TractorEmitterPhase.TRIPPED, 0, 0, 0, 0));
        told(540, at(E3, TractorEmitterPhase.TRIPPED, 0, 0, 0, 0));
        told(560, at(E2, TractorEmitterPhase.HOLDING, 0, 0, 1, 0));
        ticks(500, 600);
        assertTrue(heard.isEmpty(), "first sights and refreshes are not news: " + cuesHeard());
    }

    @Test
    void threeBeamsFiringTogetherAreOneFireAndOneLatch() {
        told(700, at(E1, TractorEmitterPhase.WARM, 100, 40, 1, 0), at(E2, TractorEmitterPhase.CHARGING, 20, 19, 1, 0),
                at(E3, TractorEmitterPhase.CHARGING, 20, 19, 1, 0));
        heard.clear();
        told(701, at(E1, TractorEmitterPhase.LATCHING, 28, 0, 1, 0), at(E2, TractorEmitterPhase.LATCHING, 28, 0, 1, 0),
                at(E3, TractorEmitterPhase.LATCHING, 28, 0, 1, 0));
        ticks(702, 740);
        assertEquals(List.of(CombatCue.TRACTOR_FIRE, CombatCue.TRACTOR_LATCH), cuesHeard());
    }

    @Test
    void aTripAndALossOfPowerAreHeardAtTheEmitter() {
        told(10, at(E1, TractorEmitterPhase.HOLDING, 0, 0, 1, 0), at(E2, TractorEmitterPhase.CHARGING, 24, 3, 0, 0));
        heard.clear();
        told(11, at(E1, TractorEmitterPhase.TRIPPED, 0, 0, 0, 0), at(E2, TractorEmitterPhase.NO_POWER, 0, 0, 0, 0));
        assertEquals(List.of(CombatCue.TRACTOR_TRIP, CombatCue.TRACTOR_POWER_DOWN), cuesHeard());
        assertTrue(heard.stream().allMatch(sound -> sound.where() == Where.EMITTER));
    }

    @Test
    void aShipHiddenFromThisPlayerIsSilent() {
        heard.addAll(cues.emitters(COSCO, Map.of(), List.of(at(TractorEmitterPhase.BOOTING, 36, 0)), true, 1));
        heard.addAll(cues.cue(group(TractorGroupEventKind.SNAP, Optional.of(TractorFaultCode.OVERSTRAINED)),
                ship -> ship == STRAKE, 2));
        known.put(E1, at(TractorEmitterPhase.LATCHING, 28, 0));
        heard.addAll(cues.emitters(COSCO, Map.of(E1, at(TractorEmitterPhase.CHARGING, 24, 23)),
                List.of(at(TractorEmitterPhase.LATCHING, 28, 0)), false, 3));
        heard.clear();
        for (long tick = 4; tick < 40; tick++) {
            heard.addAll(cues.due(tick, (ship, cell) -> true, ship -> ship == COSCO));
        }
        assertTrue(heard.isEmpty(), "hidden: " + cuesHeard());
    }

    @Test
    void aBeamThatBrokeBeforeItReachedNeverLands() {
        told(160, at(TractorEmitterPhase.LATCHING, 28, 0));
        told(162, at(TractorEmitterPhase.WARM, 100, 0));
        ticks(161, 200);
        assertEquals(List.of(CombatCue.TRACTOR_FIRE), cuesHeard());
    }

    @Test
    void theGroupsEventsAreHeardAlongTheBeam() {
        heard.addAll(cues.cue(group(TractorGroupEventKind.STRAIN_WARNING, Optional.empty()), SEEN, 10));
        heard.addAll(cues.cue(group(TractorGroupEventKind.SNAP, Optional.of(TractorFaultCode.OVERSTRAINED)), SEEN,
                20));
        heard.addAll(cues.cue(group(TractorGroupEventKind.RELEASE, Optional.of(TractorFaultCode.RELEASED_BY_CREW)),
                SEEN, 30));
        heard.addAll(cues.cue(group(TractorGroupEventKind.RELEASE, Optional.of(TractorFaultCode.PUSHED_CLEAR)), SEEN,
                40));
        heard.addAll(cues.cue(group(TractorGroupEventKind.RELEASE, Optional.of(TractorFaultCode.OUT_OF_RANGE)), SEEN,
                50));
        assertEquals(List.of(CombatCue.TRACTOR_STRAIN, CombatCue.TRACTOR_SNAP, CombatCue.TRACTOR_RELEASE,
                CombatCue.TRACTOR_RELEASE, CombatCue.TRACTOR_SNAP), cuesHeard());
        assertTrue(heard.stream().allMatch(sound -> sound.where() == Where.BEAM && sound.targetId() == STRAKE));
    }

    @Test
    void whatTheEmitterAlreadySaysIsNotSaidAgainByItsGroup() {
        heard.addAll(cues.cue(group(TractorGroupEventKind.BOOT_START, Optional.empty()), SEEN, 10));
        heard.addAll(cues.cue(group(TractorGroupEventKind.CHARGE_START, Optional.empty()), SEEN, 46));
        heard.addAll(cues.cue(group(TractorGroupEventKind.LATCH, Optional.empty()), SEEN, 70));
        heard.addAll(cues.cue(group(TractorGroupEventKind.TRIP, Optional.of(TractorFaultCode.EMITTER_OVERHEATED)),
                SEEN, 80));
        heard.addAll(cues.cue(group(TractorGroupEventKind.RELEASE, Optional.of(TractorFaultCode.POWER_LOST)), SEEN,
                90));
        assertEquals(List.of(CombatCue.TRACTOR_LOCK), cuesHeard(),
                "the emitters' own states say these; the group says only that the engage was accepted");
    }

    @Test
    void aGroupLettingGoOfSeveralBeamsAtOnceIsOneRelease() {
        TractorGroupCue release = group(TractorGroupEventKind.RELEASE, Optional.of(TractorFaultCode.RELEASED_BY_CREW));
        heard.addAll(cues.cue(release, SEEN, 30));
        heard.addAll(cues.cue(release, SEEN, 30));
        heard.addAll(cues.cue(release, SEEN, 31));
        assertEquals(List.of(CombatCue.TRACTOR_RELEASE), cuesHeard());
    }

    // ------------------------------------------------------------------ the film's other sounds

    @Test
    void aHullBroughtHomeIsHeardDockingAtHerHull() {
        event(40, group(TractorGroupEventKind.DOCKED, Optional.empty()));
        assertEquals(List.of(CombatCue.TRACTOR_DOCK_CLAMP), cuesHeard());
        assertEquals(Where.HULL, heard.get(0).where());
        assertEquals(STRAKE, heard.get(0).targetId());
    }

    @Test
    void aBeamTornOffAHullStillWantedSoundsTheAlarmJustAfterTheSnap() {
        event(20, group(TractorGroupEventKind.SNAP, Optional.of(TractorFaultCode.OVERSTRAINED)));
        ticks(20, 21);
        assertEquals(List.of(CombatCue.TRACTOR_SNAP), cuesHeard(), "the film's .12 s: not on the snap's tick");
        ticks(22, 60);
        assertEquals(List.of(CombatCue.TRACTOR_SNAP, CombatCue.TRACTOR_ALARM), cuesHeard());
        assertEquals(Where.EMITTER, first(CombatCue.TRACTOR_ALARM).orElseThrow().where());
    }

    @Test
    void noAlarmWhenTheGroupGaveHerUpOrTheCrewLetGo() {
        event(20, group(TractorGroupEventKind.SNAP, Optional.of(TractorFaultCode.CANT_HOLD)));
        ticks(20, 60);
        event(100, group(TractorGroupEventKind.SNAP, Optional.of(TractorFaultCode.OVERSTRAINED)));
        event(101, group(TractorGroupEventKind.RELEASE, Optional.of(TractorFaultCode.RELEASED_BY_CREW)));
        ticks(100, 140);
        event(200, group(TractorGroupEventKind.RELEASE, Optional.of(TractorFaultCode.RELEASED_BY_CREW)));
        ticks(200, 240);
        assertTrue(first(CombatCue.TRACTOR_ALARM).isEmpty(), "heard: " + cuesHeard());
    }

    @Test
    void anEmitterPassingTheDamageHeatBeepsOnceEachTime() {
        told(10, hot(780));
        told(12, hot(810));
        told(14, hot(860));
        told(16, hot(700));
        told(18, hot(805));
        assertEquals(List.of(CombatCue.TRACTOR_HOT, CombatCue.TRACTOR_HOT), cuesHeard());
        assertEquals(Where.EMITTER, heard.get(0).where());
    }

    @Test
    void anEmitterFirstSeenHotIsNoNews() {
        told(10, hot(850));
        assertTrue(cuesHeard().isEmpty(), "heard: " + cuesHeard());
    }

    @Test
    void aFreshEngageLocksOnButASecondEngageOfTheSameHullDoesNot() {
        event(100, group(TractorGroupEventKind.BOOT_START, Optional.empty()));
        assertEquals(List.of(CombatCue.TRACTOR_LOCK), cuesHeard(), "LOCK follows at once when the engage does");
        heard.clear();
        // The film's second engage, seven seconds on: boot, quick charge, fire, latch; no second lock.
        event(240, group(TractorGroupEventKind.CHARGE_START, Optional.empty()));
        assertTrue(cuesHeard().isEmpty(), "heard: " + cuesHeard());
        heard.addAll(cues.cue(group(TractorGroupEventKind.BOOT_START, Optional.empty()), SEEN,
                (source, target) -> source == COSCO && target == STRAKE, 2_000));
        assertTrue(cuesHeard().isEmpty(), "a hull already held is not locked again: " + cuesHeard());
    }

    @Test
    void markingAHullIsTwoBeepsOnlyWhenItIsNew() {
        heard.addAll(cues.seek(OptionalLong.of(5L), 1));
        assertTrue(heard.isEmpty(), "what the seat held as it sat down is no news");
        heard.addAll(cues.seek(OptionalLong.of(5L), 2));
        heard.addAll(cues.seek(OptionalLong.of(6L), 3));
        heard.addAll(cues.seek(OptionalLong.empty(), 4));
        heard.addAll(cues.seek(OptionalLong.of(6L), 5));
        assertEquals(List.of(CombatCue.TRACTOR_SEEK, CombatCue.TRACTOR_SEEK), cuesHeard());
        assertEquals(Where.LISTENER, heard.get(0).where());
        cues.unseated();
        heard.clear();
        heard.addAll(cues.seek(OptionalLong.of(6L), 6));
        assertTrue(heard.isEmpty(), "sitting down again at the same designation is no news");
        cues.reset();
        heard.addAll(cues.seek(OptionalLong.of(9L), 7));
        assertTrue(heard.isEmpty(), "after a relog the first report is no news again");
    }

    @Test
    void aHullLetGoWithHerPowerOnSwitchesHerLampsOn() {
        event(30, group(TractorGroupEventKind.RELEASE, Optional.of(TractorFaultCode.RELEASED_BY_CREW),
                TractorGroupCue.TARGET_POWERED));
        ticks(30, 57);
        assertEquals(List.of(CombatCue.TRACTOR_RELEASE), cuesHeard());
        ticks(58, 90);
        assertEquals(List.of(CombatCue.TRACTOR_RELEASE, CombatCue.TRACTOR_LAMPS), cuesHeard());
        Sound lamps = first(CombatCue.TRACTOR_LAMPS).orElseThrow();
        assertEquals(Where.HULL, lamps.where());
        assertEquals(STRAKE, lamps.targetId());
    }

    @Test
    void aHullLetGoDarkOrPushedClearLightsNothing() {
        event(30, group(TractorGroupEventKind.RELEASE, Optional.of(TractorFaultCode.RELEASED_BY_CREW)));
        event(100, group(TractorGroupEventKind.RELEASE, Optional.of(TractorFaultCode.PUSHED_CLEAR),
                TractorGroupCue.TARGET_POWERED));
        ticks(30, 200);
        assertTrue(first(CombatCue.TRACTOR_LAMPS).isEmpty(), "heard: " + cuesHeard());
    }

    @Test
    void aHeldShipLightingHerEnginesCoughsThenSurgesAtHerHullOnceIn10Seconds() {
        Map<Long, TractorSoundCues.Holder> held = Map.of(STRAKE, new TractorSoundCues.Holder(COSCO, E1));
        fight(10, 40, held, Set.of());
        fight(41, 60, held, Set.of(STRAKE));
        assertEquals(List.of(CombatCue.TRACTOR_COUGH, CombatCue.TRACTOR_SURGE), cuesHeard());
        Sound cough = first(CombatCue.TRACTOR_COUGH).orElseThrow();
        assertEquals(Where.HULL, cough.where());
        assertEquals(STRAKE, cough.targetId());
        assertEquals(COSCO, cough.sourceId());
        // She cuts and relights inside ten seconds: no more.
        fight(61, 100, held, Set.of());
        fight(101, 200, held, Set.of(STRAKE));
        assertEquals(2, cuesHeard().size(), "heard: " + cuesHeard());
        // Long after, she lights again.
        fight(201, 300, held, Set.of());
        fight(301, 330, held, Set.of(STRAKE));
        assertEquals(List.of(CombatCue.TRACTOR_COUGH, CombatCue.TRACTOR_SURGE, CombatCue.TRACTOR_COUGH,
                CombatCue.TRACTOR_SURGE), cuesHeard());
    }

    @Test
    void theSurgeComesThirteenTicksAfterTheCoughAndNotIfSheStops() {
        Map<Long, TractorSoundCues.Holder> held = Map.of(STRAKE, new TractorSoundCues.Holder(COSCO, E1));
        fight(1, 5, held, Set.of());
        fight(6, 6, held, Set.of(STRAKE));
        fight(7, 18, held, Set.of(STRAKE));
        assertEquals(List.of(CombatCue.TRACTOR_COUGH), cuesHeard());
        fight(19, 19, held, Set.of(STRAKE));
        assertEquals(List.of(CombatCue.TRACTOR_COUGH, CombatCue.TRACTOR_SURGE), cuesHeard(), "0.65 s after");
        heard.clear();
        fight(300, 305, held, Set.of());
        fight(306, 310, held, Set.of(STRAKE));
        fight(311, 340, held, Set.of());
        assertEquals(List.of(CombatCue.TRACTOR_COUGH), cuesHeard(), "she died before she pulled");
    }

    @Test
    void aShipAlreadyBurningWhenCaughtOrNotHeldOrHiddenIsSilent() {
        Map<Long, TractorSoundCues.Holder> held = Map.of(STRAKE, new TractorSoundCues.Holder(COSCO, E1));
        fight(1, 10, Map.of(), Set.of(STRAKE));
        fight(11, 40, held, Set.of(STRAKE));
        fight(41, 60, Map.of(), Set.of());
        fight(61, 80, Map.of(), Set.of(STRAKE));
        for (long tick = 300; tick < 340; tick++) {
            heard.addAll(cues.fight(tick, held, tick < 310 ? Set.of() : Set.of(STRAKE), ship -> ship == STRAKE));
        }
        assertTrue(heard.isEmpty(), "heard: " + cuesHeard());
    }

    private void fight(long from, long to, Map<Long, TractorSoundCues.Holder> held, Set<Long> burning) {
        for (long tick = from; tick <= to; tick++) {
            heard.addAll(cues.fight(tick, held, burning, SEEN));
            heard.addAll(cues.due(tick, (ship, cell) -> true, SEEN));
        }
    }
}
