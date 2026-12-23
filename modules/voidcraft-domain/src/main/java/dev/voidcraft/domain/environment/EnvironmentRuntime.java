package dev.voidcraft.domain.environment;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.model.environment.EnvironmentProtection;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.environment.EnvironmentTick;
import dev.voidcraft.model.environment.EnvironmentTuning;
import dev.voidcraft.model.environment.EnvironmentWorlds;
import dev.voidcraft.model.environment.ExposureContext;
import dev.voidcraft.model.environment.ExposureAttenuator;
import dev.voidcraft.model.environment.ShipEnvironmentBook;
import dev.voidcraft.model.environment.ShipThermalMath;
import dev.voidcraft.model.environment.StellarCatalog;
import dev.voidcraft.model.environment.StellarExposure;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;

/**
 * One server tick of stellar exposure for the ships a caller says are active.
 *
 * <p>The caller supplies world positions and whether each ship is in {@code voidcraft:space}.
 * A ship that is not in space is sampled at zero stellar flux, so she sheds heat. The pose
 * carries the shield block for this sample; a caller that has not measured shields passes
 * {@link EnvironmentProtection#NONE}. The kill switch and {@link EnvironmentTuning#enabled()}
 * both leave the book untouched.
 */
public final class EnvironmentRuntime {

    private final ShipEnvironmentBook book;
    private final EnvironmentTuning tuning;
    private final StellarCatalog catalog;
    private final boolean killed;
    private final ExposureAttenuator screens;
    private final EnvironmentWorlds worlds;

    /**
     * @param book the ship's temperatures
     * @param tuning thresholds and the budget
     * @param catalog stellar profiles
     * @param killed {@code -Dvoidcraft.environment=off}
     */
    public EnvironmentRuntime(
            ShipEnvironmentBook book, EnvironmentTuning tuning, StellarCatalog catalog, boolean killed) {
        this(book, tuning, catalog, killed, ExposureAttenuator.NONE);
    }

    /**
     * @param book the ship's temperatures
     * @param tuning thresholds and the budget
     * @param catalog stellar profiles
     * @param killed {@code -Dvoidcraft.environment=off}
     * @param screens what stands between the stars and a ship
     */
    public EnvironmentRuntime(
            ShipEnvironmentBook book, EnvironmentTuning tuning, StellarCatalog catalog, boolean killed,
            ExposureAttenuator screens) {
        this(book, tuning, catalog, killed, screens, EnvironmentWorlds.EMPTY);
    }

    /**
     * @param book the ship's temperatures
     * @param tuning thresholds and the budget
     * @param catalog stellar profiles
     * @param killed {@code -Dvoidcraft.environment=off}
     * @param screens what stands between the stars and a ship
     * @param worlds flares, planets, belts, re-entry and cooling
     */
    public EnvironmentRuntime(
            ShipEnvironmentBook book, EnvironmentTuning tuning, StellarCatalog catalog, boolean killed,
            ExposureAttenuator screens, EnvironmentWorlds worlds) {
        this.worlds = Objects.requireNonNull(worlds, "worlds");
        this.screens = Objects.requireNonNull(screens, "screens");
        this.book = Objects.requireNonNull(book, "book");
        this.tuning = Objects.requireNonNull(tuning, "tuning");
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.killed = killed;
    }

    /**
     * The book this runtime writes.
     *
     * @return the book
     */
    public ShipEnvironmentBook book() {
        return book;
    }

    /**
     * Samples due ships.
     *
     * @param poses active ships this tick; a missing pose is not sampled
     * @param registry admitted stars
     * @param tick the simulation tick, which paces heat, dose and the sample budget
     * @param celestialTick the clock the sky's stars are placed by
     * @param layout the sector layout
     * @return the samples taken, possibly empty
     */
    public List<EnvironmentTick> tick(
            List<ShipPose> poses, CelestialRegistry registry, long tick, long celestialTick, SectorLayout layout) {
        Objects.requireNonNull(poses, "poses");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(layout, "layout");
        if (killed || !tuning.enabled()) {
            return List.of();
        }
        Map<ShipKey, ShipPose> byShip = new LinkedHashMap<>();
        for (ShipPose pose : poses) {
            Objects.requireNonNull(pose, "pose");
            byShip.put(pose.ship(), pose);
        }
        book.pauseAbsent(byShip.keySet());
        List<ShipKey> active = new ArrayList<>(byShip.keySet());
        List<EnvironmentTick> taken = new ArrayList<>();
        for (ShipKey ship : book.due(active, tick, tuning)) {
            ShipPose pose = byShip.get(ship);
            StellarExposure exposure = pose.inSpace()
                    ? screens.attenuate(
                            StellarField.exposure(
                                    pose.x(), pose.y(), pose.z(), registry, celestialTick, layout, catalog, worlds),
                            pose.x(), pose.y(), pose.z(), celestialTick)
                    : air(pose);
            int hull = pose.hullAttenuationPermille().orElse(tuning.hullAttenuationPermille());
            taken.add(book.sample(ship, tick, exposure, pose.protection(), tuning, hull, pose.coolingFraction()));
        }
        return List.copyOf(taken);
    }

