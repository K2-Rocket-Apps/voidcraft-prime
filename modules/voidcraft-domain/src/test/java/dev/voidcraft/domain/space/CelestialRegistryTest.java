package dev.voidcraft.domain.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The celestial registry: validation on the way in, exact positions on the way out, and a load
 * path that survives a reference its content no longer defines.
 */
class CelestialRegistryTest {

    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final CelestialKey LUNA = new CelestialKey("voidcraft", "sol/luna");
    private static final CelestialKey DEEP = new CelestialKey("voidcraft", "sol/deep");
    private static final CelestialKey OTHER = new CelestialKey("voidcraft", "alpha");
    private static final SectorLayout LAYOUT = SectorLayout.standard();

    private CelestialRegistry registry;

    private static SystemDescriptor solSystem() {
        return new SystemDescriptor(SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L);
    }

    private static CelestialBody star() {
        return CelestialBody.anchored(
                SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L);
    }

    private static CelestialBody earth() {
        return CelestialBody.orbiting(EARTH, CelestialKind.PLANET, SOL,
                OrbitElements.flat(SOL, 149_597_870_700L, 24_000L, 0L), 6_371_000L);
    }

    private static CelestialBody luna() {
        return CelestialBody.orbiting(LUNA, CelestialKind.MOON, SOL,
                OrbitElements.flat(EARTH, 384_400_000L, 2_000L, 0L), 1_737_000L);
    }

    @BeforeEach
    void setUp() {
        registry = new CelestialRegistry(RegistryLimits.standard());
    }

    @Nested
    @DisplayName("export")
    class Export {

        @Test
        @DisplayName("systems() and bodies() return what was admitted, in admission order, for a save")
        void exportsAdmittedContent() {
            registry.defineSystem(solSystem());
            registry.addBody(star());
            registry.addBody(earth());
            assertEquals(List.of(solSystem()), registry.systems());
            assertEquals(List.of(star(), earth()), registry.bodies());
        }

        @Test
        @DisplayName("a quarantined body is not in bodies(), so a save adds quarantinedBodies() itself")
        void quarantineIsSeparate() {
            registry.load(List.of(solSystem()), List.of(star(), luna()));
            assertEquals(List.of(star()), registry.bodies());
            assertEquals(List.of(luna()), registry.quarantinedBodies());
        }

        @Test
        @DisplayName("the exports are copies: mutating one cannot reach the registry")
        void exportsAreCopies() {
            registry.defineSystem(solSystem());
            registry.addBody(star());
            assertThrows(UnsupportedOperationException.class, () -> registry.bodies().clear());
            assertThrows(UnsupportedOperationException.class, () -> registry.systems().clear());
        }
    }

    @Nested
    @DisplayName("replicable keys")
    class ReplicableKeys {

        private final CelestialKey longPath =
                new CelestialKey("voidcraft", "sol/" + "x".repeat(CelestialKey.MAX_REPLICABLE_PART_CHARS));
        private final CelestialKey nonAscii = new CelestialKey("voidcraft", "sol/\u00e9ta");

        @Test
        @DisplayName("a key the sky wire cannot carry is refused at registration, not at the first send")
        void refusedAtRegistration() {
            // The sky codec refuses an over-long or non-ASCII key part. A review found the registry
            // admitting one, persisting it, and every sky send near it throwing on the server thread
            // after every restart.
            registry.defineSystem(solSystem());
            registry.addBody(star());
            assertEquals(SpaceFaultCode.KEY_NOT_REPLICABLE,
                    registry.addBody(CelestialBody.orbiting(longPath, CelestialKind.PLANET, SOL,
                            OrbitElements.flat(SOL, 149_597_870_700L, 24_000L, 0L), 6_371_000L))
                            .fault().orElseThrow().code());
            assertEquals(SpaceFaultCode.KEY_NOT_REPLICABLE,
                    registry.defineSystem(new SystemDescriptor(nonAscii, CelestialPoint.ORIGIN,
                            new SectorIndex(1, 0, 0), 100_000L)).fault().orElseThrow().code());
            assertTrue(new CelestialKey("voidcraft",
                    "p".repeat(CelestialKey.MAX_REPLICABLE_PART_CHARS)).isReplicable());
        }

