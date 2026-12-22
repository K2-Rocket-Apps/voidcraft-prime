package dev.voidcraft.domain.environment;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.model.celestial.CelestialBody;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.SystemDescriptor;
import dev.voidcraft.model.environment.EnvironmentWorlds;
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
                    flare.map(status -> status.luminosityPermille() / 1_000.0).orElse(1.0),
                    flare.map(status -> status.radiationPermille() / 1_000.0).orElse(1.0),
                    flare));
        }
        return StellarExposure.sample(shipX, shipY, shipZ, sights, catalog);
    }
}
