package dev.voidcraft.model.celestial;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.CoordinateSpace;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Registry coordinates, orbits, and the scaled projection into the space dimension.
 *
 * <p>Every assertion here is an exact value. That is the point of ADR-0025 D3 and D4: registry
 * arithmetic is integer arithmetic, and an orbit is a pure function whose answer a save file, a
 * second server, and a reconnecting client must all agree on to the metre.
 */
class CelestialGeometryTest {

    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private final SectorLayout layout = SectorLayout.standard();

    @Nested
    @DisplayName("celestial point")
    class Points {

        @Test
        @DisplayName("a point reports the celestial space, which is not client-only")
        void space() {
            assertEquals(CoordinateSpace.CELESTIAL, CelestialPoint.ORIGIN.space());
            assertEquals(CoordinateSpace.CELESTIAL, new CelestialOffset(0, 0, 0).space());
            assertTrue(!CoordinateSpace.CELESTIAL.isClientOnly());
        }

        @Test
        @DisplayName("differences across the whole bound are exact and never overflow")
        void differenceAtTheBound() {
            CelestialPoint low = new CelestialPoint(
                    -CelestialPoint.MAX_METRES, -CelestialPoint.MAX_METRES,
                    -CelestialPoint.MAX_METRES);
            CelestialPoint high = new CelestialPoint(
                    CelestialPoint.MAX_METRES, CelestialPoint.MAX_METRES,
                    CelestialPoint.MAX_METRES);
            CelestialOffset offset = high.minus(low);
            assertEquals(8_000_000_000_000_000_000L, offset.x());
            assertEquals(8_000_000_000_000_000_000L, offset.y());
            assertEquals(8_000_000_000_000_000_000L, offset.z());
            assertTrue(offset.x() > 0, "a wrapped subtraction would be negative");
        }

        @Test
        @DisplayName("the bound is what keeps that difference inside a long")
        void boundIsHalfOfLongRange() {
            assertTrue(CelestialPoint.MAX_METRES <= Long.MAX_VALUE / 2);
        }

        @Test
        @DisplayName("a component past the bound is refused where it is constructed")
        void outOfBoundRefused() {
            assertThrows(IllegalArgumentException.class,
                    () -> new CelestialPoint(CelestialPoint.MAX_METRES + 1, 0, 0));
            assertThrows(IllegalArgumentException.class,
                    () -> new CelestialPoint(0, -CelestialPoint.MAX_METRES - 1, 0));
        }

        @Test
        @DisplayName("displacement is exact, and a displacement past the bound is refused")
        void plusIsExactAndBounded() {
            CelestialPoint start = new CelestialPoint(1_000, -2_000, 3_000);
            assertEquals(new CelestialPoint(1_001, -1_995, 3_010),
                    start.plus(new CelestialOffset(1, 5, 10)));
            assertThrows(IllegalArgumentException.class,
                    () -> new CelestialPoint(CelestialPoint.MAX_METRES, 0, 0)
                            .plus(new CelestialOffset(1, 0, 0)));
        }

        @Test
        @DisplayName("a 3-4-5 separation measures exactly, and an astronomical one measures close")
        void distance() {
            assertEquals(5.0,
                    new CelestialPoint(3, 4, 0).distanceMetresTo(CelestialPoint.ORIGIN));
            double auMetres = 149_597_870_700.0;
            assertEquals(auMetres,
                    new CelestialPoint(149_597_870_700L, 0, 0)
                            .distanceMetresTo(CelestialPoint.ORIGIN));
        }

    }

    @Nested
    @DisplayName("orbits")
    class Orbits {

        private final OrbitElements flat = OrbitElements.flat(SOL, 100_000_000L, 1_000L, 0L);