    /**
     * The temperature the rooms behind a ship's hull settle to: the hull less the share of its heat the reactor
     * loops actually carried away.
     *
     * @param pose the ship's pose this tick
     * @param hullCelsius her hull
     * @return Celsius
     */
    public double behindHullCelsius(ShipPose pose, double hullCelsius) {
        Objects.requireNonNull(pose, "pose");
        double base = pose.inSpace()
                ? tuning.comfortCelsius()
                : air(pose).context().ambientCelsius().orElse(tuning.comfortCelsius());
        return ShipThermalMath.cooled(hullCelsius, base, pose.coolingFraction());
    }

    /**
     * On a world with data: the air's temperature, plus the heat of moving fast through it, arriving from the
     * direction she is moving in, so the bow takes re-entry and her shield face there holds it off.
     */
    private StellarExposure air(ShipPose pose) {
        EnvironmentWorlds.Planet planet = pose.surfaceBody().map(worlds.planets()::get).orElse(null);
        if (planet == null) {
            return StellarExposure.NONE;
        }
        double over = Math.max(0.0, pose.speed() / worlds.reentry().thresholdMetresPerSecond() - 1.0);
        double heat = planet.atmospherePermille() / 1_000.0 * worlds.reentry().solarAtDouble() * over * over;
        double speed = pose.speed();
        double x = speed > 0.0 ? pose.velocityX() / speed : 0.0;
        double y = speed > 0.0 ? pose.velocityY() / speed : 0.0;
        double z = speed > 0.0 ? pose.velocityZ() / speed : 0.0;
        ExposureContext context = new ExposureContext(0.0, Optional.empty(), 0, x, y, z,
                OptionalDouble.of(planet.ambientCelsius()));
        return new StellarExposure(heat, 0, Optional.empty(), 0.0, Optional.empty(), context);
    }

    /**
     * Where one active ship is, and whether stellar flux applies.
     *
     * @param ship the ship
     * @param x world metres
     * @param y world metres
     * @param z world metres
     * @param inSpace true only in {@code voidcraft:space}
     * @param protection the shield block for this sample
     * @param surfaceBody the world whose air she is in, when she is on a planet's surface dimension
     * @param velocityX world metres per second
     * @param velocityY world metres per second
     * @param velocityZ world metres per second
     * @param coolingFraction the share of the interior's heat her reactor loops carry away, 0 to 1
     * @param hullAttenuationPermille what her hull's lit side stops of the ionizing flux, empty for the tuning's
     */
    public record ShipPose(
            ShipKey ship, double x, double y, double z, boolean inSpace, EnvironmentProtection protection,
            Optional<CelestialKey> surfaceBody, double velocityX, double velocityY, double velocityZ,
            double coolingFraction, OptionalInt hullAttenuationPermille) {

        /** A pose in space, or one with nothing else known. */
        public ShipPose(ShipKey ship, double x, double y, double z, boolean inSpace,
                EnvironmentProtection protection) {
            this(ship, x, y, z, inSpace, protection, Optional.empty(), 0.0, 0.0, 0.0, 0.0, OptionalInt.empty());
        }

        /** @return her speed, metres per second */
        public double speed() {
            return Math.sqrt(velocityX * velocityX + velocityY * velocityY + velocityZ * velocityZ);
        }

        /** This pose in a world's air, moving at a world velocity. */
        public ShipPose onSurface(Optional<CelestialKey> body, double vx, double vy, double vz) {
            return new ShipPose(ship, x, y, z, inSpace, protection, body, vx, vy, vz, coolingFraction,
                    hullAttenuationPermille);
        }

        /** This pose with the share of the interior's heat her reactor loops carry away. */
        public ShipPose cooledBy(double fraction) {
            return new ShipPose(ship, x, y, z, inSpace, protection, surfaceBody, velocityX, velocityY, velocityZ,
                    fraction, hullAttenuationPermille);
        }

        /** This pose with her lit hull's ionizing stop. */
        public ShipPose hulledBy(OptionalInt attenuationPermille) {
            return new ShipPose(ship, x, y, z, inSpace, protection, surfaceBody, velocityX, velocityY, velocityZ,
                    coolingFraction, attenuationPermille);
        }

        /** This pose with what her shields and polarization stopped. */
        public ShipPose protectedBy(EnvironmentProtection block) {
            return new ShipPose(ship, x, y, z, inSpace, block, surfaceBody, velocityX, velocityY, velocityZ,
                    coolingFraction, hullAttenuationPermille);
        }

        /**
         * A pose whose shield block has not been measured yet.
         *
         * @param ship the ship
         * @param x world metres
         * @param y world metres
         * @param z world metres
         * @param inSpace true only in {@code voidcraft:space}
         */
        public ShipPose(ShipKey ship, double x, double y, double z, boolean inSpace) {
            this(ship, x, y, z, inSpace, EnvironmentProtection.NONE);
        }

        public ShipPose {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(protection, "protection");
            Objects.requireNonNull(surfaceBody, "surfaceBody");
            Objects.requireNonNull(hullAttenuationPermille, "hullAttenuationPermille");
            if (!Double.isFinite(velocityX) || !Double.isFinite(velocityY) || !Double.isFinite(velocityZ)
                    || !Double.isFinite(coolingFraction) || coolingFraction < 0.0 || coolingFraction > 1.0) {
                throw new IllegalArgumentException("velocity must be finite and cooling in [0, 1]");
            }
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("ship position must be finite");
            }
        }
    }
}
