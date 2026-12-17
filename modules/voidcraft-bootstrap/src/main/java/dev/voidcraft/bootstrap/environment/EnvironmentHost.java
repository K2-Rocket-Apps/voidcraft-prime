package dev.voidcraft.bootstrap.environment;

import dev.voidcraft.domain.environment.EnvironmentRuntime;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.model.environment.EnvironmentProtection;
import dev.voidcraft.model.environment.EnvironmentReport;
import dev.voidcraft.model.environment.EnvironmentSwitch;
import dev.voidcraft.model.environment.EnvironmentTuning;
import dev.voidcraft.model.environment.EnvironmentTuningParser;
import dev.voidcraft.model.environment.ShieldEnvironmentDemand;
import dev.voidcraft.model.environment.ShipEnvironmentBook;
import dev.voidcraft.model.environment.StellarCatalog;
import dev.voidcraft.model.environment.StellarExposure;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.persistence.environment.FileEnvironmentStore;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server's environmental engine: config, the world directory, and one budgeted sample a tick.
 *
 * <p>Ships in {@code voidcraft:space} take stellar flux. Every other dimension is sampled at zero
 * so a hull that left the star sheds the heat it stored. A raised, charged shield face reserves
 * its environmental watts in P3 and the sample uses the block those watts bought. A collapsed,
 * empty, or starved bank blocks nothing. A bad config file leaves the engine off.
 * {@code -Dvoidcraft.environment=off} does not read or write the world directory.
 */
public final class EnvironmentHost {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/environment");

    /** How often a live book is written, in celestial ticks. Shutdown also writes. */
    static final int SAVE_EVERY_TICKS = 600;

    private final EnvironmentRuntime runtime;
    private final EnvironmentTuning tuning;
    private final FileEnvironmentStore store;
    private final boolean persist;
    private final Map<ShipKey, ShieldEnvironmentDemand.Demand> demands = new HashMap<>();

    private EnvironmentHost(
            EnvironmentRuntime runtime, EnvironmentTuning tuning, FileEnvironmentStore store, boolean persist) {
        this.runtime = runtime;
        this.tuning = tuning;
        this.store = store;
        this.persist = persist;
    }

    /**
     * Opens the engine for one world.
     *
     * @param worldRoot the world directory that contains {@code voidcraft/}
     * @param configDirectory the server config directory
     * @param killProperty {@link EnvironmentSwitch#PROPERTY}, null when unset
     * @return the host
     */
    public static EnvironmentHost open(Path worldRoot, Path configDirectory, String killProperty) {
        Objects.requireNonNull(worldRoot, "worldRoot");
        Objects.requireNonNull(configDirectory, "configDirectory");
        EnvironmentTuning tuning = read(configDirectory.resolve(EnvironmentTuning.FILE_NAME));
        boolean killed = EnvironmentSwitch.killed(killProperty);
        boolean run = !killed && tuning.enabled();
        ShipEnvironmentBook book = new ShipEnvironmentBook();
        Path directory = worldRoot.resolve("voidcraft").resolve("environment");
        FileEnvironmentStore store = new FileEnvironmentStore(directory);
        if (run) {
            try {
                FileEnvironmentStore.LoadReport report = store.loadInto(book, 0L);
                if (!report.refused().isEmpty()) {
                    LOGGER.error(
                            "Voidcraft left {} environment files unread in {}",
                            report.refused().size(),
                            directory);
                }
                if (report.loaded() > 0) {
                    LOGGER.info(
                            "Voidcraft restored environmental state for {} ships from {}",
                            report.loaded(),
                            directory);
                }
            } catch (RuntimeException failed) {
                LOGGER.error(
                        "Voidcraft could not read environmental state in {}; the files were left in place",
                        directory,
                        failed);
            }
        }
        EnvironmentRuntime runtime = new EnvironmentRuntime(book, tuning, StellarCatalog.builtIn(), !run);
        return new EnvironmentHost(runtime, tuning, store, run);
    }

    /**
     * The runtime this host samples.
     *
     * @return the runtime
     */
    public EnvironmentRuntime runtime() {
        return runtime;
    }

