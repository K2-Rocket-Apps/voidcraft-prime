package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorDocks;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.domain.tractor.TractorSystem;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorBehaviour;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * TOW and DOCK on the fake world, through the real tractor system's phases (ADR-0081 D2, D3): the cone
 * governs acquisition and only a reel keeps it, a tow length is the crew's setting the server clamps and a
 * TOW reels to, and a DOCK leads a craft to the dock point a {@link TractorDocks} names and reports her
 * DOCKED there.
 */
class TractorTowDockIntegrationTest {

    @Test
    @DisplayName("a latched HOLD or TOW survives its ship turning the emitter away; a PULL still breaks OUT_OF_ARC")
    void theConeGovernsAcquisitionOnly() {
        for (TractorMode mode : new TractorMode[] {TractorMode.HOLD, TractorMode.TOW}) {
            TractorWorld rig = latched(mode);
            turnSourceAway(rig);
            rig.ticks(3);
            assertTrue(ended(rig).isEmpty(), mode + " ended: " + rig.events);
            assertEquals(mode, link(rig).orElseThrow().mode(), mode + " is still held");
        }
        TractorWorld rig = latched(TractorMode.PULL);
        turnSourceAway(rig);
        rig.ticks(3);
        assertEquals(Optional.of(TractorFaultCode.OUT_OF_ARC), ended(rig), "a reel along the emitter's own axis");
    }

    @Test
    @DisplayName("a tow length is the crew's setting in decimetres, clamped by the server into the emitter's"
            + " standoff and range, and refused to a client")
    void aTowLengthIsSetAndClamped() {
        TractorWorld rig = new TractorWorld();
        TractorBehaviour behaviour = TractorTuning.STANDARD.behaviour();
        assertTrue(setLength(rig, 50).isApplied());
        assertEquals(behaviour.minStandoffMetres(), emitter(rig).towLengthSetting(), 1e-9,
                "5 m is clamped up to the 12 m standoff");
        assertTrue(setLength(rig, 3_000).isApplied());
        assertEquals(TractorTuning.STANDARD.rangeMetres(), emitter(rig).towLengthSetting(), 1e-9,
                "300 m is clamped down to the 96 m range");
        assertTrue(setLength(rig, 255).isApplied());
        assertEquals(25.5, emitter(rig).towLengthSetting(), 1e-9);
        assertEquals(Optional.of(TractorFaultCode.UNAUTHORIZED_ORIGIN), rig.tractors.setTowLength(
                TractorCommandOrigin.CLIENT, rig.handle(rig.source), rig.emitter, 200, rig.world.tick()).refusal());
        assertFalse(setLength(rig, 0).isApplied(), "no tether is shorter than a decimetre");
        assertEquals(12.0, TractorSystem.clampTowLength(TractorTuning.STANDARD, 1.0), 1e-9);
        assertEquals(160.0, TractorSystem.clampTowLength(TractorTuning.CAPITAL, 400.0), 1e-9);
    }

    @Test
    @DisplayName("a TOW reels its tether to the crew's length at the reel rate, and holds the pair there")
    void aTowReelsToItsLength() {
        TractorWorld rig = new TractorWorld();
        assertTrue(setLength(rig, 180).isApplied());
        assertTrue(rig.press(TractorMode.TOW).isApplied());
        rig.tick();
        TractorViews.Link latched = link(rig).orElseThrow();
        assertEquals(Optional.of(18.0), latched.lengthSetting(), "the setting travels with the link");
        rig.ticks(400);
        TractorViews.Link held = link(rig).orElseThrow();
        assertEquals(18.0, held.holdLength(), 1e-9, "reeled to the setting");
        // The free pair is pulled together to the length. Along this beam the emitter's lever makes the spring
        // underdamped, so the target crosses the length still closing, and a tether does not hold it off: it
        // ends at or a little inside the length, never beyond it.
        assertTrue(held.beamLength() <= 18.0 + TractorBehaviour.DEFAULT.loadDeadbandMetres(), held.toString());
        assertTrue(held.beamLength() >= 16.5, "it overran the length by more than it should: " + held);
        assertTrue(setLength(rig, 240).isApplied());
        rig.ticks(200);
        assertEquals(24.0, link(rig).orElseThrow().holdLength(), 1e-9, "a longer setting pays the tether out");
    }

