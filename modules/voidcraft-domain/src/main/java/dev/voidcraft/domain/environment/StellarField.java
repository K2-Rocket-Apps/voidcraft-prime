package dev.voidcraft.domain.environment;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.environment.EnvironmentWorlds;
import dev.voidcraft.model.environment.ExposureContext;
import dev.voidcraft.model.environment.FlareStatus;
import dev.voidcraft.model.environment.StellarCatalog;
import dev.voidcraft.model.environment.StellarExposure;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Projects every admitted star into world metres and sums the exposure at one ship.
 *
 * <p>Planets and moons are skipped. A star whose world position the layout refuses is skipped
 * rather than clamped. The ship position is world metres in the same dimension the registry
 * projects into; a caller outside {@code voidcraft:space} passes no stars and gets
 * {@link StellarExposure#NONE}.
 */
public final class StellarField {

    private StellarField() {
    }

    /**
     * The exposure at a world position.
     *
     * @param shipX world metres
     * @param shipY world metres
     * @param shipZ world metres
     * @param registry admitted bodies
     * @param tick the celestial clock
     * @param layout the sector layout the registry projects with
     * @param catalog stellar profiles, including the radius fallback
     * @return the summed sample, {@link StellarExposure#NONE} when no star projects
     */
    public static StellarExposure exposure(
            double shipX,
            double shipY,
            double shipZ,
            CelestialRegistry registry,
            long tick,
            SectorLayout layout,
            StellarCatalog catalog) {
        return exposure(shipX, shipY, shipZ, registry, tick, layout, catalog, EnvironmentWorlds.EMPTY);
    }

    /**
     * The exposure at a world position with the data-driven sources: flares on their stars.
     *
     * @param shipX world metres
     * @param shipY world metres
     * @param shipZ world metres
     * @param registry admitted bodies
     * @param tick the celestial clock
     * @param layout the sector layout the registry projects with
     * @param catalog stellar profiles, including the radius fallback
     * @param worlds flares, planets and belts
     * @return the summed sample
     */
    public static StellarExposure exposure(
            double shipX,
            double shipY,
            double shipZ,
            CelestialRegistry registry,
            long tick,
            SectorLayout layout,
            StellarCatalog catalog,
            EnvironmentWorlds worlds) {
        Objects.requireNonNull(worlds, "worlds");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(layout, "layout");
        Objects.requireNonNull(catalog, "catalog");
        List<StellarExposure.StarSight> sights = new ArrayList<>();
        List<Disc> discs = discs(registry, tick, layout, worlds);
        for (CelestialBody body : registry.bodies()) {
            if (body.kind() != CelestialKind.STAR) {
                continue;
            }
            SpaceResult<WorldPoint> located = registry.worldPositionOf(body.key(), tick, layout);
            if (!located.isAvailable()) {
                continue;
            }
            SystemDescriptor system = registry.system(body.system()).orElse(null);
            if (system == null) {
                continue;
            }
            WorldPoint at = located.orElseThrow();
            Optional<FlareStatus> flare = Optional.ofNullable(worlds.flares().get(body.key()))
                    .flatMap(schedule -> schedule.at(tick));
            sights.add(new StellarExposure.StarSight(
                    body.key(),
                    body.radiusMetres(),
                    at.x(),
                    at.y(),
                    at.z(),
                    system.metresPerWorldMetre(),
                    flare.map(status -> status.luminosityPermille() / 1_000.0).orElse(1.0)
                            * lit(shipX, shipY, shipZ, at, body.system(), discs),
                    flare.map(status -> status.radiationPermille() / 1_000.0).orElse(1.0),
                    flare));
        }
        StellarExposure starlight = StellarExposure.sample(shipX, shipY, shipZ, sights, catalog);
        double belts = belts(shipX, shipY, shipZ, discs);
        if (belts <= 0.0) {
            return starlight;
        }
        ExposureContext c = starlight.context();
        return new StellarExposure(starlight.solarMultiples(), starlight.radiationIndexPermille(), starlight.nearest(),
                starlight.nearestRegistryMetres(), starlight.shelter(), new ExposureContext(belts, c.flare(),
                        c.shadowPermille(), c.towardX(), c.towardY(), c.towardZ(), c.ambientCelsius()));
    }

    /** A planet or moon in world metres. */
    private record Disc(CelestialKey system, WorldPoint at, long metresPerWorldMetre, EnvironmentWorlds.Planet data) {
    }

    private static List<Disc> discs(
            CelestialRegistry registry, long tick, SectorLayout layout, EnvironmentWorlds worlds) {
        List<Disc> discs = new ArrayList<>();
        for (CelestialBody body : registry.bodies()) {
            EnvironmentWorlds.Planet data = worlds.planets().get(body.key());
            SystemDescriptor system = data == null ? null : registry.system(body.system()).orElse(null);
            if (system == null) {
                continue;
            }
            SpaceResult<WorldPoint> located = registry.worldPositionOf(body.key(), tick, layout);
            if (located.isAvailable()) {
                discs.add(new Disc(body.system(), located.orElseThrow(), system.metresPerWorldMetre(), data));
            }
        }
        return discs;
    }

    /**
     * The fraction of one star's light no planet of its system blocks: each disc is tested against the line from the
     * ship to the star, with a soft edge over its outer tenth.
     */
    private static double lit(double x, double y, double z, WorldPoint star, CelestialKey system, List<Disc> discs) {
        double sx = star.x() - x;
        double sy = star.y() - y;
        double sz = star.z() - z;
        double length2 = sx * sx + sy * sy + sz * sz;
        double lit = 1.0;
        for (Disc disc : discs) {
            double radius = (double) disc.data().occluderRadiusMetres() / disc.metresPerWorldMetre();
            if (!disc.system().equals(system) || radius <= 0.0 || length2 == 0.0) {
                continue;
            }
            double bx = disc.at().x() - x;
            double by = disc.at().y() - y;
            double bz = disc.at().z() - z;
            double along = (bx * sx + by * sy + bz * sz) / length2;
            if (along <= 0.0 || along >= 1.0) {
                continue;
            }
            double px = bx - sx * along;
            double py = by - sy * along;
            double pz = bz - sz * along;
            double miss = Math.sqrt(px * px + py * py + pz * pz);
            double covered = Math.max(0.0, Math.min(1.0, (radius - miss) / (radius * 0.1)));
            lit = Math.min(lit, 1.0 - covered * covered * (3.0 - 2.0 * covered));
        }
        return lit;
    }

    /** Trapped particles from every belt whose shell the ship is in, parabolic across the shell. */
    private static double belts(double x, double y, double z, List<Disc> discs) {
        double rate = 0.0;
        for (Disc disc : discs) {
            if (disc.data().belt().isEmpty()) {
                continue;
            }
            EnvironmentWorlds.Belt belt = disc.data().belt().get();
            double dx = x - disc.at().x();
            double dy = y - disc.at().y();
            double dz = z - disc.at().z();
            double metres = Math.sqrt(dx * dx + dy * dy + dz * dz) * disc.metresPerWorldMetre();
            double middle = (belt.innerMetres() + belt.outerMetres()) / 2.0;
            double half = (belt.outerMetres() - belt.innerMetres()) / 2.0;
            double off = (metres - middle) / half;
            if (off > -1.0 && off < 1.0) {
                rate += belt.nanoGrayPerSecond() * (1.0 - off * off);
            }
        }
        return rate;
    }
}
