package dev.voidcraft.replication.space;

import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialPoint;
import dev.voidcraft.model.celestial.OrbitElements;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.space.SectorIndex;
import java.util.List;

/**
 * The sky a new world starts with: Sol, its star at the origin sector's centre, and Earth on a
 * 1&nbsp;au orbit compressed 100,000:1 to a 1,496&nbsp;km world-metre radius.
 *
 * <p>It is the same system ADR-0025's prototype measured, and it is deliberately the whole of it.
 * Issue #37 binds the architecture to a running server; the data-driven environment that replaces
 * this seed is Issue #38's. A world that has saved space data is never reseeded, so an operator's
 * registry is not overwritten by this on the next boot.
 */
public final class SolSeed {

    /** Sol's root key; also the system's key. */
    public static final CelestialKey SOL = new CelestialKey("voidcraft", "sol");

    /** Sol, anchored at the centre of the origin sector, 100,000 registry metres a world metre. */
    public static final SystemDescriptor SYSTEM =
            new SystemDescriptor(SOL, CelestialPoint.ORIGIN, SectorIndex.ORIGIN, 100_000L);

    /** The Sun: 696,000 km, fixed at the system origin. */
    public static final CelestialBody SUN =
            CelestialBody.anchored(SOL, CelestialKind.STAR, SOL, CelestialPoint.ORIGIN, 696_000_000L);

    /** Earth: 6,371 km on a circular 1 au orbit with a 24,000-tick period. */
    public static final CelestialBody EARTH = CelestialBody.orbiting(
            new CelestialKey("voidcraft", "sol/earth"), CelestialKind.PLANET, SOL,
            OrbitElements.flat(SOL, 149_597_870_700L, 24_000L, 0L), 6_371_000L);

    private SolSeed() {
    }

    /** @return the seed as a world's first space contents */
    public static SpaceContents contents() {
        return new SpaceContents(List.of(SYSTEM), List.of(SUN, EARTH), List.of());
    }
}