    /**
     * Reserves this tick's environmental watts on the first raised face's emitter. Call from P3,
     * before the allocation solve. A ship with no flux, no raised face, or a refused reservation
     * blocks nothing this tick.
     *
     * @param ship the ship
     * @param shields the ship's shield bank
     * @param allocation where the extra watts are reserved
     */
    public void reserve(ShipHandle ship, ShieldSystem shields, PowerAllocationSystem allocation) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(shields, "shields");
        Objects.requireNonNull(allocation, "allocation");
        demands.remove(ship.ship());
        if (!persist) {
            return;
        }
        ShieldResult<ShieldBankSnapshot> bank = shields.snapshot(ship.ship());
        if (!bank.isAvailable()) {
            return;
        }
        ShieldEnvironmentDemand.Demand demand = ShieldEnvironmentDemand.of(
                bank.orElseThrow(), runtime.book().solarMultiples(ship.ship()), tuning);
        if (demand.watts() <= 0 || demand.emitters().isEmpty()) {
            return;
        }
        PowerResult<Integer> reserved = allocation.reserveTransient(
                ship, demand.emitters().get(0), demand.watts());
        if (!reserved.isAvailable()) {
            return;
        }
        demands.put(ship.ship(), demand);
    }

    /**
     * The block this tick's allocation bought, and clears the reservation.
     *
     * @param ship the ship
     * @param allocation the solve that included the reserved watts
     * @return none when nothing was reserved or the billed emitter was not served
     */
    public EnvironmentProtection achieved(ShipKey ship, PowerAllocationView allocation) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(allocation, "allocation");
        ShieldEnvironmentDemand.Demand demand = demands.remove(ship);
        if (demand == null) {
            return EnvironmentProtection.NONE;
        }
        return ShieldEnvironmentDemand.achieved(demand, allocation.attached(), tuning);
    }

    /**
     * Drops a reservation whose solve did not run, so it cannot be read on a later tick.
     *
     * @param ship the ship
     */
    public void discard(ShipKey ship) {
        demands.remove(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * One active ship's pose. A ship with no frame is absent. Space is only {@code voidcraft:space}.
     *
     * @param ship the ship
     * @param state the server's ship frames
     * @param protection the block {@link #achieved} measured this tick
     * @return the pose
     */
    public Optional<EnvironmentRuntime.ShipPose> poseOf(
            ShipHandle ship, ShipStatePort state, EnvironmentProtection protection) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(protection, "protection");
        ShipResult<ShipFrame> frame = state.frameOf(ship);
        if (!frame.isAvailable()) {
            return Optional.empty();
        }
        ShipFrame found = frame.orElseThrow();
        WorldPoint at = found.worldAnchor();
        boolean inSpace = "voidcraft:space".equals(found.dimension().toString());
        return Optional.of(new EnvironmentRuntime.ShipPose(
                ship.ship(), at.x(), at.y(), at.z(), inSpace, protection));
    }

    /**
     * Samples due ships and, every {@link #SAVE_EVERY_TICKS} celestial ticks, writes the book.
     *
     * @param poses active ships this tick
     * @param registry admitted stars
     * @param celestialTick the overworld game time the sky uses
     * @param layout the sector layout
     */
    public void sample(
            List<EnvironmentRuntime.ShipPose> poses,
            CelestialRegistry registry,
            long celestialTick,
            SectorLayout layout) {
        runtime.tick(poses, registry, celestialTick, layout);
        if (persist && celestialTick > 0L && celestialTick % SAVE_EVERY_TICKS == 0L) {
            save();
        }
    }

    /**
     * Writes every ship the book holds. A killed or disabled engine does not touch the directory.
     */
    public void save() {
        if (!persist) {
            return;
        }
        try {
            store.saveAll(runtime.book());
        } catch (RuntimeException failed) {
            LOGGER.error("Voidcraft environmental state did not flush", failed);
        }
    }

    /**
     * The inspect line for one ship, from the book's last sample or from restored temperatures.
     *
     * @param ship the ship
     * @return one line
     */
    public String report(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        ShipEnvironmentBook book = runtime.book();
        return book.reading(ship)
                .map(reading -> EnvironmentReport.text(
                        ship,
                        reading.sample().thermal(),
                        reading.sample().dose(),
                        reading.sample().doseRateNanoGrayPerSecond(),
                        reading.exposure(),
                        reading.protection(),
                        tuning))
                .orElseGet(() -> EnvironmentReport.text(
                        ship,
                        book.state(ship, tuning),
                        book.dose(ship),
                        0.0,
                        StellarExposure.NONE,
                        EnvironmentProtection.NONE,
                        tuning));
    }

    private static EnvironmentTuning read(Path file) {
        if (!Files.isRegularFile(file)) {
            return EnvironmentTuning.defaults();
        }
        try {
            if (Files.size(file) > EnvironmentTuningParser.MAX_FILE_BYTES) {
                LOGGER.error("Voidcraft environment config {} is over 16 KiB; the engine is off", file);
                return EnvironmentTuning.disabled();
            }
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(reader);
            }
            Map<String, String> values = new LinkedHashMap<>();
            for (String name : properties.stringPropertyNames()) {
                values.put(name, properties.getProperty(name));
            }
            return EnvironmentTuningParser.parse(values);
        } catch (IOException | RuntimeException failed) {
            LOGGER.error("Voidcraft environment config {} was refused; the engine is off", file, failed);
            return EnvironmentTuning.disabled();
        }
    }
}
