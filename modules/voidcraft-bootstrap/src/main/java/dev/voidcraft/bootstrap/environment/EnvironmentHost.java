package dev.voidcraft.bootstrap.environment;

import dev.voidcraft.application.damage.DamageTickDriver;
import dev.voidcraft.bootstrap.match.MatchArena;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.environment.HullSurvey;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.environment.EnvironmentRuntime;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentResult;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.environment.CompartmentHeat;
import dev.voidcraft.model.environment.CrewDoseState;
import dev.voidcraft.model.environment.EnvironmentHullStrike;
import dev.voidcraft.model.environment.CrewExposureLedger;
import dev.voidcraft.model.environment.EnvironmentProtection;
import dev.voidcraft.model.environment.EnvironmentReadout;
import dev.voidcraft.model.environment.EnvironmentReport;
import dev.voidcraft.model.environment.EnvironmentSwitch;
import dev.voidcraft.model.environment.EnvironmentTuning;
import dev.voidcraft.model.environment.EnvironmentTuningParser;
import dev.voidcraft.model.environment.EnvironmentWorlds;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.environment.ExposureAttenuator;
import dev.voidcraft.model.environment.ShelterField;
import dev.voidcraft.model.environment.ShieldEnvironmentDemand;
import dev.voidcraft.model.environment.ShipThermalState;
import dev.voidcraft.model.environment.ShipEnvironmentBook;
import dev.voidcraft.model.environment.StellarCatalog;
import dev.voidcraft.model.environment.StellarExposure;
import dev.voidcraft.model.environment.ThermalBand;
import dev.voidcraft.model.environment.ThermalHarm;
import dev.voidcraft.model.environment.ThermalStrikeOrder;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerResult;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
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
import java.util.OptionalInt;
import java.util.Properties;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server's environmental engine: config, the world directory, and one budgeted sample a tick.
 *
 * <p>Ships in {@code voidcraft:space} take stellar flux. Every other dimension is sampled at zero
 * so a hull that left the star sheds the heat it stored. A raised, charged shield face reserves
 * its environmental watts in P3 and the sample uses the block those watts bought. A collapsed,
 * empty, or starved bank blocks nothing. A warning, strain, or damage band takes component
 * health on its interval, and a strain, harm, or acute dose hurts people aboard. A bad config
 * file leaves the engine off.
 * {@code -Dvoidcraft.environment=off} does not read or write the world directory.
 */
public final class EnvironmentHost {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/environment");

    /** How often a live book is written, in simulation ticks. Shutdown also writes. */
    static final int SAVE_EVERY_TICKS = 600;