    @Test
    @DisplayName("a DOCK leads a craft to her dock point, turns her to it, and reports her DOCKED there")
    void aDockLeadsACraftIn() {
        TractorWorld rig = new TractorWorld();
        // The dock point: 14 m out along the emitter's axis, where the target's centre of mass comes to rest,
        // her forward along the carrier's +X and her up along its +Y.
        ModelPoint dock = new ModelPoint(4.5 + 14.0, 1.5, 2.5);
        rig.tractors.useDocks((source, emitterCell, target) -> TractorDocks.Resolution.of(new TractorDocks.DockPoint(
                "Test bay", dock, new ModelVector(1, 0, 0), new ModelVector(0, 1, 0), new ModelPoint(2.5, 1.0, 2.5),
                new ModelVector(1, 0, 0), new ModelVector(0, 1, 0))));
        assertTrue(rig.press(TractorMode.HOLD).isApplied());
        rig.tick();
        TractorCommandResult docking = rig.press(TractorMode.DOCK);
        assertTrue(docking.isApplied(), "a held link may be sent to its dock: " + docking);
        boolean docked = false;
        for (int tick = 0; tick < 1_200 && !docked; tick++) {
            rig.tick();
            docked = link(rig).flatMap(TractorViews.Link::dock).map(TractorViews.Dock::docked).orElse(false);
        }
        TractorViews.Dock progress = link(rig).orElseThrow().dock().orElseThrow();
        assertTrue(docked, "not docked: " + progress);
        assertEquals("Test bay", progress.name());
        assertTrue(progress.distanceMetres() <= 0.5, progress.toString());
        assertTrue(progress.attitudeErrorDegrees() <= 3.0, progress.toString());
        assertTrue(progress.relativeSpeedMetresPerSecond() <= 0.2, progress.toString());
        assertTrue(ended(rig).isEmpty(), "the link held throughout: " + rig.events);
    }

    @Test
    @DisplayName("a craft brought home is told once: one DOCKED group event, about her and the emitter that holds her")
    void aDockedCraftIsToldOnce() {
        TractorWorld rig = new TractorWorld();
        ModelPoint dock = new ModelPoint(4.5 + 14.0, 1.5, 2.5);
        rig.tractors.useDocks((source, emitterCell, target) -> TractorDocks.Resolution.of(new TractorDocks.DockPoint(
                "Test bay", dock, new ModelVector(1, 0, 0), new ModelVector(0, 1, 0), new ModelPoint(2.5, 1.0, 2.5),
                new ModelVector(1, 0, 0), new ModelVector(0, 1, 0))));
        java.util.List<dev.voidcraft.domain.tractor.TractorGroupEvent> heard = new java.util.ArrayList<>();
        rig.tractors.addGroupHook(heard::add);
        assertTrue(rig.press(TractorMode.HOLD).isApplied());
        rig.tick();
        assertTrue(rig.press(TractorMode.DOCK).isApplied());
        long dockedTick = -1;
        for (int tick = 0; tick < 1_200 && dockedTick < 0; tick++) {
            rig.tick();
            if (link(rig).flatMap(TractorViews.Link::dock).map(TractorViews.Dock::docked).orElse(false)) {
                dockedTick = tick;
            }
        }
        assertTrue(dockedTick >= 0, "never docked");
        java.util.List<dev.voidcraft.domain.tractor.TractorGroupEvent> early = heard.stream()
                .filter(event -> event.kind() == dev.voidcraft.model.tractor.TractorGroupEventKind.DOCKED).toList();
        assertEquals(1, early.size(), "told she is docked on the tick she is: " + heard);
        rig.ticks(400);
        java.util.List<dev.voidcraft.domain.tractor.TractorGroupEvent> docked = heard.stream()
                .filter(event -> event.kind() == dev.voidcraft.model.tractor.TractorGroupEventKind.DOCKED).toList();
        assertEquals(1, docked.size(), "held at her dock, she is told once, not every tick: " + docked);
        dev.voidcraft.domain.tractor.TractorGroupEvent event = docked.get(0);
        assertEquals(Optional.of(rig.target), event.target());
        assertEquals(TractorMode.DOCK, event.mode());
        assertTrue(event.lead().isPresent(), "the emitter that holds her is named");
    }