        @Test
        @DisplayName("phase zero puts the body on +x, and a quarter period on +z")
        void quarterTurns() {
            assertEquals(new CelestialPoint(100_000_000L, 0, 0),
                    CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, flat, 0L));
            assertEquals(new CelestialPoint(0, 0, 100_000_000L),
                    CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, flat, 250L));
            assertEquals(new CelestialPoint(-100_000_000L, 0, 0),
                    CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, flat, 500L));
            assertEquals(new CelestialPoint(0, 0, -100_000_000L),
                    CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, flat, 750L));
        }

        @Test
        @DisplayName("the orbit closes: one period later is the same metre, a thousand times over")
        void periodicity() {
            CelestialPoint start = CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, flat, 37L);
            for (long revolution = 1; revolution <= 1_000; revolution++) {
                assertEquals(start, CelestialEphemeris.positionAt(
                        CelestialPoint.ORIGIN, flat, 37L + revolution * 1_000L),
                        "revolution " + revolution);
            }
        }

        @Test
        @DisplayName("evaluation is a pure function: the same inputs give the same bits")
        void deterministic() {
            for (long tick = 0; tick < 1_000; tick += 7) {
                assertEquals(CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, flat, tick),
                        CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, flat, tick));
            }
        }

        @Test
        @DisplayName("a negative tick lands inside the period instead of mirroring the orbit")
        void negativeTick() {
            assertEquals(CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, flat, 750L),
                    CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, flat, -250L));
        }

        @Test
        @DisplayName("the phase offset shifts the orbit by exactly that many ticks")
        void phaseShifts() {
            OrbitElements shifted = OrbitElements.flat(SOL, 100_000_000L, 1_000L, 250L);
            assertEquals(CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, flat, 250L),
                    CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, shifted, 0L));
        }

        @Test
        @DisplayName("the radius is preserved at every phase, so the orbit is a circle")
        void radiusIsPreserved() {
            for (long tick = 0; tick < 1_000; tick++) {
                double radius = CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, flat, tick)
                        .distanceMetresTo(CelestialPoint.ORIGIN);
                assertTrue(Math.abs(radius - 100_000_000.0) <= 1.0,
                        "tick " + tick + " radius " + radius);
            }
        }

        @Test
        @DisplayName("inclination tilts out of the plane and the node rotates within it")
        void inclinationAndNode() {
            // 1571 milliradians is the closest representable quarter turn and overshoots pi/2 by
            // 2.04e-4 rad, so a 1e8 m orbit lands 2 m short of the pole and 20 km off the plane.
            // Twenty kilometres sounds like a lot and is 2e-4 of the orbit: it is the angular
            // quantum this record chose, not an arithmetic error, and it is asserted exactly
            // rather than tolerated loosely so that changing the quantum has to change this line.
            OrbitElements polar = new OrbitElements(
                    SOL, 100_000_000L, 1_000L, 250L, OrbitElements.HALF_TURN_MILLIRADIANS / 2, 0);
            CelestialPoint tilted =
                    CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, polar, 0L);
            assertEquals(0L, tilted.x());
            assertEquals(-99_999_998L, tilted.y());
            assertEquals(-20_367L, tilted.z());

            OrbitElements rotated = new OrbitElements(
                    SOL, 100_000_000L, 1_000L, 0L, 0, OrbitElements.FULL_TURN_MILLIRADIANS / 4);
            CelestialPoint node = CelestialEphemeris.positionAt(CelestialPoint.ORIGIN, rotated, 0L);
            assertEquals(79_633L, node.x());
            assertEquals(0L, node.y());
            assertEquals(-99_999_968L, node.z());
        }


        @Test
        @DisplayName("an orbit is offset by its parent's position, exactly")
        void parentOffsets() {
            CelestialPoint parent = new CelestialPoint(1_000_000_000_000L, 5L, -7L);
            assertEquals(new CelestialPoint(1_000_100_000_000L, 5L, -7L),
                    CelestialEphemeris.positionAt(parent, flat, 0L));
        }

        @Test
        @DisplayName("rounding is symmetric about zero, not biased towards +infinity")
        void roundingIsSymmetric() {
            assertEquals(1L, CelestialEphemeris.roundHalfAwayFromZero(0.5));
            assertEquals(-1L, CelestialEphemeris.roundHalfAwayFromZero(-0.5));
            assertEquals(2L, CelestialEphemeris.roundHalfAwayFromZero(1.5));
            assertEquals(-2L, CelestialEphemeris.roundHalfAwayFromZero(-1.5));
            assertEquals(0L, CelestialEphemeris.roundHalfAwayFromZero(0.4));
            assertEquals(0L, CelestialEphemeris.roundHalfAwayFromZero(-0.4));
        }

        @Test
        @DisplayName("the largest double below a half rounds down, not up")
        void roundingDoesNotAddAHalf() {
            // (long) (0.49999999999999994 + 0.5) is 1: the sum rounds up to exactly 1.0. This is
            // the defect Math.round itself was fixed for in Java 7, and a review found it here.
            assertEquals(0L, CelestialEphemeris.roundHalfAwayFromZero(0.49999999999999994));
            assertEquals(0L, CelestialEphemeris.roundHalfAwayFromZero(-0.49999999999999994));
            assertEquals(1L, CelestialEphemeris.roundHalfAwayFromZero(1.4999999999999998));
        }

        @Test
        @DisplayName("a non-finite value is refused rather than saturating to a long")
        void roundingRefusesNonFinite() {
            assertThrows(IllegalArgumentException.class,
                    () -> CelestialEphemeris.roundHalfAwayFromZero(Double.NaN));
            assertThrows(IllegalArgumentException.class,
                    () -> CelestialEphemeris.roundHalfAwayFromZero(Double.POSITIVE_INFINITY));
        }

        @Test
        @DisplayName("every element range is enforced where the elements are built")
        void elementRanges() {
            assertThrows(IllegalArgumentException.class,
                    () -> OrbitElements.flat(SOL, 0L, 100L, 0L));
            assertThrows(IllegalArgumentException.class,
                    () -> OrbitElements.flat(SOL, OrbitElements.MAX_RADIUS_METRES + 1, 100L, 0L));
            assertThrows(IllegalArgumentException.class,
                    () -> OrbitElements.flat(SOL, 100L, 0L, 0L));
            assertThrows(IllegalArgumentException.class,
                    () -> OrbitElements.flat(SOL, 100L, 100L, 100L));
            assertThrows(IllegalArgumentException.class,
                    () -> new OrbitElements(SOL, 100L, 100L, 0L, -1, 0));
            assertThrows(IllegalArgumentException.class,
                    () -> new OrbitElements(
                            SOL, 100L, 100L, 0L, OrbitElements.HALF_TURN_MILLIRADIANS + 1, 0));
            assertThrows(IllegalArgumentException.class,
                    () -> new OrbitElements(
                            SOL, 100L, 100L, 0L, 0, OrbitElements.FULL_TURN_MILLIRADIANS + 1));
        }
    }

    @Nested
    @DisplayName("bodies")
    class Bodies {

        @Test
        @DisplayName("a body has exactly one of an orbit and a fixed position")
        void exactlyOnePosition() {
            assertTrue(CelestialBody
                    .anchored(SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L)
                    .isAnchored());
            assertTrue(!CelestialBody.orbiting(EARTH, CelestialKind.PLANET, SOL,
                    OrbitElements.flat(SOL, 1_000L, 10L, 0L), 6_371_000L).isAnchored());
            assertThrows(IllegalArgumentException.class, () -> new CelestialBody(
                    EARTH, CelestialKind.PLANET, SOL,
                    Optional.of(OrbitElements.flat(SOL, 1_000L, 10L, 0L)),
                    Optional.of(CelestialPoint.ORIGIN), 1L));
            assertThrows(IllegalArgumentException.class, () -> new CelestialBody(
                    EARTH, CelestialKind.PLANET, SOL, Optional.empty(), Optional.empty(), 1L));
        }

        @Test
        @DisplayName("a body cannot orbit itself")
        void noSelfOrbit() {
            assertThrows(IllegalArgumentException.class, () -> CelestialBody.orbiting(
                    EARTH, CelestialKind.PLANET, SOL,
                    OrbitElements.flat(EARTH, 1_000L, 10L, 0L), 1L));
        }

        @Test
        @DisplayName("a radius past the supergiant bound is refused")
        void radiusBound() {
            assertThrows(IllegalArgumentException.class, () -> CelestialBody.anchored(
                    SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN,
                    CelestialBody.MAX_RADIUS_METRES + 1));
            assertThrows(IllegalArgumentException.class, () -> CelestialBody.anchored(
                    SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, -1L));
        }
    }

    @Nested
    @DisplayName("system projection")
    class Projection {

        private final SystemDescriptor system = new SystemDescriptor(
                SOL, CelestialPoint.ORIGIN, new SectorIndex(1, 0, -2), 100_000L);

        @Test
        @DisplayName("the system origin lands exactly on its anchor sector's centre")
        void originIsTheAnchorCentre() {
            assertEquals(new WorldPoint(1_000_000, 0, -2_000_000),
                    system.worldPointOf(CelestialPoint.ORIGIN, layout).orElseThrow());
        }

        @Test
        @DisplayName("one au at 1:100000 is 1.496e6 world metres — a real flight, not a cutscene")
        void compressionIsPlayable() {
            WorldPoint earth = system
                    .worldPointOf(new CelestialPoint(149_597_870_700L, 0, 0), layout)
                    .orElseThrow();
            assertEquals(1_000_000.0 + 1_495_978.707, earth.x(), 1.0e-6);
            assertEquals(0.0, earth.y());
            assertEquals(-2_000_000.0, earth.z());
        }

        @Test
        @DisplayName("a projection outside the envelope is refused, never clamped")
        void extentRefused() {
            assertEquals(SpaceFaultCode.SYSTEM_EXTENT_EXCEEDED,
                    system.worldPointOf(new CelestialPoint(1_000_000_000_000_000L, 0, 0), layout)
                            .fault().orElseThrow().code());
        }

        @Test
        @DisplayName("world to registry quantises to the scale factor, and says so")
        void inverseQuantises() {
            CelestialPoint back = system
                    .celestialPointOf(new WorldPoint(1_000_001, 0, -2_000_000), layout)
                    .orElseThrow();
            assertEquals(new CelestialPoint(100_000L, 0, 0), back);
        }

        @Test
        @DisplayName("registry to world and back is exact on multiples of the scale factor")
        void roundTripOnTheQuantum() {
            CelestialPoint exact = new CelestialPoint(149_597_800_000L, 0, 300_000L);
            WorldPoint world = system.worldPointOf(exact, layout).orElseThrow();
            assertEquals(exact, system.celestialPointOf(world, layout).orElseThrow());
        }

        @Test
        @DisplayName("a world coordinate a hair under half a quantum does not round up")
        void inverseDoesNotAddAHalf() {
            SystemDescriptor unscaled = new SystemDescriptor(
                    SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 1L);
            assertEquals(0L, unscaled
                    .celestialPointOf(new WorldPoint(0.49999999999999994, 0, 0), layout)
                    .orElseThrow().x());
        }

        @Test
        @DisplayName("the inverse rounds symmetrically about the anchor")
        void inverseIsSymmetric() {
            long plus = system
                    .celestialPointOf(new WorldPoint(1_000_000.000005, 0, -2_000_000), layout)
                    .orElseThrow().x();
            long minus = system
                    .celestialPointOf(new WorldPoint(999_999.999995, 0, -2_000_000), layout)
                    .orElseThrow().x();
            assertEquals(1L, plus);
            assertEquals(-1L, minus);
        }

        @Test
        @DisplayName("a world point outside the envelope has no registry position")
        void outsideEnvelopeRefused() {
            assertEquals(SpaceFaultCode.OUTSIDE_ENVELOPE,
                    system.celestialPointOf(new WorldPoint(20_000_000, 0, 0), layout)
                            .fault().orElseThrow().code());
        }

        @Test
        @DisplayName("an anchor sector the layout does not have is refused in both directions")
        void unknownAnchorRefused() {
            SystemDescriptor stray = new SystemDescriptor(
                    SOL, CelestialPoint.ORIGIN, new SectorIndex(99, 0, 0), 1L);
            assertEquals(SpaceFaultCode.OUTSIDE_ENVELOPE,
                    stray.worldPointOf(CelestialPoint.ORIGIN, layout)
                            .fault().orElseThrow().code());
            assertEquals(SpaceFaultCode.OUTSIDE_ENVELOPE,
                    stray.celestialPointOf(WorldPoint.ORIGIN, layout)
                            .fault().orElseThrow().code());
        }

        @Test
        @DisplayName("the scale factor's range is enforced where the system is described")
        void scaleRange() {
            assertThrows(IllegalArgumentException.class, () -> new SystemDescriptor(
                    SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 0L));
            assertThrows(IllegalArgumentException.class, () -> new SystemDescriptor(
                    SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN,
                    SystemDescriptor.MAX_METRES_PER_WORLD_METRE + 1));
        }

        @Test
        @DisplayName("the largest scale over the whole envelope stays inside the registry bound")
        void largestScaleCannotOverflowTheRegistry() {
            SystemDescriptor widest = new SystemDescriptor(
                    SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN,
                    SystemDescriptor.MAX_METRES_PER_WORLD_METRE);
            CelestialPoint far = widest
                    .celestialPointOf(new WorldPoint(6_499_999, 0, 0), layout).orElseThrow();
            assertEquals(6_499_999_000_000_000L, far.x());
            assertTrue(CelestialPoint.isInBound(far.x()));
        }
    }

    @Nested
    @DisplayName("level of detail")
    class Lod {

        private final LodPolicy policy = LodPolicy.standard();

        @Test
        @DisplayName("the ladder is chosen by apparent size, with strictly increasing thresholds")
        void ladder() {
            assertEquals(Optional.empty(), policy.lodFor(1.0e-6));
            assertEquals(Optional.of(SpaceLod.IMPOSTOR), policy.lodFor(2.0e-5));
            assertEquals(Optional.of(SpaceLod.IMPOSTOR), policy.lodFor(9.9e-4));
            assertEquals(Optional.of(SpaceLod.SHELL), policy.lodFor(1.0e-3));
            assertEquals(Optional.of(SpaceLod.SHELL), policy.lodFor(1.9e-2));
            assertEquals(Optional.of(SpaceLod.NEAR_FIELD), policy.lodFor(2.0e-2));
            assertEquals(Optional.of(SpaceLod.NEAR_FIELD), policy.lodFor(1.0));
        }

        @Test
        @DisplayName("the ladder is pinned by name: size alone gives three levels, and only realization gives the "
                + "fourth")
        void noLevelMeansLoaded() {
            // A review deleted SIMULATED when nothing could produce it. It returned in Issue #38 slice 2 with
            // ContentInterest, which assigns it to an object that stands as blocks. Pinning the set by name is
            // what would catch another constant arriving without a producer.
            assertEquals(List.of("IMPOSTOR", "SHELL", "NEAR_FIELD", "SIMULATED"),
                    java.util.Arrays.stream(SpaceLod.values()).map(Enum::name).toList());
            for (double angle = 1.0e-6; angle < 3.0; angle *= 1.1) {
                Optional<SpaceLod> level = policy.lodFor(angle);
                assertTrue(level.isEmpty() || level.get() != SpaceLod.SIMULATED,
                        "an angular size alone must never mean the object is blocks: " + angle);
            }
        }

        @Test
        @DisplayName("a degenerate radius falls to invisible rather than to a level")
        void nanIsInvisible() {
            assertEquals(Optional.empty(), policy.lodFor(Double.NaN));
            assertEquals(Optional.empty(), policy.lodFor(-1.0));
        }

        @Test
        @DisplayName("thresholds must strictly increase and the cap must be bounded")
        void policyRanges() {
            assertThrows(IllegalArgumentException.class,
                    () -> new LodPolicy(1.0e-3, 1.0e-3, 2.0e-2, 8));
            assertThrows(IllegalArgumentException.class,
                    () -> new LodPolicy(1.0e-5, 2.0e-2, 1.0e-3, 8));
            assertThrows(IllegalArgumentException.class,
                    () -> new LodPolicy(1.0e-5, 1.0e-3, 2.0e-2, 0));
            assertThrows(IllegalArgumentException.class, () -> new LodPolicy(
                    1.0e-5, 1.0e-3, 2.0e-2, LodPolicy.MAX_PROJECTED_BODIES + 1));
        }
    }
}
