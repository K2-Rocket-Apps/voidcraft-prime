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
        return new TractorGroupCue(kind, COSCO, STRAKE, 1, 900L, Optional.of(E1), List.of(E1), List.of(),
                TractorMode.HOLD, 10, 400, 0, reason);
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
        assertTrue(heard.isEmpty(), "the emitters' own states say these: " + cuesHeard());
    }

    @Test
    void aGroupLettingGoOfSeveralBeamsAtOnceIsOneRelease() {
        TractorGroupCue release = group(TractorGroupEventKind.RELEASE, Optional.of(TractorFaultCode.RELEASED_BY_CREW));
        heard.addAll(cues.cue(release, SEEN, 30));
        heard.addAll(cues.cue(release, SEEN, 30));
        heard.addAll(cues.cue(release, SEEN, 31));
        assertEquals(List.of(CombatCue.TRACTOR_RELEASE), cuesHeard());
    }
}