        @Test
        @DisplayName("at load the same key is quarantined and held, so the file keeps it for repair")
        void quarantinedAtLoad() {
            CelestialBody bad = CelestialBody.orbiting(longPath, CelestialKind.PLANET, SOL,
                    OrbitElements.flat(SOL, 149_597_870_700L, 24_000L, 0L), 6_371_000L);
            RegistryLoadReport report = registry.load(List.of(solSystem()), List.of(star(), bad));
            assertEquals(SpaceFaultCode.KEY_NOT_REPLICABLE, report.quarantined().get(longPath).code());
            assertEquals(List.of(bad), registry.quarantinedBodies());
        }
    }

    @Nested
    @DisplayName("refused systems")
    class RefusedSystems {

        @Test
        @DisplayName("a system refused at load is held, so the next save does not delete it")
        void refusedSystemIsHeld() {
            // The same failure ADR-0025 D8 fixed for bodies: a world with more systems than a later,
            // lower cap would otherwise lose the excess on its first save.
            CelestialRegistry small = new CelestialRegistry(new RegistryLimits(1, 8, 4));
            SystemDescriptor other = new SystemDescriptor(
                    OTHER, CelestialPoint.ORIGIN, new SectorIndex(3, 0, 0), 100_000L);
            RegistryLoadReport report = small.load(List.of(solSystem(), other), List.of(star()));
            assertEquals(SpaceFaultCode.REGISTRY_FULL, report.refusedSystems().get(OTHER).code());
            assertEquals(List.of(solSystem()), small.systems());
            assertEquals(List.of(other), small.refusedSystems());
        }
    }

    @Nested
    @DisplayName("registration")
    class Registration {

        @Test
        @DisplayName("a system, a star, a planet, and a moon all admit and index")
        void happyPath() {
            assertTrue(registry.defineSystem(solSystem()).isAvailable());
            assertTrue(registry.addBody(star()).isAvailable());
            assertTrue(registry.addBody(earth()).isAvailable());
            assertTrue(registry.addBody(luna()).isAvailable());
            assertEquals(1, registry.systemCount());
            assertEquals(3, registry.bodyCount());
            assertEquals(List.of(SOL, EARTH, LUNA), registry.bodiesOf(SOL).orElseThrow());
        }

        @Test
        @DisplayName("the revision moves on every accepted mutation and only on those")
        void revisionTracksMutations() {
            long start = registry.revision();
            registry.defineSystem(solSystem());
            registry.addBody(star());
            assertEquals(start + 2, registry.revision());
            registry.addBody(star());
            assertEquals(start + 2, registry.revision(), "a refusal must not bump the revision");
        }