    @Test
    @DisplayName("RELEASE ends a taut TOW and a DOCK under way at once: nothing is published on the next tick")
    void aReleaseEndsATowOrADockAtOnce() {
        for (TractorMode mode : new TractorMode[] {TractorMode.TOW, TractorMode.DOCK}) {
            TractorWorld rig = new TractorWorld();
            rig.tractors.useDocks((source, emitterCell, target) -> TractorDocks.Resolution.of(
                    new TractorDocks.DockPoint("Test bay", new ModelPoint(18.5, 1.5, 2.5), new ModelVector(1, 0, 0),
                            new ModelVector(0, 1, 0), new ModelPoint(2.5, 1.0, 2.5), new ModelVector(1, 0, 0),
                            new ModelVector(0, 1, 0))));
            assertTrue(setLength(rig, 200).isApplied());
            assertTrue(rig.press(TractorMode.HOLD).isApplied());
            rig.tick();
            assertTrue(rig.command(mode).isApplied(), mode.toString());
            rig.ticks(40);
            assertEquals(mode, link(rig).orElseThrow().mode());
            assertTrue(rig.propulsion.lastPublishedExternal(rig.target).isPresent(), mode + " is working");
            assertTrue(rig.command(TractorMode.RELEASE).isApplied());
            rig.tick();
            assertTrue(link(rig).isEmpty(), mode + " is still held");
            assertTrue(rig.propulsion.lastPublishedExternal(rig.target).isEmpty(),
                    "a released " + mode + " still pulls");
            assertEquals(Optional.of(TractorFaultCode.RELEASED_BY_CREW), ended(rig), mode.toString());
        }
    }

    // ------------------------------------------------------------------ helpers

    private static TractorWorld latched(TractorMode mode) {
        TractorWorld rig = new TractorWorld();
        assertTrue(rig.press(mode).isApplied());
        rig.tick();
        assertTrue(link(rig).isPresent(), "no latch: " + rig.events);
        return rig;
    }

    /** The source turned a quarter turn about its model origin: its emitter now points 90° off the target. */
    private static void turnSourceAway(TractorWorld rig) {
        rig.world.reposition(rig.source, new WorldPoint(0, 100, 0), Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2));
    }

    private static TractorCommandResult setLength(TractorWorld rig, int decimetres) {
        return rig.tractors.setTowLength(TractorCommandOrigin.SERVER, rig.handle(rig.source), rig.emitter,
                decimetres, rig.world.tick());
    }

    private static TractorViews.Emitter emitter(TractorWorld rig) {
        return rig.tractors.emittersOf(rig.source).stream().filter(view -> view.emitter().equals(rig.emitter))
                .findFirst().orElseThrow();
    }

    private static Optional<TractorViews.Link> link(TractorWorld rig) {
        return emitter(rig).link();
    }

    private static Optional<TractorFaultCode> ended(TractorWorld rig) {
        return rig.events.stream().filter(event -> event.kind() == TractorLinkHook.Kind.ENDED)
                .map(event -> event.code().orElseThrow()).reduce((first, second) -> second);
    }
}
