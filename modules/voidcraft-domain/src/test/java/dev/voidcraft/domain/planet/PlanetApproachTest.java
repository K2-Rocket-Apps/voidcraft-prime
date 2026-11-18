package dev.voidcraft.domain.planet;

import static dev.voidcraft.domain.planet.PlanetTransformsTest.BINDING;
import static dev.voidcraft.domain.planet.PlanetTransformsTest.EARTH;
import static dev.voidcraft.domain.planet.PlanetTransformsTest.OVERWORLD;
import static dev.voidcraft.domain.planet.PlanetTransformsTest.R;
import static dev.voidcraft.domain.planet.PlanetTransformsTest.SPACE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.planet.PlanetApproach.Kind;
import dev.voidcraft.domain.planet.PlanetApproach.Sample;
import dev.voidcraft.domain.planet.PlanetApproach.State;
import dev.voidcraft.domain.planet.PlanetApproach.Step;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class PlanetApproachTest {
    private static Step at(State state, double height, long tick) {
        return PlanetApproach.advance(state, sample(new WorldPoint(0, R + height, 0), tick, true), tick);
    }

    private static Sample sample(WorldPoint position, long tick, boolean admitted) {
        return new Sample(BINDING, PlanetTransformsTest.body(tick, WorldPoint.ORIGIN, Rotation.IDENTITY),
                SPACE, position, admitted);
    }

    @Test
    void noCaptureWithoutAdmissionAndNoDuplicateCaptureOnRetry() {
        State idle = State.idle();
        Step refused = PlanetApproach.advance(idle, sample(new WorldPoint(0, R + 100, 0), 1, false), 1);
        assertFalse(refused.state().assisted());
        assertTrue(refused.events().isEmpty());
        Step entered = at(refused.state(), 46_400, 2);
        assertTrue(entered.state().assisted());
        assertEquals(1, entered.events().stream().filter(event -> event.kind() == Kind.CAPTURE).count());
        Step retry = PlanetApproach.advance(entered.state(), entered.state().previous().orElseThrow(), 2);
        assertEquals(entered.state(), retry.state());
        assertTrue(retry.events().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> at(entered.state(), 40_000, 2));
        assertThrows(IllegalArgumentException.class, () -> at(entered.state(), 40_000, 1));
    }

    @Test
    void sweepsEveryBandInOrderAndUsesExactOutwardHysteresis() {
        Step far = at(State.idle(), 50_000, 0);
        Step down = at(far.state(), 100, 1);
        assertEquals(List.of(PlanetRegion.UPPER_ORBIT, PlanetRegion.LOW_ORBIT, PlanetRegion.ATMOSPHERE,
                PlanetRegion.SURFACE), down.events().stream().filter(e -> e.kind() == Kind.REGION)
                .map(PlanetApproach.Event::region).toList());
        Step below = at(down.state(), 639.999, 2);
        assertEquals(PlanetRegion.SURFACE, below.state().region());
        Step above = at(below.state(), 640, 3);
        assertEquals(PlanetRegion.ATMOSPHERE, above.state().region());
        Step near = at(above.state(), 46_527.999, 4);
        assertTrue(near.state().assisted());
        Step released = at(near.state(), 46_528, 5);
        assertFalse(released.state().assisted());
        assertEquals(1, released.events().stream().filter(e -> e.kind() == Kind.RELEASE).count());
        Step hovering = at(released.state(), 46_450, 6);
        assertFalse(hovering.state().assisted());
        assertTrue(at(hovering.state(), 46_400, 7).state().assisted());
    }

    @Test
    void aMovingBodyCanCrossAStationaryShipBetweenTwoOutsideSamples() {
        Step before = PlanetApproach.advance(State.idle(), new Sample(BINDING,
                PlanetTransformsTest.body(0, new WorldPoint(-220_000, -R + 1_000, 0), Rotation.IDENTITY),
                SPACE, WorldPoint.ORIGIN, true), 0);
        Step after = PlanetApproach.advance(before.state(), new Sample(BINDING,
                PlanetTransformsTest.body(1, new WorldPoint(220_000, -R + 1_000, 0), Rotation.IDENTITY),
                SPACE, WorldPoint.ORIGIN, true), 1);
        assertEquals(1, after.events().stream().filter(e -> e.kind() == Kind.CAPTURE).count());
        assertEquals(1, after.events().stream().filter(e -> e.kind() == Kind.RELEASE).count());
        assertTrue(after.events().stream().anyMatch(e -> e.region() == PlanetRegion.SURFACE));
        assertEquals(PlanetRegion.SPACE, after.state().region());
    }

    @Test
    void preparationHoldsFaceUntilOneMetreDominanceButAddressStaysCanonical() {
        Step x = PlanetApproach.advance(State.idle(), sample(new WorldPoint(R + 100, R + 99, 0), 0, true), 0);
        assertEquals(CubeFace.POS_X, x.state().heldFace().orElseThrow());
        Step almost = PlanetApproach.advance(x.state(), sample(new WorldPoint(R + 100, R + 100.5, 0), 1, true), 1);
        assertEquals(CubeFace.POS_X, almost.state().heldFace().orElseThrow());
        assertEquals(CubeFace.POS_Y, almost.state().address().orElseThrow().face());
        assertTrue(Math.abs(almost.state().address().orElseThrow().u()) <= R);
        Step changed = PlanetApproach.advance(almost.state(), sample(new WorldPoint(R + 100, R + 101, 0), 2, true), 2);
        assertEquals(CubeFace.POS_Y, changed.state().heldFace().orElseThrow());
        assertTrue(changed.events().stream().anyMatch(e -> e.kind() == Kind.CANCEL_PREPARATION));
    }

    @Test
    void airlessBodySkipsAtmosphereAndSurfaceWorldDoesNotAutomaticallyEnterAnApproach() {
        PlanetBinding airless = new PlanetBinding(EARTH, 1, OVERWORLD, R, 0, 0, 0);
        Step down = PlanetApproach.advance(State.idle(), new Sample(airless, PlanetTransformsTest.still(),
                SPACE, new WorldPoint(0, R + 100, 0), true), 0);
        assertTrue(down.events().stream().noneMatch(e -> e.region() == PlanetRegion.ATMOSPHERE));
        assertEquals(PlanetRegion.SURFACE, down.state().region());
        Step ground = PlanetApproach.advance(State.idle(), new Sample(BINDING, PlanetTransformsTest.still(),
                OVERWORLD, BINDING.chartCentre(CubeFace.POS_Y), true), 0);
        assertTrue(ground.events().isEmpty());
        assertFalse(ground.state().assisted());
    }

    @Test
    void everyIntermediateBoundaryHasExactly128MetresOfOutwardHysteresis() {
        for (double boundary : new double[] {512, 5_800, 23_200}) {
            Step inside = at(State.idle(), boundary - 1, 0);
            Step held = at(inside.state(), boundary + 127.999, 1);
            assertEquals(inside.state().region(), held.state().region());
            Step outside = at(held.state(), boundary + 128, 2);
            assertFalse(inside.state().region().equals(outside.state().region()));
            Step returned = at(outside.state(), boundary, 3);
            assertEquals(inside.state().region(), returned.state().region());
        }
    }

    @Test
    void revocationCancelsPreparationAndMalformedOrChangedStateIsRefused() {
        Step active = at(State.idle(), 100, 0);
        Step revoked = PlanetApproach.advance(active.state(), sample(new WorldPoint(0, R + 100, 0), 1, false), 1);
        assertEquals(List.of(Kind.CANCEL_PREPARATION, Kind.RELEASE), revoked.events().stream()
                .map(PlanetApproach.Event::kind).toList());
        assertFalse(revoked.state().assisted());
        assertThrows(UnsupportedOperationException.class, () -> revoked.events().clear());
        assertThrows(IllegalArgumentException.class, () -> new State(Optional.empty(), PlanetRegion.SPACE,
                Optional.of(CubeFace.POS_X), Optional.empty()));
        PlanetBinding changed = new PlanetBinding(EARTH, 2, OVERWORLD, R, 5_800, 0, 0);
        assertThrows(IllegalArgumentException.class, () -> PlanetApproach.advance(active.state(), new Sample(changed,
                PlanetTransformsTest.body(1, WorldPoint.ORIGIN, Rotation.IDENTITY), SPACE,
                new WorldPoint(0, R + 100, 0), true), 1));
        assertThrows(IllegalArgumentException.class, () -> PlanetApproach.advance(State.idle(),
                sample(new WorldPoint(0, R + 100, 0), 0, true), 1));
    }

    @Test
    void theSurfaceLegUsesTheSameBandsAndHysteresisAndReleasesPastTheCaptureHeight() {
        PlanetBinding earth = new PlanetBinding(EARTH, 1, OVERWORLD, R, 5_800, 0, 0);
        assertEquals(PlanetRegion.UPPER_ORBIT, PlanetApproach.surfaceRegion(earth, PlanetRegion.UPPER_ORBIT, 46_400));
        assertEquals(PlanetRegion.LOW_ORBIT, PlanetApproach.surfaceRegion(earth, PlanetRegion.UPPER_ORBIT, 23_200));
        assertEquals(PlanetRegion.ATMOSPHERE, PlanetApproach.surfaceRegion(earth, PlanetRegion.LOW_ORBIT, 5_800));
        assertEquals(PlanetRegion.SURFACE, PlanetApproach.surfaceRegion(earth, PlanetRegion.ATMOSPHERE, 0));
        // Climbing back out needs the 128 m hysteresis above each threshold, never the threshold itself.
        assertEquals(PlanetRegion.SURFACE, PlanetApproach.surfaceRegion(earth, PlanetRegion.SURFACE, 512 + 127));
        assertEquals(PlanetRegion.ATMOSPHERE, PlanetApproach.surfaceRegion(earth, PlanetRegion.SURFACE, 512 + 128));
        assertEquals(PlanetRegion.UPPER_ORBIT, PlanetApproach.surfaceRegion(earth, PlanetRegion.UPPER_ORBIT,
                46_400 + 127));
        assertEquals(PlanetRegion.SPACE, PlanetApproach.surfaceRegion(earth, PlanetRegion.UPPER_ORBIT, 46_528));
        // A fast hull crossing every band in one sample lands in the innermost one it reached.
        assertEquals(PlanetRegion.SURFACE, PlanetApproach.surfaceRegion(earth, PlanetRegion.UPPER_ORBIT, 10));
        assertEquals(PlanetRegion.SPACE, PlanetApproach.surfaceRegion(earth, PlanetRegion.SURFACE, 60_000));
        assertThrows(IllegalArgumentException.class,
                () -> PlanetApproach.surfaceRegion(earth, PlanetRegion.SPACE, 1_000));
        assertThrows(IllegalArgumentException.class,
                () -> PlanetApproach.surfaceRegion(earth, PlanetRegion.SURFACE, Double.NaN));
        PlanetBinding airless = new PlanetBinding(EARTH, 1, OVERWORLD, R, 0, 0, 0);
        assertEquals(PlanetRegion.SURFACE, PlanetApproach.surfaceRegion(airless, PlanetRegion.LOW_ORBIT, 100));
    }
}