        @Test
        @DisplayName("a body in an undefined system is refused")
        void unknownSystem() {
            assertEquals(SpaceFaultCode.UNKNOWN_SYSTEM,
                    registry.addBody(star()).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("a duplicate system or body key is refused rather than replacing silently")
        void duplicates() {
            registry.defineSystem(solSystem());
            assertEquals(SpaceFaultCode.DUPLICATE_KEY,
                    registry.defineSystem(solSystem()).fault().orElseThrow().code());
            registry.addBody(star());
            assertEquals(SpaceFaultCode.DUPLICATE_KEY,
                    registry.addBody(star()).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("an orbit whose parent is not registered yet is refused")
        void missingParent() {
            registry.defineSystem(solSystem());
            assertEquals(SpaceFaultCode.ORBIT_PARENT_MISSING,
                    registry.addBody(earth()).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("an orbit around a parent in another system is refused")
        void crossSystemParent() {
            registry.defineSystem(solSystem());
            registry.defineSystem(new SystemDescriptor(
                    OTHER, new CelestialPoint(1_000_000_000_000_000L, 0, 0),
                    new SectorIndex(2, 0, 0), 100_000L));
            registry.addBody(star());
            CelestialBody stray = CelestialBody.orbiting(
                    new CelestialKey("voidcraft", "alpha/b"), CelestialKind.PLANET, OTHER,
                    OrbitElements.flat(SOL, 1_000_000L, 100L, 0L), 1_000L);
            assertEquals(SpaceFaultCode.ORBIT_PARENT_MISSING,
                    registry.addBody(stray).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("a chain deeper than the configured depth is refused")
        void depthBound() {
            CelestialRegistry shallow =
                    new CelestialRegistry(new RegistryLimits(4, 16, 2));
            shallow.defineSystem(solSystem());
            shallow.addBody(star());
            assertTrue(shallow.addBody(earth()).isAvailable(), "star then planet is depth two");
            assertEquals(SpaceFaultCode.ORBIT_TOO_DEEP,
                    shallow.addBody(luna()).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("an orbit that would reach past the registry bound is refused")
        void registryBound() {
            registry.defineSystem(new SystemDescriptor(
                    SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L));
            registry.addBody(CelestialBody.anchored(SOL, CelestialKind.STAR, SOL,
                    new CelestialPoint(CelestialPoint.MAX_METRES - 1_000L, 0, 0), 1_000L));
            CelestialBody tooWide = CelestialBody.orbiting(DEEP, CelestialKind.PLANET, SOL,
                    OrbitElements.flat(SOL, OrbitElements.MAX_RADIUS_METRES, 100L, 0L), 1_000L);
            assertEquals(SpaceFaultCode.SYSTEM_EXTENT_EXCEEDED,
                    registry.addBody(tooWide).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("a broken reference is reported ahead of a full registry")
        void referenceBeatsCapacity() {
            // A review found the opposite order: a dangling parent offered to a full registry was
            // quarantined as REGISTRY_FULL, so raising the cap would not have fixed it.
            CelestialRegistry tiny = new CelestialRegistry(new RegistryLimits(1, 1, 4));
            tiny.defineSystem(solSystem());
            tiny.addBody(star());
            assertEquals(SpaceFaultCode.ORBIT_PARENT_MISSING,
                    tiny.addBody(luna()).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("the body capacity is enforced")
        void capacity() {
            CelestialRegistry tiny = new CelestialRegistry(new RegistryLimits(1, 1, 4));
            tiny.defineSystem(solSystem());
            assertTrue(tiny.addBody(star()).isAvailable());
            assertEquals(SpaceFaultCode.REGISTRY_FULL,
                    tiny.addBody(CelestialBody.anchored(DEEP, CelestialKind.WAYPOINT, SOL,
                            CelestialPoint.ORIGIN, 1L)).fault().orElseThrow().code());
            assertEquals(SpaceFaultCode.REGISTRY_FULL,
                    tiny.defineSystem(new SystemDescriptor(
                            OTHER, CelestialPoint.ORIGIN, new SectorIndex(1, 0, 0), 1L))
                            .fault().orElseThrow().code());
        }
    }

    @Nested
    @DisplayName("positions")
    class Positions {

        @BeforeEach
        void populate() {
            registry.defineSystem(solSystem());
            registry.addBody(star());
            registry.addBody(earth());
            registry.addBody(luna());
        }

        @Test
        @DisplayName("an anchored body does not move with the tick")
        void anchoredIsFixed() {
            assertEquals(CelestialPoint.ORIGIN, registry.positionOf(SOL, 0L).orElseThrow());
            assertEquals(CelestialPoint.ORIGIN, registry.positionOf(SOL, 9_999L).orElseThrow());
        }

        @Test
        @DisplayName("a moon's position is its parent's plus its own orbit, exactly")
        void chainedPosition() {
            CelestialPoint earthAt = registry.positionOf(EARTH, 500L).orElseThrow();
            CelestialPoint lunaAt = registry.positionOf(LUNA, 500L).orElseThrow();
            assertEquals(384_400_000.0, lunaAt.distanceMetresTo(earthAt), 1.0);
        }

        @Test
        @DisplayName("the per-tick memo returns the same value and is discarded across ticks")
        void memo() {
            CelestialPoint first = registry.positionOf(LUNA, 100L).orElseThrow();
            assertEquals(first, registry.positionOf(LUNA, 100L).orElseThrow());
            assertEquals(first, registry.positionOf(LUNA, 100L).orElseThrow());
            CelestialPoint later = registry.positionOf(LUNA, 101L).orElseThrow();
            assertFalse(first.equals(later), "a moving body must move between ticks");
            assertEquals(first, registry.positionOf(LUNA, 100L).orElseThrow(),
                    "going back to the earlier tick must give the earlier answer");
        }

        @Test
        @DisplayName("a mutation discards the memo, so a new body is never read as stale")
        void mutationInvalidatesTheMemo() {
            CelestialPoint before = registry.positionOf(EARTH, 100L).orElseThrow();
            registry.addBody(CelestialBody.anchored(
                    DEEP, CelestialKind.WAYPOINT, SOL, new CelestialPoint(7L, 8L, 9L), 0L));
            assertEquals(new CelestialPoint(7L, 8L, 9L),
                    registry.positionOf(DEEP, 100L).orElseThrow());
            assertEquals(before, registry.positionOf(EARTH, 100L).orElseThrow());
        }

        @Test
        @DisplayName("an unknown body has no position")
        void unknownBody() {
            assertEquals(SpaceFaultCode.UNKNOWN_BODY,
                    registry.positionOf(DEEP, 0L).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("a world position is the registry position through the system's scale")
        void worldPosition() {
            WorldPoint earthAt = registry.worldPositionOf(EARTH, 0L, LAYOUT).orElseThrow();
            assertEquals(1_495_978.707, earthAt.x(), 1.0e-6);
            assertEquals(0.0, earthAt.y());
            assertEquals(0.0, earthAt.z(), 1.0e-6);
        }

        @Test
        @DisplayName("a body whose projection leaves the envelope reports the extent fault")
        void worldPositionOutsideEnvelope() {
            CelestialRegistry wide = new CelestialRegistry(RegistryLimits.standard());
            wide.defineSystem(new SystemDescriptor(
                    SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 1L));
            wide.addBody(star());
            wide.addBody(earth());
            assertEquals(SpaceFaultCode.SYSTEM_EXTENT_EXCEEDED,
                    wide.worldPositionOf(EARTH, 0L, LAYOUT).fault().orElseThrow().code());
        }
    }

    @Nested
    @DisplayName("load and recovery")
    class Load {

        @Test
        @DisplayName("a file in any order loads, because parents are admitted in passes")
        void outOfOrderLoad() {
            RegistryLoadReport report = registry.load(
                    List.of(solSystem()), List.of(luna(), earth(), star()));
            assertEquals(1, report.systemsAccepted());
            assertEquals(3, report.bodiesAccepted());
            assertTrue(report.isClean());
            assertEquals(3, registry.bodyCount());
        }

        @Test
        @DisplayName("a body whose parent the content no longer defines is quarantined, not dropped")
        void danglingReferenceIsQuarantined() {
            RegistryLoadReport report =
                    registry.load(List.of(solSystem()), List.of(star(), luna()));
            assertEquals(1, report.bodiesAccepted());
            assertFalse(report.isClean());
            assertEquals(List.of(LUNA), report.quarantinedKeys());
            assertEquals(SpaceFaultCode.ORBIT_PARENT_MISSING,
                    report.quarantined().get(LUNA).code());
            assertEquals(SpaceFaultCode.ORBIT_PARENT_MISSING,
                    registry.quarantined().get(LUNA).code());
            assertEquals(SpaceFaultCode.UNKNOWN_BODY,
                    registry.positionOf(LUNA, 0L).fault().orElseThrow().code(),
                    "a quarantined body must not answer queries");
        }

        @Test
        @DisplayName("a persisted cycle quarantines every member instead of hanging")
        void cycleIsQuarantined() {
            CelestialKey left = new CelestialKey("voidcraft", "sol/left");
            CelestialKey right = new CelestialKey("voidcraft", "sol/right");
            CelestialBody leftBody = CelestialBody.orbiting(left, CelestialKind.PLANET, SOL,
                    OrbitElements.flat(right, 1_000_000L, 100L, 0L), 1_000L);
            CelestialBody rightBody = CelestialBody.orbiting(right, CelestialKind.PLANET, SOL,
                    OrbitElements.flat(left, 1_000_000L, 100L, 0L), 1_000L);
            RegistryLoadReport report =
                    registry.load(List.of(solSystem()), List.of(star(), leftBody, rightBody));
            assertEquals(1, report.bodiesAccepted());
            assertEquals(List.of(left, right), report.quarantinedKeys());
        }

        @Test
        @DisplayName("a quarantined body is held, so a save can write back what it could not admit")
        void quarantineHoldsTheBody() {
            registry.load(List.of(solSystem()), List.of(star(), luna()));
            assertEquals(List.of(luna()), registry.quarantinedBodies(),
                    "keeping only the key would delete the body on the next save");
        }

        @Test
        @DisplayName("a refused system is reported, not silently dropped with its bodies")
        void refusedSystemIsReported() {
            CelestialRegistry tiny = new CelestialRegistry(new RegistryLimits(1, 16, 4));
            SystemDescriptor second = new SystemDescriptor(
                    OTHER, new CelestialPoint(1_000_000_000_000_000L, 0, 0),
                    new SectorIndex(2, 0, 0), 100_000L);
            CelestialBody otherStar = CelestialBody.anchored(
                    OTHER, CelestialKind.STAR, OTHER,
                    new CelestialPoint(1_000_000_000_000_000L, 0, 0), 696_000_000L);
            RegistryLoadReport report =
                    tiny.load(List.of(solSystem(), second), List.of(star(), otherStar));
            assertEquals(1, report.systemsAccepted());
            assertEquals(SpaceFaultCode.REGISTRY_FULL,
                    report.refusedSystems().get(OTHER).code());
            assertEquals(List.of(OTHER), report.quarantinedKeys());
            assertTrue(!report.isClean());
        }

        @Test
        @DisplayName("repairing a reference re-admits the body and clears its quarantine")
        void repair() {
            registry.load(List.of(solSystem()), List.of(star(), luna()));
            assertTrue(registry.addBody(earth()).isAvailable());
            assertTrue(registry.addBody(luna()).isAvailable());
            assertTrue(registry.quarantined().isEmpty());
            assertTrue(registry.positionOf(LUNA, 0L).isAvailable());
        }
    }

    @Nested
    @DisplayName("reload")
    class Reload {

        @Test
        @DisplayName("reload replaces the content and the revision only ever grows")
        void replacesContent() {
            registry.defineSystem(solSystem());
            registry.addBody(star());
            long first = registry.revision();
            RegistryLoadReport report = registry.reload(List.of(solSystem()), List.of(star(), earth()));
            assertEquals(2, registry.bodyCount());
            assertEquals(2, report.bodiesAccepted());
            assertTrue(registry.revision() > first);
            long second = registry.revision();
            registry.reload(List.of(solSystem()), List.of());
            assertEquals(0, registry.bodyCount());
            assertEquals(1, registry.systemCount());
            assertTrue(registry.revision() > second);
        }

        @Test
        @DisplayName("positions after a reload equal a fresh registry's, and the old memo is gone")
        void positionsMatchAFreshRegistry() {
            registry.defineSystem(solSystem());
            registry.addBody(star());
            registry.addBody(earth());
            registry.positionOf(EARTH, 100L);
            registry.reload(List.of(solSystem()), List.of(star(), earth()));
            CelestialRegistry fresh = new CelestialRegistry(RegistryLimits.standard());
            fresh.load(List.of(solSystem()), List.of(star(), earth()));
            assertEquals(fresh.positionOf(EARTH, 100L).orElseThrow(), registry.positionOf(EARTH, 100L).orElseThrow());
            assertEquals(fresh.worldPositionOf(EARTH, 100L, LAYOUT).orElseThrow(),
                    registry.worldPositionOf(EARTH, 100L, LAYOUT).orElseThrow());
        }

        @Test
        @DisplayName("quarantined bodies and refused systems of the earlier load are not carried over")
        void clearsQuarantine() {
            registry.load(List.of(solSystem()), List.of(luna()));
            assertEquals(1, registry.quarantined().size());
            registry.reload(List.of(solSystem()), List.of(star(), earth(), luna()));
            assertTrue(registry.quarantined().isEmpty());
            assertTrue(registry.refusedSystems().isEmpty());
            assertEquals(3, registry.bodyCount());
        }

        @Test
        @DisplayName("the sector index follows the reload")
        void indexFollows() {
            registry.defineSystem(solSystem());
            registry.reload(List.of(), List.of());
            assertTrue(registry.systemsAnchoredIn(SectorIndex.ORIGIN).isEmpty());
            registry.reload(List.of(solSystem()), List.of());
            assertEquals(List.of(SOL), registry.systemsAnchoredIn(SectorIndex.ORIGIN));
        }
    }
}