    private final EnvironmentRuntime runtime;
    private final EnvironmentTuning tuning;
    private final FileEnvironmentStore store;
    private final boolean persist;
    private final Map<ShipKey, ShieldEnvironmentDemand.Demand> demands = new HashMap<>();
    private final Map<ShipKey, Long> nextHarm = new HashMap<>();
    /** ENV-F7: what each ship's outer hull stops, and when to look again. */
    private final Map<ShipKey, OptionalInt> hulls = new HashMap<>();
    private final Map<ShipKey, Long> nextSurvey = new HashMap<>();
    private long surveyedAt = Long.MIN_VALUE;
    /** ENV-F5: room temperatures, derived and never saved. */
    private final Map<ShipKey, CompartmentHeat> rooms = new HashMap<>();
    private final Map<ShipKey, Long> roomsAt = new HashMap<>();
    /** A hull is surveyed once a minute; at most one ship a tick. */
    static final int SURVEY_EVERY_TICKS = 1_200;
    private final Map<ShipKey, ThermalHarm> claimedHarm = new HashMap<>();
    private final CrewExposureLedger crew = new CrewExposureLedger();
    private boolean crewWritable = true;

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
        return open(worldRoot, configDirectory, killProperty, MatchArena.DEFAULT);
    }

    /**
     * Opens the engine for one world whose match arena is configured elsewhere.
     *
     * @param worldRoot the world directory that contains {@code voidcraft/}
     * @param configDirectory the server config directory
     * @param killProperty {@link EnvironmentSwitch#PROPERTY}, null when unset
     * @param arena the configured match arena, screened wherever it is
     * @return the host
     */
    public static EnvironmentHost open(
            Path worldRoot, Path configDirectory, String killProperty, MatchArena arena) {
        Objects.requireNonNull(arena, "arena");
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
        ExposureAttenuator screens = run && tuning.sheltersEnabled()
                ? new ShelterField(ShelterCatalog.load(worldRoot.resolve("voidcraft"), arena))
                : ExposureAttenuator.NONE;
        EnvironmentWorlds worlds = run
                ? EnvironmentWorldsCatalog.load(worldRoot.resolve("voidcraft"))
                : EnvironmentWorlds.EMPTY;
        EnvironmentRuntime runtime =
                new EnvironmentRuntime(book, tuning, StellarCatalog.builtIn(), !run, screens, worlds);
        EnvironmentHost host = new EnvironmentHost(runtime, tuning, store, run);
        if (run) {
            host.loadCrew(directory);
        }
        return host;
    }

    private void loadCrew(Path directory) {
        try {
            store.loadCrew().forEach(crew::restore);
        } catch (RuntimeException failed) {
            crewWritable = false;
            LOGGER.error("Voidcraft left the crew dose file in {} unread and will not overwrite it", directory, failed);
        }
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
    public void reserve(
            ShipHandle ship, ShieldSystem shields, PowerAllocationSystem allocation, ComponentRegistry registry) {
        Objects.requireNonNull(registry, "registry");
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
                bank.orElseThrow(), runtime.book().solarMultiples(ship.ship()), tuning,
                key -> registry.get(key, ship.ship()).value()
                        .map(record -> record.health().isIntact()
                                && record.operatingState() != ComponentOperatingState.DESTROYED
                                && record.operatingState() != ComponentOperatingState.INOPERATIVE)
                        .orElse(false));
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
        return achieved(ship, allocation, Optional.empty());
    }

    private EnvironmentProtection achieved(
            ShipKey ship, PowerAllocationView allocation, Optional<ShipFrame> frame) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(allocation, "allocation");
        ShieldEnvironmentDemand.Demand demand = demands.remove(ship);
        if (demand == null) {
            return EnvironmentProtection.NONE;
        }
        Optional<ModelVector> toward = frame.flatMap(at -> runtime.book().reading(ship)
                .map(reading -> reading.exposure().context())
                .filter(context -> context.hasDirection())
                .map(context -> at.toModel(
                        new WorldVector(context.towardX(), context.towardY(), context.towardZ()))));
        return ShieldEnvironmentDemand.achieved(demand, allocation.attached(), tuning, toward);
    }

    /**
     * A retired ship is forgotten, file and all, so nothing minted with her key later inherits her heat or dose.
     *
     * @param ship the ship
     */
    public void retire(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        runtime.book().forget(ship);
        rooms.remove(ship);
        roomsAt.remove(ship);
        hulls.remove(ship);
        nextSurvey.remove(ship);
        demands.remove(ship);
        nextHarm.remove(ship);
        claimedHarm.remove(ship);
        if (persist) {
            try {
                store.delete(ship);
            } catch (RuntimeException failed) {
                LOGGER.error("Voidcraft could not delete the environmental file of retired ship {}", ship.value(),
                        failed);
            }
        }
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
     * Heat the previous sample's hull delivers to the reactors this tick.
     *
     * <p>Zero at or below the warning line, where heat first does harm, and zero when this run has not
     * sampled the ship. Above it, the heat is the hull's degrees over the line, rounded. It is the ship's
     * whole load: her reactors share it.
     *
     * @param ship the ship
     * @return the ambient heat, never negative
     */
    public int ambientHeat(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        if (!persist) {
            return 0;
        }
        return runtime.book().reading(ship)
                .map(reading -> {
                    double hull = reading.sample().thermal().hullCelsius();
                    if (hull <= tuning.warningCelsius()) {
                        return 0;
                    }
                    return (int) Math.round(hull - tuning.warningCelsius());
                })
                .orElse(0);
    }

    /**
     * Claims this tick's thermal interval so P7 can submit hull energy before the damage queue
     * resolves. The first time a band is seen, the interval waits. Call from P7. {@link #harm}
     * consumes the claim; a harness that only calls {@code harm} claims there instead.
     *
     * @param ship the ship
     * @param tick the simulation stamp
     * @return the claimed harm, or {@link ThermalHarm#NONE}
     */
    public ThermalHarm claimHarm(ShipHandle ship, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        ThermalHarm harm = dueHarm(ship.ship(), tick);
        claimedHarm.put(ship.ship(), harm);
        return harm;
    }

    /**
     * Claims the interval and, in the damage band, submits one environmental ray before the
     * damage queue resolves. A refused submit is logged; the component strike still happens in P8.
     *
     * @param ship the ship
     * @param state the server's frames
     * @param damage the damage driver
     * @param tick the simulation stamp
     */
    public void submitHull(ShipHandle ship, ShipStatePort state, DamageTickDriver damage, TickStamp tick) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(damage, "damage");
        ThermalHarm harm = claimHarm(ship, tick);
        if (harm.hullEnergy() <= 0) {
            return;
        }
        Optional<Long> version = damage.boundFrameVersion(ship);
        ShipResult<ShipFrame> frame = state.frameOf(ship);
        if (version.isEmpty() || !frame.isAvailable()) {
            return;
        }
        try {
            DamageRequest request = EnvironmentHullStrike.request(
                    ship,
                    version.get(),
                    frame.orElseThrow(),
                    harm.hullEnergy(),
                    damage.mintRequestSequence(ship),
                    runtime.book().reading(ship.ship())
                            .map(reading -> reading.exposure().context())
                            .map(sky -> new WorldVector(sky.towardX(), sky.towardY(), sky.towardZ())));
            var submitted = damage.submit(DamageOrigin.SERVER, request);
            if (!submitted.isAvailable()) {
                LOGGER.warn("Voidcraft environmental hull strike on ship {} was refused", ship.ship().value());
            }
        } catch (RuntimeException failed) {
            LOGGER.warn("Voidcraft environmental hull strike on ship {} failed", ship.ship().value(), failed);
        }
    }

    /**
     * Applies one thermal interval when it is due. The first time a band is seen, the interval
     * waits. A nominal or warm hull clears the wait. Call from P8.
     *
     * @param ship the ship
     * @param registry where component health is committed
     * @param tick the simulation stamp: it paces the interval and is written on the record
     * @return how many components lost health
     */
    public int harm(ShipHandle ship, ComponentRegistry registry, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(tick, "tick");
        if (!persist) {
            return 0;
        }
        ShipKey key = ship.ship();
        ThermalHarm harm = claimedHarm.remove(key);
        if (harm == null) {
            harm = dueHarm(key, tick);
        }
        if (!harm.active()) {
            return 0;
        }
        int applied = 0;
        for (ComponentRecord record : ThermalStrikeOrder.choose(registry.recordsOf(key), harm.strikes())) {
            int next = Math.max(0, record.health().current() - harm.healthEach());
            ComponentOperatingState state = record.operatingState();
            if (next == 0) {
                state = ComponentOperatingState.DESTROYED;
            } else if (next < record.health().current() && state == ComponentOperatingState.OPERATIONAL) {
                state = ComponentOperatingState.DEGRADED; // the same rule weapon damage follows
            }
            ComponentResult<ComponentRecord> updated = registry.update(
                    record.key(),
                    key,
                    record.revision(),
                    record.health().withCurrent(next),
                    state,
                    record.extension(),
                    ComponentCause.DAMAGE,
                    tick);
            if (updated.isAvailable()) {
                applied++;
            }
        }
        if (applied > 0) {
            LOGGER.info("Voidcraft heat struck {} component(s) on ship {}", applied, key.value());
        }
        return applied;
    }

    /**
     * The harm due on this tick, advancing the interval clock when the interval fires.
     *
     * @param key the ship
     * @param tick the simulation stamp
     * @return the harm, or {@link ThermalHarm#NONE}
     */
    private ThermalHarm dueHarm(ShipKey key, TickStamp tick) {
        if (!persist) {
            return ThermalHarm.NONE;
        }
        // A ship not sampled now (restored, absent, or space unavailable) is not struck for a stale temperature.
        if (runtime.book().reading(key).isEmpty()) {
            nextHarm.remove(key);
            return ThermalHarm.NONE;
        }
        ThermalBand band = ThermalBand.of(runtime.book().state(key, tuning).hullCelsius(), tuning);
        ThermalHarm harm = ThermalHarm.forBand(band, tuning);
        if (!harm.active()) {
            nextHarm.remove(key);
            return ThermalHarm.NONE;
        }
        long now = tick.tick();
        Long due = nextHarm.get(key);
        if (due == null || now < due) {
            if (due == null) {
                nextHarm.put(key, now + harm.intervalTicks());
            }
            return ThermalHarm.NONE;
        }
        nextHarm.put(key, now + harm.intervalTicks());
        return harm;
    }

    /**
     * Advances one person's dose and returns the hit points due now. Call once a tick for every
     * player: aboard, at the ship's transmitted rate; ashore, at zero, so they heal.
     *
     * @param person the player
     * @param aboard the ship they stand on, if any
     * @param tick the simulation tick
     * @return the hurt, or zero
     */
    public float crewStrike(UUID person, Optional<ShipKey> aboard, long tick) {
        Objects.requireNonNull(person, "person");
        Objects.requireNonNull(aboard, "aboard");
        if (!persist) {
            return 0.0f;
        }
        double rate = aboard.flatMap(runtime.book()::reading)
                .map(reading -> reading.sample().doseRateNanoGrayPerSecond())
                .orElse(0.0);
        return crew.step(person, rate, tick, tuning);
    }

    /**
     * A person's accumulated dose.
     *
     * @param person the player
     * @return the dose
     */
    public CrewDoseState crewDose(UUID person) {
        return crew.dose(person);
    }

    /**
     * A new body after death carries no dose.
     *
     * @param person the player
     */
    public void forgetCrew(UUID person) {
        crew.forget(person);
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
     * One ship's P6 measurement: the block this tick's solve bought, and her pose for {@link #sample}.
     *
     * @param ship the ship
     * @param allocation this tick's solve, empty when she has no power network
     * @param state the server's ship frames
     * @return her pose, empty when she has no frame
     */
    public Optional<EnvironmentRuntime.ShipPose> measure(
            ShipHandle ship, Optional<PowerAllocationView> allocation, ShipStatePort state) {
        return measure(ship, allocation, state, (dimension, height) -> Optional.empty());
    }

    /**
     * As {@link #measure(ShipHandle, Optional, ShipStatePort)}, with the planets' surface dimensions, so a ship in a
     * world's air feels its temperature and heats with speed.
     *
     * @param ship the ship
     * @param allocation this tick's solve
     * @param state the server's ship frames and motion
     * @param air the body whose air a dimension and height are in
     * @return her pose, empty when she has no frame
     */
    public Optional<EnvironmentRuntime.ShipPose> measure(
            ShipHandle ship, Optional<PowerAllocationView> allocation, ShipStatePort state,
            java.util.function.BiFunction<DimensionKey, Double, Optional<CelestialKey>> air) {
        Objects.requireNonNull(air, "air");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(allocation, "allocation");
        EnvironmentProtection protection = EnvironmentProtection.NONE;
        if (allocation.isPresent()) {
            protection = achieved(ship.ship(), allocation.get(), state.frameOf(ship).value());
        } else {
            discard(ship.ship());
        }
        Optional<EnvironmentRuntime.ShipPose> pose = poseOf(ship, state, protection)
                .map(found -> found.hulledBy(hulls.getOrDefault(ship.ship(), OptionalInt.empty())));
        if (pose.isEmpty() || pose.get().inSpace()) {
            return pose;
        }
        Optional<CelestialKey> body = state.frameOf(ship).value()
                .flatMap(frame -> air.apply(frame.dimension(), frame.worldAnchor().y()));
        double speed = state.kinematicsOf(ship).value()
                .map(motion -> motion.linearVelocityMetresPerSecond())
                .map(v -> Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z()))
                .orElse(0.0);
        return pose.map(found -> found.onSurface(body, speed));
    }

    /**
     * ENV-F8: the reactor loops' spare capacity, which also carries heat out of the interior. A damaged or scrammed
     * loop removes less, so cooling damage is felt aboard.
     *
     * @param pose the ship's pose
     * @param reactors her last thermal view, empty when she has no reactor
     * @return the pose with its cooling
     */
    public static EnvironmentRuntime.ShipPose cooled(
            EnvironmentRuntime.ShipPose pose, Optional<ReactorThermalView> reactors) {
        int units = reactors.map(view -> view.reactors().values().stream()
                        .mapToInt(status -> Math.max(0, status.coolingCapacity() - status.heatIn()))
                        .sum())
                .orElse(0);
        return pose.cooledBy(units);
    }

    /**
     * ENV-F7: surveys one ship's outer hull material when she is due, at most one ship a tick.
     *
     * @param ship the ship
     * @param blocks her blocks
     * @param catalog the materials
     * @param tick the simulation tick
     */
    public void surveyHull(ShipHandle ship, ShipBlockPort blocks, MaterialCatalog catalog, long tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(catalog, "catalog");
        ShipKey key = ship.ship();
        if (!persist || surveyedAt == tick || tick < nextSurvey.getOrDefault(key, Long.MIN_VALUE)) {
            return;
        }
        ShipResult<BlockRegion> extent = blocks.extentOf(ship);
        if (!extent.isAvailable()) {
            return;
        }
        surveyedAt = tick;
        nextSurvey.put(key, tick + SURVEY_EVERY_TICKS);
        OptionalInt surveyed = HullSurvey.attenuation(extent.orElseThrow(), cell -> {
            ShipResult<BlockSample> read = blocks.sample(ship, cell);
            // A cell that cannot be read ends its ray, so what lies behind it is never taken for the skin.
            return read.isAvailable()
                    ? read.value().filter(BlockSample::solid).map(BlockSample::type)
                    : Optional.of(HullSurvey.UNREAD);
        }, catalog, tuning.hullAttenuationPermille());
        // A survey that met nothing readable says nothing, so the last good one stands.
        surveyed.ifPresent(permille -> hulls.put(key, surveyed));
    }

    /**
     * Samples due ships and, every {@link #SAVE_EVERY_TICKS} celestial ticks, writes the book.
     *
     * @param poses active ships this tick
     * @param registry admitted stars
     * @param tick the simulation tick, so slow motion slows the heating too
     * @param celestialTick the overworld game time the sky uses
     * @param layout the sector layout
     */
    public void sample(
            List<EnvironmentRuntime.ShipPose> poses,
            CelestialRegistry registry,
            long tick,
            long celestialTick,
            SectorLayout layout) {
        runtime.tick(poses, registry, tick, celestialTick, layout);
        if (persist && tick > 0L && tick % SAVE_EVERY_TICKS == 0L) {
            save();
        }
    }

    /**
     * ENV-F5: after {@link #sample}, moves heat through the rooms of each ship just sampled.
     *
     * @param poses this tick's ships
     * @param tick the simulation tick
     * @param topology each ship's published compartments
     */
    public void conduct(List<EnvironmentRuntime.ShipPose> poses, long tick,
            java.util.function.Function<ShipKey, Optional<CompartmentPublishedView>> topology) {
        Objects.requireNonNull(poses, "poses");
        Objects.requireNonNull(topology, "topology");
        for (EnvironmentRuntime.ShipPose pose : poses) {
            ShipKey ship = pose.ship();
            if (!runtime.book().sampledAt(ship, tick)) {
                continue;
            }
            Optional<CompartmentPublishedView> view = topology.apply(ship);
            if (view.isEmpty() || view.get().dirty() || !view.get().ownershipValid()) {
                // While the layout is being rebuilt, the rooms last stepped still are the interior.
                CompartmentHeat held = rooms.get(ship);
                if (held != null) {
                    held.meanRoom().ifPresent(interior -> runtime.book().conducted(ship, interior, tuning));
                }
                continue;
            }
            List<CompartmentHeat.Room> published = view.get().compartments().entrySet().stream()
                    .map(entry -> new CompartmentHeat.Room(entry.getKey().value(), entry.getValue().volumeCells(),
                            entry.getValue().boundaryFaces(), entry.getValue().breached()))
                    .toList();
            List<CompartmentHeat.Door> doors = view.get().connections().values().stream()
                    .filter(connection -> connection.open() && connection.endpoints().size() == 2)
                    .map(connection -> new CompartmentHeat.Door(
                            connection.endpoints().get(0).value(), connection.endpoints().get(1).value()))
                    .toList();
            ShipThermalState thermal = runtime.book().state(ship, tuning);
            long since = Math.min(tick - roomsAt.getOrDefault(ship, tick), 10L * tuning.sampleIntervalTicks());
            roomsAt.put(ship, tick);
            rooms.computeIfAbsent(ship, key -> new CompartmentHeat()).step(published, doors,
                    thermal.interiorCelsius(), runtime.behindHullCelsius(pose, thermal.hullCelsius()),
                    thermal.hullCelsius(), Math.max(0L, since) / 20.0,
                    tuning.interiorTimeConstantSeconds());
            rooms.get(ship).meanRoom().ifPresent(interior -> runtime.book().conducted(ship, interior, tuning));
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
            if (crewWritable) {
                store.saveCrew(crew.doses());
            }
        } catch (RuntimeException failed) {
            LOGGER.error("Voidcraft environmental state did not flush", failed);
        }
    }

    /**
     * What a crew member reads about the space around their ship, from the last sample.
     *
     * @param ship the ship
     * @return empty while the engine is off or the ship has not been sampled
     */
    public Optional<EnvironmentReadout> readout(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        if (!persist) {
            return Optional.empty();
        }
        CompartmentHeat heat = rooms.get(ship);
        return runtime.book().reading(ship).map(reading -> EnvironmentReadout.of(reading, tuning))
                .map(readout -> heat == null ? readout : heat.hottestRoom()
                        .stream().mapToObj(readout::withHottest).findFirst().orElse(readout));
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
