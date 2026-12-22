package dev.voidcraft.domain.environment;

import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.model.environment.EnvironmentProtection;
import dev.voidcraft.model.environment.EnvironmentTick;
import dev.voidcraft.model.environment.EnvironmentTuning;
import dev.voidcraft.model.environment.ExposureAttenuator;
import dev.voidcraft.model.environment.ShipEnvironmentBook;
import dev.voidcraft.model.environment.StellarCatalog;
import dev.voidcraft.model.environment.StellarExposure;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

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
                                    pose.x(), pose.y(), pose.z(), registry, celestialTick, layout, catalog),
                            pose.x(), pose.y(), pose.z(), celestialTick)
                    : StellarExposure.NONE;
            taken.add(book.sample(ship, tick, exposure, pose.protection(), tuning));
        }
        return List.copyOf(taken);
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
     */
    public record ShipPose(
            ShipKey ship, double x, double y, double z, boolean inSpace, EnvironmentProtection protection) {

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
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IllegalArgumentException("ship position must be finite");
            }
        }
    }
}
