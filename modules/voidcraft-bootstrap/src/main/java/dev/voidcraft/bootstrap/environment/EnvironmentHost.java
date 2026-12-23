package dev.voidcraft.bootstrap.environment;

import dev.voidcraft.application.damage.DamageTickDriver;
import dev.voidcraft.bootstrap.match.MatchArena;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.environment.EnvironmentRuntime;
import dev.voidcraft.domain.environment.HullFaceSurvey;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.MaterialCatalog;
import dev.voidcraft.model.environment.CompartmentHeat;
import dev.voidcraft.model.environment.CrewDoseMath;
import dev.voidcraft.model.environment.CrewDoseState;
import dev.voidcraft.model.environment.CrewExposureLedger;
import dev.voidcraft.model.environment.EnvironmentHullStrike;
import dev.voidcraft.model.environment.EnvironmentLoad;
import dev.voidcraft.model.environment.EnvironmentProtection;
import dev.voidcraft.model.environment.EnvironmentReadout;
import dev.voidcraft.model.environment.EnvironmentReport;
import dev.voidcraft.model.environment.EnvironmentStrikes;
import dev.voidcraft.model.environment.EnvironmentSwitch;
import dev.voidcraft.model.environment.EnvironmentTuning;
import dev.voidcraft.model.environment.EnvironmentTuningParser;
import dev.voidcraft.model.environment.EnvironmentWorlds;
import dev.voidcraft.model.environment.ExposureAttenuator;
import dev.voidcraft.model.environment.ExposureContext;
import dev.voidcraft.model.environment.FaceExposure;
import dev.voidcraft.model.environment.HullFaces;
import dev.voidcraft.model.environment.ShelterField;
import dev.voidcraft.model.environment.ShipEnvironmentBook;
import dev.voidcraft.model.environment.ShipThermalState;
import dev.voidcraft.model.environment.StellarCatalog;
import dev.voidcraft.model.environment.StellarExposure;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorThermalView;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.environment.FileEnvironmentStore;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Properties;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server's environmental engine: config, the world directory, and one budgeted sample a tick (ADR-0180,
 * issue #1055).
 *
 * <p>The sky's energy is delivered through the ship's own systems, in the order it reaches them:
 *
 * <ol>
 *   <li>P6: a bounded survey of her faces ({@link HullFaceSurvey}) says how much hull each presents and what its
 *       layers are; her pose carries what her equipment stopped last sample and the share of the interior's heat her
 *       reactor loops actually carried away.</li>
 *   <li>P8, after the shields commit ({@link #absorb}): each face's energy, by her size and how squarely it meets the
 *       source, is spent against that face's shield charge ({@link ShieldSink}), then the polarized section behind it
 *       ({@link FieldSink}); what is left reaches the plating. That ratio is the block the next sample integrates.</li>
 *   <li>P7 ({@link #submitStrikes}): what reached the plating is struck onto real hull cells on the lit side, and
 *       equipment in a room hotter than the damage line takes a point strike, both through the damage pipeline, so
 *       armour, toughness, integrity and component class decide what is lost.</li>
 * </ol>
 *
 * <p>No distance, band or count decides harm: a face holds while its emitters recharge what arrives on it.
 * {@code -Dvoidcraft.environment=off} does not read or write the world directory; a bad config file leaves the engine
 * off.
 */
public final class EnvironmentHost {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/environment");

    /** How often a live book is written, in simulation ticks. Shutdown also writes. */
    static final int SAVE_EVERY_TICKS = 600;

    /** A hull's faces are surveyed again this often, or sooner when her extent changes. */
    static final int SURVEY_EVERY_TICKS = 600;

    /** Components checked for an overheated room per ship per sample. */
    static final int ROOM_CHECKS_PER_SAMPLE = 256;

    /** Hull cells remembered as scorched per ship, the oldest forgotten first. */
    public static final int MAX_SCORCHED = 4_096;

    /**
     * Where a face's environmental energy is spent against her shield face.
     */
    @FunctionalInterface
    public interface ShieldSink {
        /**
         * @param ship the incarnation
         * @param face the face
         * @param energy what arrived on it
         * @param tick the tick
         * @return what the face took
         */
        int absorb(ShipHandle ship, ShieldRegion face, int energy, TickStamp tick);

        /** No shields. */
        ShieldSink NONE = (ship, face, energy, tick) -> 0;
    }

    /**
     * Where what got past a shield face is spent against the polarized section behind it.
     */
    @FunctionalInterface
    public interface FieldSink {
        /**
         * @param ship the incarnation
         * @param face the section
         * @param energy what reached it
         * @return what the section took
         */
        int absorb(ShipHandle ship, ShieldRegion face, int energy);

        /** No hull field. */
        FieldSink NONE = (ship, face, energy) -> 0;
    }

    private final EnvironmentRuntime runtime;
    private final EnvironmentTuning tuning;
    private final FileEnvironmentStore store;
    private final boolean persist;
    private final CrewExposureLedger crew = new CrewExposureLedger();
    private boolean crewWritable = true;

    /** Each ship's surveyed faces, the survey in progress, and when to look again. */
    private final Map<ShipKey, HullFaces> faces = new HashMap<>();
    private final Map<ShipKey, HullFaceSurvey> surveying = new HashMap<>();
    private final Map<ShipKey, BlockRegion> surveyedBox = new HashMap<>();
    private final Map<ShipKey, Long> nextSurvey = new HashMap<>();
    private final Map<ShipKey, Long> surveyGeneration = new HashMap<>();
    private long surveyTick = Long.MIN_VALUE;
    private int surveyBudget;

    /** The last ledger: what arrived on each face and what took it. */
    private final Map<ShipKey, EnvironmentLoad> loads = new HashMap<>();
    private final Map<ShipKey, Long> absorbedAt = new HashMap<>();
    /** Each ship's fractions of an energy unit carried to her next sample, by face. */
    private final Map<ShipKey, double[]> carried = new HashMap<>();
    private final Map<ShipKey, OptionalInt> hullStops = new HashMap<>();

    /** When each patch of hull was last struck, and where each ship's strikes resume. */
    private final Map<ShipKey, Map<BlockCell, Long>> struckAt = new HashMap<>();
    private final Map<ShipKey, Integer> strikeCursor = new HashMap<>();
    private final Map<ShipKey, Integer> roomCursor = new HashMap<>();
    private final Map<ShipKey, Map<BlockCell, Long>> roomStruckAt = new HashMap<>();
    /** Strikes submitted for each ship since this run began. */
    private final Map<ShipKey, Long> lastStrikes = new HashMap<>();
    /** The last reason the damage pipeline refused one of a ship's strikes, for the inspect line. */
    private final Map<ShipKey, String> refusals = new HashMap<>();

    /** ENV-F5: room temperatures, derived and never saved. */
    private final Map<ShipKey, CompartmentHeat> rooms = new HashMap<>();
    private final Map<ShipKey, Long> roomsAt = new HashMap<>();

    /** Hull cells environmental strikes have damaged, for the scorch presentation. */
    private final Map<ShipKey, LinkedHashMap<BlockCell, Long>> scorched = new HashMap<>();
    /** Bumped whenever a ship's scorch marks change, so a client is sent the list only when it did. */
    private final Map<ShipKey, Integer> scorchVersions = new HashMap<>();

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
     * The tuning in force.
     *
     * @return the tuning
     */
    public EnvironmentTuning tuning() {
        return tuning;
    }

    /**
     * Whether the engine runs.
     *
     * @return false while killed or disabled
     */
    public boolean running() {
        return persist;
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
        faces.remove(ship);
        surveying.remove(ship);
        surveyedBox.remove(ship);
        nextSurvey.remove(ship);
        surveyGeneration.remove(ship);
        loads.remove(ship);
        absorbedAt.remove(ship);
        carried.remove(ship);
        hullStops.remove(ship);
        struckAt.remove(ship);
        strikeCursor.remove(ship);
        roomCursor.remove(ship);
        roomStruckAt.remove(ship);
        lastStrikes.remove(ship);
        refusals.remove(ship);
        scorched.remove(ship);
        scorchVersions.remove(ship);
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
     * Heat the previous sample's hull delivers to the reactors this tick.
     *
     * <p>Zero at or below the warning line, where heat first does harm, and zero when this run has not sampled the
     * ship. Above it, the heat is the hull's degrees over the line, rounded. It is the ship's whole load: her
     * reactors share it, and what their loops cannot reject is what heats her interior.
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
     * Advances one person's dose and returns the hit points due now. Call once a tick for every player: aboard, at
     * the ship's transmitted rate; ashore, at zero, so they heal.
     *
     * @param person the player
     * @param aboard the ship they stand on, if any
     * @param tick the simulation tick
     * @return the hurt, or zero
     */
    public float crewStrike(UUID person, Optional<ShipKey> aboard, long tick) {
        return crewStrike(person, aboard, false, tick);
    }

    /**
     * As {@link #crewStrike(UUID, Optional, long)}, knowing where aboard they stand: a person in a breached room or
     * outside every room (on the hull, in an open bay) has no hull between them and the sky, only the shields and the
     * polarization.
     *
     * @param person the player
     * @param aboard the ship they stand on, if any
     * @param exposed whether no sealed hull stands between them and the sky
     * @param tick the simulation tick
     * @return the hurt, or zero
     */
    public float crewStrike(UUID person, Optional<ShipKey> aboard, boolean exposed, long tick) {
        Objects.requireNonNull(person, "person");
        Objects.requireNonNull(aboard, "aboard");
        if (!persist) {
            return 0.0f;
        }
        double rate = aboard.flatMap(runtime.book()::reading)
                .map(reading -> exposed ? exposedRate(reading) : reading.sample().doseRateNanoGrayPerSecond())
                .orElse(0.0);
        return crew.step(person, rate, tick, tuning);
    }

    private double exposedRate(ShipEnvironmentBook.Reading reading) {
        StellarExposure exposure = reading.exposure();
        int block = reading.protection().radiationBlockPermille();
        return CrewDoseMath.rateNanoGrayPerSecond(exposure.solarMultiples(), exposure.radiationIndexPermille(), block,
                0, tuning) + CrewDoseMath.transmittedExternal(exposure.context().beltNanoGrayPerSecond(), block, 0);
    }

    /**
     * Whether a ship-local cell is open to the sky: outside every room, or in a breached one.
     *
     * @param view the ship's published compartments
     * @param cell where the person stands
     * @return true when no sealed hull stands around them
     */
    public static boolean exposedAt(Optional<CompartmentPublishedView> view, BlockCell cell) {
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(cell, "cell");
        if (view.isEmpty() || view.get().dirty() || !view.get().ownershipValid()) {
            return false; // while the layout rebuilds, nobody is moved out of their room
        }
        Optional<CompartmentId> room = view.get().lookup().compartmentAt(cell)
                .or(() -> view.get().lookup().compartmentAt(cell.offset(0, 1, 0)));
        return room.map(id -> {
            var aggregates = view.get().compartments().get(id);
            return aggregates == null || aggregates.breached();
        }).orElse(true);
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
     * The rate a person aboard a ship is taking now, for their own screen.
     *
     * @param aboard the ship they stand on
     * @param exposed whether no sealed hull stands around them
     * @return nanogray per second, zero ashore or unsampled
     */
    public double crewRate(Optional<ShipKey> aboard, boolean exposed) {
        if (!persist) {
            return 0.0;
        }
        return aboard.flatMap(runtime.book()::reading)
                .map(reading -> exposed ? exposedRate(reading) : reading.sample().doseRateNanoGrayPerSecond())
                .orElse(0.0);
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
     * One ship's P6 pose: where she is, what her equipment stopped in the last ledger, and her lit hull's ionizing
     * stop. A ship with no frame is absent. Space is only {@code voidcraft:space}.
     *
     * @param ship the ship
     * @param state the server's ship frames and motion
     * @return her pose
     */
    public Optional<EnvironmentRuntime.ShipPose> measure(ShipHandle ship, ShipStatePort state) {
        return measure(ship, state, (dimension, height) -> Optional.empty());
    }

    /**
     * As {@link #measure(ShipHandle, ShipStatePort)}, with the planets' surface dimensions, so a ship in a world's air
     * feels its temperature and heats with speed on the side she moves toward.
     *
     * @param ship the ship
     * @param state the server's ship frames and motion
     * @param air the body whose air a dimension and height are in
     * @return her pose, empty when she has no frame
     */
    public Optional<EnvironmentRuntime.ShipPose> measure(
            ShipHandle ship, ShipStatePort state, BiFunction<DimensionKey, Double, Optional<CelestialKey>> air) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(air, "air");
        ShipResult<ShipFrame> frame = state.frameOf(ship);
        if (!frame.isAvailable()) {
            return Optional.empty();
        }
        ShipFrame found = frame.orElseThrow();
        WorldPoint at = found.worldAnchor();
        boolean inSpace = "voidcraft:space".equals(found.dimension().toString());
        EnvironmentProtection protection = loads.getOrDefault(ship.ship(), EnvironmentLoad.NONE).protection();
        EnvironmentRuntime.ShipPose pose = new EnvironmentRuntime.ShipPose(
                ship.ship(), at.x(), at.y(), at.z(), inSpace, protection)
                .hulledBy(hullStops.getOrDefault(ship.ship(), OptionalInt.empty()));
        if (inSpace) {
            return Optional.of(pose);
        }
        Optional<CelestialKey> body = air.apply(found.dimension(), at.y());
        WorldVector velocity = state.kinematicsOf(ship).value()
                .map(motion -> motion.linearVelocityMetresPerSecond())
                .orElse(WorldVector.ZERO);
        return Optional.of(pose.onSurface(body, velocity.x(), velocity.y(), velocity.z()));
    }

    /**
     * ENV-F8: the share of her interior's heat the reactor loops actually carried away: what they removed of the heat
     * they were given (the hull's load included). A scrammed, damaged or boiled-dry loop removes less, and with no
     * reactor nothing is carried away, so cooling damage is felt aboard.
     *
     * @param pose the ship's pose
     * @param reactors her last thermal view, empty when she has no reactor
     * @return the pose with its cooling
     */
    public static EnvironmentRuntime.ShipPose cooled(
            EnvironmentRuntime.ShipPose pose, Optional<ReactorThermalView> reactors) {
        return pose.cooledBy(coolingFraction(reactors));
    }

    /**
     * What the reactor loops removed of the heat they carried this tick.
     *
     * @param reactors her last thermal view
     * @return 0 to 1; 1 when the loops carry nothing and still circulate, 0 with no reactor or no circulation
     */
    public static double coolingFraction(Optional<ReactorThermalView> reactors) {
        if (reactors.isEmpty() || reactors.get().reactors().isEmpty()) {
            return 0.0;
        }
        long in = 0;
        long removed = 0;
        long capacity = 0;
        for (ReactorStatus status : reactors.get().reactors().values()) {
            in += Math.max(0, status.heatIn());
            removed += Math.max(0, status.heatRemoved());
            capacity += Math.max(0, status.coolingCapacity());
        }
        if (in <= 0) {
            return capacity > 0 ? 1.0 : 0.0;
        }
        return Math.min(1.0, (double) removed / in);
    }

    /**
     * ENV-F7: surveys a ship's faces when she is due, within a read budget shared by every ship this tick.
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
        if (!persist) {
            return;
        }
        if (surveyTick != tick) {
            surveyTick = tick;
            surveyBudget = tuning.surveyReadsPerTick();
        }
        if (surveyBudget <= 0) {
            return;
        }
        ShipKey key = ship.ship();
        HullFaceSurvey job = surveying.get(key);
        if (job == null) {
            ShipResult<BlockRegion> extent = blocks.extentOf(ship);
            if (!extent.isAvailable()) {
                return;
            }
            BlockRegion box = extent.orElseThrow();
            boolean moved = !box.equals(surveyedBox.get(key));
            if (!moved && tick < nextSurvey.getOrDefault(key, Long.MIN_VALUE)) {
                return;
            }
            long generation = surveyGeneration.merge(key, 1L, Long::sum);
            job = new HullFaceSurvey(box, catalog, tuning, generation);
            surveying.put(key, job);
            surveyedBox.put(key, box);
        }
        long before = job.reads();
        boolean done = job.advance(cell -> {
            ShipResult<BlockSample> read = blocks.sample(ship, cell);
            return read.isAvailable()
                    ? read.value().filter(BlockSample::solid).map(BlockSample::type)
                    : Optional.of(HullFaceSurvey.UNREAD);
        }, surveyBudget);
        surveyBudget -= (int) Math.min(Integer.MAX_VALUE, job.reads() - before);
        if (done) {
            surveying.remove(key);
            nextSurvey.put(key, tick + SURVEY_EVERY_TICKS);
            HullFaces result = job.result();
            boolean anyHull = result.faces().values().stream().anyMatch(face -> !face.patches().isEmpty());
            // A survey that met no readable hull says nothing, so the last good one stands.
            if (anyHull) {
                faces.put(key, result);
                struckAt.remove(key);
            }
        }
    }

    /**
     * Marks a ship's survey stale, so her next due tick reads her faces again: after a strike burned through.
     *
     * @param ship the ship
     */
    public void resurvey(ShipKey ship) {
        nextSurvey.remove(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * Samples due ships and, every {@link #SAVE_EVERY_TICKS} simulation ticks, writes the book.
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
     * P8, after the shields commit: spends the energy each face of a ship just sampled took this interval against her
     * own shield face, then her polarized section, and keeps what got through for the next sample and for strikes.
     *
     * @param ship the ship
     * @param state her frame, which turns the source's direction into her own axes
     * @param shields her shield faces
     * @param fields her polarized hull
     * @param tick the simulation tick
     * @return the ledger, {@link EnvironmentLoad#NONE} when she was not sampled this tick
     */
    public EnvironmentLoad absorb(ShipHandle ship, ShipStatePort state, ShieldSink shields, FieldSink fields,
            TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(shields, "shields");
        Objects.requireNonNull(fields, "fields");
        Objects.requireNonNull(tick, "tick");
        ShipKey key = ship.ship();
        if (!persist || !runtime.book().sampledAt(key, tick.tick())) {
            return loads.getOrDefault(key, EnvironmentLoad.NONE);
        }
        Optional<ShipEnvironmentBook.Reading> reading = runtime.book().reading(key);
        ShipResult<ShipFrame> frame = state.frameOf(ship);
        if (reading.isEmpty() || !frame.isAvailable()) {
            // Nothing measured: no stale ledger may stand in for this sample.
            loads.remove(key);
            return EnvironmentLoad.NONE;
        }
        long last = absorbedAt.getOrDefault(key, tick.tick() - tuning.sampleIntervalTicks());
        // A ship back from an absence meets one or two intervals' energy, not the whole gap in one lump.
        long elapsed = Math.max(1L, Math.min(tick.tick() - last, 2L * tuning.sampleIntervalTicks()));
        absorbedAt.put(key, tick.tick());
        StellarExposure exposure = reading.get().exposure();
        Map<ShieldRegion, Double> weights = FaceExposure.weights(towardModel(exposure.context(), frame.orElseThrow()));
        HullFaces hull = faces.getOrDefault(key, HullFaces.NONE);
        hullStops.put(key, hull.stopPermille(weights));
        EnvironmentLoad load = EnvironmentLoad.arriving(hull, weights, exposure.solarMultiples(),
                exposure.radiationIndexPermille(), elapsed / 20.0, tuning,
                carried.computeIfAbsent(key, ignored -> new double[EnvironmentLoad.CARRY]));
        for (EnvironmentLoad.FaceLoad face : load.faces()) {
            EnvironmentLoad.FaceLoad spent = face.withShield(
                    Math.max(0, shields.absorb(ship, face.face(), face.incoming(), tick)));
            int past = spent.incoming() - spent.shieldAbsorbed();
            spent = spent.withField(Math.max(0, fields.absorb(ship, face.face(), past)));
            load = load.with(spent);
        }
        loads.put(key, load);
        return load;
    }

    /**
     * P7, before the damage queue resolves: strikes what reached a ship's plating onto real hull cells on the lit
     * side, and equipment in a room hotter than the damage line, through the damage pipeline.
     *
     * <p>A patch of hull is struck at most once an exposure window, with one window's energy per cell, so armour
     * meets the same strike whatever the ship's size; at most {@link EnvironmentTuning#raysPerSample()} strikes a
     * sample. A strike whose energy cannot beat the patch's surveyed armour is not sent. A refused submit ends the
     * ship's strikes for this tick.
     *
     * @param ship the ship
     * @param state her frame
     * @param damage the damage driver
     * @param registry her components, for the equipment in hot rooms
     * @param topology her published compartments
     * @param tick the simulation tick
     * @return how many strikes were submitted
     */
    public int submitStrikes(ShipHandle ship, ShipStatePort state, DamageTickDriver damage, ComponentRegistry registry,
            Function<ShipKey, Optional<CompartmentPublishedView>> topology, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(damage, "damage");
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(tick, "tick");
        ShipKey key = ship.ship();
        // Strikes follow the samples: once a sample, so the per-sample budget is one, and a ship not sampled this
        // tick costs nothing here.
        if (!persist || !runtime.book().sampledAt(key, tick.tick())) {
            return 0;
        }
        EnvironmentLoad load = loads.get(key);
        Optional<Long> version = damage.boundFrameVersion(ship);
        ShipResult<ShipFrame> frame = state.frameOf(ship);
        if (version.isEmpty() || !frame.isAvailable()) {
            refusals.put(key, version.isEmpty() ? "NO_BOUND_FRAME" : "NO_FRAME");
            return 0;
        }
        int budget = tuning.raysPerSample();
        int submitted = 0;
        long window = Math.max(1L, Math.round(tuning.exposureWindowSeconds() * 20.0));
        if (load != null && !load.faces().isEmpty()) {
            submitted += hullStrikes(ship, frame.orElseThrow(), version.get(), damage, load, tick.tick(), window,
                    budget);
        }
        if (submitted < budget) {
            submitted += roomStrikes(ship, frame.orElseThrow(), version.get(), damage, registry,
                    topology.apply(key), tick.tick(), window, budget - submitted);
        }
        lastStrikes.merge(key, (long) submitted, Long::sum);
        return submitted;
    }

    private int hullStrikes(ShipHandle ship, ShipFrame frame, long version, DamageTickDriver damage,
            EnvironmentLoad load, long now, long window, int budget) {
        ShipKey key = ship.ship();
        HullFaces hull = faces.get(key);
        Optional<ModelVector> toward = runtime.book().reading(key)
                .flatMap(reading -> towardModel(reading.exposure().context(), frame));
        if (hull == null || toward.isEmpty() || budget <= 0) {
            refusals.put(key, hull == null ? "UNSURVEYED" : toward.isEmpty() ? "NO_DIRECTION" : "NO_BUDGET");
            return 0;
        }
        List<Candidate> candidates = new ArrayList<>();
        for (EnvironmentLoad.FaceLoad face : load.faces()) {
            int energy = EnvironmentStrikes.hullStrikeEnergy(load.residualThermalPerCellSecond(face.face()), tuning);
            HullFaces.Face surveyed = hull.faces().get(face.face());
            if (energy <= 0 || surveyed == null) {
                continue;
            }
            for (HullFaces.Patch patch : surveyed.patches()) {
                if (energy > patch.armorClass()) {
                    candidates.add(new Candidate(patch.cell(), energy));
                }
            }
        }
        if (candidates.isEmpty()) {
            refusals.put(key, "ARMOUR_HOLDS");
            return 0;
        }
        Map<BlockCell, Long> clock = struckAt.computeIfAbsent(key, ignored -> new HashMap<>());
        BlockRegion box = surveyedBox.getOrDefault(key, BlockRegion.of(candidates.get(0).cell()));
        int start = Math.floorMod(strikeCursor.getOrDefault(key, 0), candidates.size());
        int sent = 0;
        int examined = 0;
        int index = start;
        while (sent < budget && examined < candidates.size()) {
            Candidate candidate = candidates.get(index);
            index = (index + 1) % candidates.size();
            examined++;
            Long struck = clock.get(candidate.cell());
            if (struck != null && now - struck < window) {
                continue;
            }
            int approach = approachCells(candidate.cell(), toward.get(), box);
            DamageRequest request = EnvironmentHullStrike.ray(ship, version, frame, candidate.cell(), toward.get(),
                    approach, candidate.energy(), damage.mintRequestSequence(ship));
            if (!submit(damage, request, key)) {
                break;
            }
            clock.put(candidate.cell(), now);
            sent++;
        }
        strikeCursor.put(key, index);
        return sent;
    }

    private int roomStrikes(ShipHandle ship, ShipFrame frame, long version, DamageTickDriver damage,
            ComponentRegistry registry, Optional<CompartmentPublishedView> view, long now, long window, int budget) {
        ShipKey key = ship.ship();
        CompartmentHeat heat = rooms.get(key);
        if (heat == null || heat.hottest() <= tuning.damageCelsius() || view.isEmpty() || view.get().dirty()
                || !view.get().ownershipValid() || budget <= 0) {
            return 0;
        }
        List<ComponentRecord> records = registry.recordsOf(key);
        if (records.isEmpty()) {
            return 0;
        }
        Map<BlockCell, Long> clock = roomStruckAt.computeIfAbsent(key, ignored -> new HashMap<>());
        int start = Math.floorMod(roomCursor.getOrDefault(key, 0), records.size());
        int checks = Math.min(ROOM_CHECKS_PER_SAMPLE, records.size());
        int sent = 0;
        int index = start;
        for (int i = 0; i < checks && sent < budget; i++) {
            ComponentRecord record = records.get(index);
            index = (index + 1) % records.size();
            if (!record.health().isIntact()) {
                continue;
            }
            BlockCell cell = record.placement().cell();
            Long struck = clock.get(cell);
            if (struck != null && now - struck < window) {
                continue;
            }
            double celsius = roomCelsius(view.get(), heat, cell);
            int energy = EnvironmentStrikes.roomStrikeEnergy(celsius, tuning);
            if (energy <= 0) {
                continue;
            }
            DamageRequest request = EnvironmentHullStrike.room(ship, version, frame, cell, energy,
                    damage.mintRequestSequence(ship));
            if (!submit(damage, request, key)) {
                break;
            }
            clock.put(cell, now);
            sent++;
        }
        roomCursor.put(key, index);
        return sent;
    }

    /** The hottest room beside a component's cell, NaN when it borders none. */
    private static double roomCelsius(CompartmentPublishedView view, CompartmentHeat heat, BlockCell cell) {
        double hottest = Double.NaN;
        int[][] around = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int[] d : around) {
            Optional<CompartmentId> room = view.lookup().compartmentAt(cell.offset(d[0], d[1], d[2]));
            if (room.isPresent()) {
                double celsius = heat.celsius(room.get().value());
                if (!Double.isNaN(celsius) && (Double.isNaN(hottest) || celsius > hottest)) {
                    hottest = celsius;
                }
            }
        }
        return hottest;
    }

    private boolean submit(DamageTickDriver damage, DamageRequest request, ShipKey ship) {
        try {
            var submitted = damage.submit(DamageOrigin.SERVER, request);
            if (!submitted.isAvailable()) {
                String fault = submitted.fault().map(f -> f.code().toString()).orElse("unknown");
                refusals.put(ship, fault);
                LOGGER.debug("Voidcraft environmental strike on ship {} was refused: {}", ship.value(), fault);
                return false;
            }
            return true;
        } catch (RuntimeException failed) {
            refusals.put(ship, failed.getClass().getSimpleName());
            LOGGER.warn("Voidcraft environmental strike on ship {} failed", ship.value(), failed);
            return false;
        }
    }

    /** Cells from a hull cell to just outside her box, along the direction to the source. */
    static int approachCells(BlockCell cell, ModelVector toward, BlockRegion box) {
        double length = toward.length();
        double[] c = {cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5};
        double[] u = {toward.x() / length, toward.y() / length, toward.z() / length};
        double[] lo = {box.min().x(), box.min().y(), box.min().z()};
        double[] hi = {box.max().x() + 1.0, box.max().y() + 1.0, box.max().z() + 1.0};
        double exit = Double.POSITIVE_INFINITY;
        for (int axis = 0; axis < 3; axis++) {
            if (u[axis] > 1e-9) {
                exit = Math.min(exit, (hi[axis] - c[axis]) / u[axis]);
            } else if (u[axis] < -1e-9) {
                exit = Math.min(exit, (lo[axis] - c[axis]) / u[axis]);
            }
        }
        if (!Double.isFinite(exit)) {
            exit = 1.0;
        }
        return (int) Math.max(1L, Math.min(EnvironmentHullStrike.MAX_TRAVEL_CELLS / 2, Math.ceil(exit) + 2L));
    }

    private static Optional<ModelVector> towardModel(ExposureContext context, ShipFrame frame) {
        if (!context.hasDirection()) {
            return Optional.empty();
        }
        ModelVector local = frame.toModel(new WorldVector(context.towardX(), context.towardY(), context.towardZ()));
        return local.length() > 1e-9 ? Optional.of(local) : Optional.empty();
    }

    private record Candidate(BlockCell cell, int energy) {
    }

    /**
     * Remembers the hull cells an environmental strike damaged, for the scorch the clients draw. Call for every
     * committed damage plan; only environmental ones are kept.
     *
     * @param plan the committed plan
     * @param tick the tick it committed
     */
    public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
        Objects.requireNonNull(plan, "plan");
        if (!persist || plan.kind() != DamageKind.ENVIRONMENT
                || !EnvironmentHullStrike.CAUSE.equals(plan.causeRef())) {
            return; // a room strike's heat is inside the ship: no scorch on her plating
        }
        ShipKey ship = plan.ship().ship();
        LinkedHashMap<BlockCell, Long> marks = scorched.computeIfAbsent(ship, ignored -> new LinkedHashMap<>());
        for (BlockIntegrityChange change : plan.integrityChanges()) {
            marks.remove(change.cell());
            marks.put(change.cell(), tick.tick());
        }
        for (BlockMutation mutation : plan.mutations()) {
            if (mutation instanceof BlockMutation.RemoveBlock removed) {
                marks.remove(removed.cell());
                resurvey(ship);
            }
        }
        while (marks.size() > MAX_SCORCHED) {
            marks.remove(marks.keySet().iterator().next());
        }
        if (!plan.integrityChanges().isEmpty() || !plan.mutations().isEmpty()) {
            scorchVersions.merge(ship, 1, Integer::sum);
        }
    }

    /**
     * Forgets a scorch mark when its block is replaced or repaired.
     *
     * @param ship the ship
     * @param cell the cell
     */
    public void clearScorch(ShipKey ship, BlockCell cell) {
        LinkedHashMap<BlockCell, Long> marks = scorched.get(ship);
        if (marks != null && marks.remove(cell) != null) {
            scorchVersions.merge(ship, 1, Integer::sum);
        }
    }

    /**
     * Which scorch list a ship holds now: changes whenever a mark is added or cleared.
     *
     * @param ship the ship
     * @return the version, zero before any mark
     */
    public int scorchVersion(ShipKey ship) {
        return scorchVersions.getOrDefault(Objects.requireNonNull(ship, "ship"), 0);
    }

    /**
     * The exposure a ship's last sample took.
     *
     * @param ship the ship
     * @return the exposure, empty while the engine is off or she has not been sampled this run
     */
    public Optional<StellarExposure> exposure(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return persist ? runtime.book().reading(ship).map(ShipEnvironmentBook.Reading::exposure) : Optional.empty();
    }

    /**
     * The hull temperature of a ship's last sample.
     *
     * @param ship the ship
     * @return Celsius, NaN when she has not been sampled this run
     */
    public double hullCelsius(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        return persist ? runtime.book().reading(ship).map(reading -> reading.sample().thermal().hullCelsius())
                .orElse(Double.NaN) : Double.NaN;
    }

    /**
     * ENV-F5: after {@link #sample}, moves heat through the rooms of each ship just sampled.
     *
     * @param poses this tick's ships
     * @param tick the simulation tick
     * @param topology each ship's published compartments
     */
    public void conduct(List<EnvironmentRuntime.ShipPose> poses, long tick,
            Function<ShipKey, Optional<CompartmentPublishedView>> topology) {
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
     * The last ledger of a ship.
     *
     * @param ship the ship
     * @return what arrived on each face and what took it; {@link EnvironmentLoad#NONE} before her first
     */
    public EnvironmentLoad load(ShipKey ship) {
        return loads.getOrDefault(Objects.requireNonNull(ship, "ship"), EnvironmentLoad.NONE);
    }

    /**
     * A ship's surveyed faces.
     *
     * @param ship the ship
     * @return the faces, {@link HullFaces#NONE} before her first survey
     */
    public HullFaces faces(ShipKey ship) {
        return faces.getOrDefault(Objects.requireNonNull(ship, "ship"), HullFaces.NONE);
    }

    /**
     * The hull cells environmental strikes have damaged on a ship, oldest first.
     *
     * @param ship the ship
     * @return the cells and the tick each was last struck
     */
    public Map<BlockCell, Long> scorched(ShipKey ship) {
        LinkedHashMap<BlockCell, Long> marks = scorched.get(Objects.requireNonNull(ship, "ship"));
        return marks == null ? Map.of() : java.util.Collections.unmodifiableMap(marks);
    }

    /**
     * Room temperatures of a ship, by compartment.
     *
     * @param ship the ship
     * @return the hottest room, NaN when none
     */
    public double hottestRoom(ShipKey ship) {
        CompartmentHeat heat = rooms.get(Objects.requireNonNull(ship, "ship"));
        return heat == null ? Double.NaN : heat.hottestRoom().orElse(Double.NaN);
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
        EnvironmentLoad load = loads.getOrDefault(ship, EnvironmentLoad.NONE);
        OptionalInt stop = hullStops.getOrDefault(ship, OptionalInt.empty());
        return runtime.book().reading(ship).map(reading -> EnvironmentReadout.of(reading, tuning))
                .map(readout -> readout.withEquipment(load, stop.orElse(tuning.hullAttenuationPermille())))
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
        String base = book.reading(ship)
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
        return base + " " + EnvironmentReport.equipment(load(ship), faces(ship),
                hullStops.getOrDefault(ship, OptionalInt.empty()), lastStrikes.getOrDefault(ship, 0L),
                scorched(ship).size(), hottestRoom(ship))
                + " lastRefusal=" + refusals.getOrDefault(ship, "none");
    }

    /**
     * Each face's plating temperature for the heat glow, from the hull's temperature and how much of what reached the
     * plating that face took: the lit side glows, the far side stays at the base.
     *
     * @param ship the ship
     * @return Celsius by face, empty when the ship was not sampled
     */
    public Map<ShieldRegion, Double> faceCelsius(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        Optional<ShipEnvironmentBook.Reading> reading = persist ? runtime.book().reading(ship) : Optional.empty();
        if (reading.isEmpty()) {
            return Map.of();
        }
        double hull = reading.get().sample().thermal().hullCelsius();
        double base = reading.get().exposure().context().ambientCelsius().orElse(tuning.comfortCelsius());
        EnvironmentLoad load = loads.getOrDefault(ship, EnvironmentLoad.NONE);
        double hottest = 0.0;
        for (EnvironmentLoad.FaceLoad face : load.faces()) {
            hottest = Math.max(hottest, load.residualThermalPerCellSecond(face.face()));
        }
        EnumMap<ShieldRegion, Double> out = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            double share = hottest <= 0.0 ? 0.0 : load.residualThermalPerCellSecond(region) / hottest;
            out.put(region, base + Math.max(0.0, hull - base) * share);
        }
        return out;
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
            EnvironmentTuning parsed = EnvironmentTuningParser.parse(values);
            List<String> retired = EnvironmentTuningParser.retiredKeys(values);
            if (!retired.isEmpty()) {
                LOGGER.warn("Voidcraft environment config {} is schema 1; these settings no longer exist and were "
                        + "ignored (shields, polarization and armour now decide): {}", file, retired);
            }
            return parsed;
        } catch (IOException | RuntimeException failed) {
            LOGGER.error("Voidcraft environment config {} was refused; the engine is off", file, failed);
            return EnvironmentTuning.disabled();
        }
    }
}
