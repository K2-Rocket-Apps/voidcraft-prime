package dev.voidcraft.client.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.tractor.TractorBeamEffects.Beam;
import dev.voidcraft.client.tractor.TractorBeamEffects.Cue;
import dev.voidcraft.client.tractor.TractorBeamEffects.Heard;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorBeamCadence;
import dev.voidcraft.model.tractor.TractorBeamPhase;
import dev.voidcraft.model.tractor.TractorBeamSample;
import dev.voidcraft.model.tractor.TractorBeamStyle;
import dev.voidcraft.model.tractor.TractorWire;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TractorBeamEffectsTest {

    private static final long SOURCE = 11L;

    private final TractorBeamEffects effects = new TractorBeamEffects();

    private static TractorBeamSample beam(double x, TractorBeamPhase phase) {
        return new TractorBeamSample(new ModelPoint(x, 1.5, 3.5), 22L, new ModelPoint(0.5, 2.5, -30.5),
                TractorMode.PULL, 1, phase);
    }

    private static TractorBeamSample held(double x) {
        return beam(x, TractorBeamPhase.HELD);
    }

    @Test
    @DisplayName("a beam this client was not drawing is an engage cue, once")
    void engageOnce() {
        List<Heard> first = effects.accept(SOURCE, List.of(held(0.5)), 0L);
        List<Heard> keepAlive = effects.accept(SOURCE, List.of(held(0.5)), 20L);

        assertEquals(List.of(new Heard(Cue.ENGAGED, SOURCE, held(0.5))), first);
        assertEquals(List.of(), keepAlive, "a keep-alive is not a new latch");
        assertEquals(1, effects.beams(20L, 0.0).size());
        assertEquals(1.0, effects.beams(20L, 0.0).get(0).intensity());
    }

    @Test
    @DisplayName("a held beam that arrives BROKEN snaps once and fades over the fade window")
    void breakSnapsAndFades() {
        effects.accept(SOURCE, List.of(held(0.5)), 0L);

        List<Heard> heard = effects.accept(SOURCE, List.of(beam(0.5, TractorBeamPhase.BROKEN)), 5L);

        assertEquals(List.of(new Heard(Cue.BROKE, SOURCE, beam(0.5, TractorBeamPhase.BROKEN))), heard);
        List<Beam> fading = effects.beams(5L, 0.0);
        assertEquals(1, fading.size());
        assertTrue(fading.get(0).ending());
        assertTrue(effects.beams(8L, 0.0).get(0).intensity() < fading.get(0).intensity());
        assertTrue(effects.beams(5L + TractorBeamCadence.CLIENT_FADE_TICKS, 0.0).isEmpty());
        List<Heard> repeat = effects.accept(SOURCE, List.of(beam(0.5, TractorBeamPhase.BROKEN)), 25L);
        assertEquals(List.of(), repeat, "a repeated cut must not snap again");
        assertTrue(effects.beams(25L, 0.0).isEmpty(), "nor draw the beam again");
    }

    @Test
    @DisplayName("a crew release fades silently")
    void releaseIsSilent() {
        effects.accept(SOURCE, List.of(held(0.5)), 0L);

        List<Heard> heard = effects.accept(SOURCE, List.of(beam(0.5, TractorBeamPhase.RELEASED)), 3L);

        assertEquals(List.of(), heard);
        assertTrue(effects.beams(3L, 0.0).get(0).ending());
    }

    @Test
    @DisplayName("an end this client never saw holding is not drawn and not heard")
    void unseenEndIsIgnored() {
        List<Heard> heard = effects.accept(SOURCE, List.of(beam(0.5, TractorBeamPhase.BROKEN)), 0L);

        assertEquals(List.of(), heard);
        assertTrue(effects.beams(0L, 0.0).isEmpty());
    }

    @Test
    @DisplayName("a beam gone from the set without an end fades silently")
    void droppedBeamFades() {
        effects.accept(SOURCE, List.of(held(0.5), held(2.5)), 0L);

        List<Heard> heard = effects.accept(SOURCE, List.of(held(0.5)), 4L);

        assertEquals(List.of(), heard);
        List<Beam> beams = effects.beams(4L, 0.0);
        assertEquals(2, beams.size());
        assertEquals(1, beams.stream().filter(Beam::ending).count());
    }

    @Test
    @DisplayName("a ship unheard for the stale window fades out on the client's own clock")
    void staleShipExpires() {
        effects.accept(SOURCE, List.of(held(0.5)), 0L);

        assertEquals(1.0, effects.beams(TractorBeamCadence.CLIENT_STALE_TICKS - 1L, 0.0).get(0).intensity());
        Beam fading = effects.beams(TractorBeamCadence.CLIENT_STALE_TICKS + 2L, 0.0).get(0);
        assertTrue(fading.ending());
        assertTrue(fading.intensity() < 1.0);
        long gone = TractorBeamCadence.CLIENT_STALE_TICKS + TractorBeamCadence.CLIENT_FADE_TICKS;
        assertTrue(effects.beams(gone, 0.0).isEmpty(), "the client never keeps a beam the server stopped naming");
    }

    @Test
    @DisplayName("at most the drawing cap is drawn, the brightest kept, and a ship's packet is trusted for twelve")
    void capsHold() {
        List<TractorBeamSample> overCap = new ArrayList<>();
        for (int index = 0; index <= TractorWire.MAX_BEAMS_PER_SHIP; index++) {
            overCap.add(held(index));
        }
        assertEquals(TractorWire.MAX_BEAMS_PER_SHIP, effects.accept(1L, overCap, 0L).size(),
                "the beam past the wire's twelve is never trusted, so it never cues");
        effects.accept(2L, overCap.subList(0, 4), 0L);
        effects.accept(3L, overCap.subList(0, 4), 0L);
        effects.accept(3L, List.of(), 1L);

        List<Beam> beams = effects.beams(2L, 0.0);

        assertEquals(TractorBeamStyle.MAX_BEAMS_DRAWN, beams.size());
        assertFalse(beams.stream().anyMatch(beam -> beam.sourceId() == 3L),
                "the fading beams lose to the held ones when the cap bites");
    }

    @Test
    @DisplayName("past the drawing cap every beam the server names is still live: twelve beams of one ship are"
            + " heard and shown at her console, though only the drawing cap of them is drawn")
    void liveBeamsAreNotCappedByTheDrawing() {
        List<TractorBeamSample> twelve = new ArrayList<>();
        for (int index = 0; index < TractorWire.MAX_BEAMS_PER_SHIP; index++) {
            twelve.add(held(index));
        }
        effects.accept(SOURCE, twelve, 0L);

        List<Beam> live = effects.live(1L, 0.0);

        assertEquals(TractorWire.MAX_BEAMS_PER_SHIP, live.size());
        assertTrue(live.stream().allMatch(beam -> beam.sourceId() == SOURCE && !beam.ending()));
        assertEquals(TractorBeamStyle.MAX_BEAMS_DRAWN, effects.beams(1L, 0.0).size(),
                "the drawing keeps its own cap");
    }

    @Test
    @DisplayName("clearing drops every ship")
    void clearDropsAll() {
        effects.accept(SOURCE, List.of(held(0.5)), 0L);

        effects.clear();

        assertTrue(effects.beams(0L, 0.0).isEmpty());
    }
}
