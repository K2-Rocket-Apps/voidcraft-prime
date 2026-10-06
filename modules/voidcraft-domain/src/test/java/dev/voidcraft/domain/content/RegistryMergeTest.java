package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.space.SectorIndex;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D3: the pack is applied on every boot, keys it declares win, and nothing that exists only
 * in the saved registry is deleted by an upgrade.
 */
class RegistryMergeTest {

    private static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");
    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final CelestialKey MARS = new CelestialKey("voidcraft", "sol/mars");
    private static final CelestialKey LEGACY = new CelestialKey("voidcraft", "sol/legacy");
    private static final CelestialKey LEGACY_SYSTEM = new CelestialKey("voidcraft", "legacy_system");

    private static SystemDescriptor system(CelestialKey key, long scale) {
        return new SystemDescriptor(key, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, scale);
    }

    private static CelestialBody star() {
        return CelestialBody.anchored(SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L);
    }

    private static CelestialBody planet(CelestialKey key, long orbit, long radius) {
        return CelestialBody.orbiting(key, CelestialKind.PLANET, SOL, OrbitElements.flat(SOL, orbit, 24_000L, 0L),
                radius);
    }

    @Test
    @DisplayName("the pack wins on a shared key, for systems and for bodies")
    void packWins() {
        CelestialBody savedEarth = planet(EARTH, 149_597_870_700L, 6_000_000L);
        CelestialBody packEarth = planet(EARTH, 149_597_870_700L, 6_371_000L);
        RegistryMerge.Merged merged = RegistryMerge.merge(
                List.of(system(SOL, 50_000L)), List.of(star(), savedEarth),
                List.of(system(SOL, 100_000L)), List.of(star(), packEarth));
        assertEquals(List.of(system(SOL, 100_000L)), merged.systems());
        assertEquals(List.of(star(), packEarth), merged.bodies());
    }

    @Test
    @DisplayName("saved-only systems and bodies survive, after the pack's, in saved order")
    void savedOnlySurvive() {
        CelestialBody legacy = planet(LEGACY, 100_000_000_000L, 1_000_000L);
        CelestialBody extra = CelestialBody.anchored(
                new CelestialKey("voidcraft", "legacy_beacon"), CelestialKind.WAYPOINT, LEGACY_SYSTEM,
                new CelestialPoint(1, 2, 3), 0L);
        RegistryMerge.Merged merged = RegistryMerge.merge(
                List.of(system(SOL, 100_000L), system(LEGACY_SYSTEM, 10L)), List.of(star(), legacy, extra),
                List.of(system(SOL, 100_000L)), List.of(star(), planet(MARS, 227_939_200_000L, 3_389_500L)));
        assertEquals(List.of(system(SOL, 100_000L), system(LEGACY_SYSTEM, 10L)), merged.systems());
        assertEquals(List.of(star(), planet(MARS, 227_939_200_000L, 3_389_500L), legacy, extra), merged.bodies());
    }

    @Test
    @DisplayName("an empty pack returns the saved content unchanged")
    void emptyPack() {
        List<SystemDescriptor> systems = List.of(system(SOL, 100_000L));
        List<CelestialBody> bodies = List.of(star(), planet(EARTH, 149_597_870_700L, 6_371_000L));
        RegistryMerge.Merged merged = RegistryMerge.merge(systems, bodies, List.of(), List.of());
        assertEquals(systems, merged.systems());
        assertEquals(bodies, merged.bodies());
    }

    @Test
    @DisplayName("an empty save returns the pack")
    void emptySave() {
        List<SystemDescriptor> systems = List.of(system(SOL, 100_000L));
        List<CelestialBody> bodies = List.of(star());
        RegistryMerge.Merged merged = RegistryMerge.merge(List.of(), List.of(), systems, bodies);
        assertEquals(systems, merged.systems());
        assertEquals(bodies, merged.bodies());
    }

    @Test
    @DisplayName("a key repeated inside the saved content or inside the pack keeps its first occurrence")
    void firstOccurrenceWithinOneSide() {
        CelestialBody first = planet(EARTH, 149_597_870_700L, 1L);
        CelestialBody second = planet(EARTH, 149_597_870_700L, 2L);
        RegistryMerge.Merged packSide = RegistryMerge.merge(List.of(), List.of(), List.of(system(SOL, 1L)),
                List.of(first, second));
        assertEquals(List.of(first), packSide.bodies());
        RegistryMerge.Merged savedSide = RegistryMerge.merge(List.of(system(SOL, 1L)), List.of(first, second),
                List.of(), List.of());
        assertEquals(List.of(first), savedSide.bodies());
    }
}
