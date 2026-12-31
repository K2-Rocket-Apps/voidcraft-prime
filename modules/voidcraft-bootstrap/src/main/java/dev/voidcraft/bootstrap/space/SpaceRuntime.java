package dev.voidcraft.bootstrap.space;

import dev.voidcraft.adapter.fabric.space.SkyProjectionSend;
import dev.voidcraft.adapter.fabric.space.SpaceMessages;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.adapter.fabric.space.SpaceRealizationWorld;
import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.domain.content.ActivationEvent;
import dev.voidcraft.domain.content.DiscoveryLedger;
import dev.voidcraft.domain.content.VesselRegistry;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.space.SectorTickResult;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.content.ContentContents;
import dev.voidcraft.model.content.ContentRandom;
import dev.voidcraft.model.content.Discovery;
import dev.voidcraft.model.content.ObjectGeneration;
import dev.voidcraft.model.content.ObjectState;
import dev.voidcraft.model.content.SlabBand;
import dev.voidcraft.model.content.VesselBinding;
import dev.voidcraft.model.content.VesselPose;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.space.DebouncedWriter;
import dev.voidcraft.persistence.space.FileSpaceObjectsStore;
import dev.voidcraft.persistence.space.FileSpaceStore;
import dev.voidcraft.persistence.space.SpaceObjectsCodec;
import dev.voidcraft.persistence.space.SpaceObjectsSnapshot;
import dev.voidcraft.persistence.space.SpaceCodec;
import dev.voidcraft.persistence.space.SpaceSnapshot;
import dev.voidcraft.persistence.space.SpaceStore;
import dev.voidcraft.replication.space.SkyProjector;
import dev.voidcraft.replication.space.SpaceContents;
import dev.voidcraft.replication.space.SpaceSkyService;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #37's composition-root binding of ADR-0025: boots {@link SpaceSkyService} from the world's
 * {@code voidcraft/space.dat}, feeds it each tick the authoritative positions of every player and
 * hull in {@code voidcraft:space}, sends each player the sky it decides they are owed, and writes
 * the file back when its contents change and on shutdown.
 *
 * <p>It also boots Issue #38's content (ADR-0109): the world's seed and placement generation are pinned
 * in {@code space-objects.dat}, the default pack and the operator's {@code space-content.json} are
 * applied over the saved registry on every boot, and {@link #reloadContent} re-reads the operator file.
 * A failure in content leaves the registry's sky running.
 *
 * <p>A player outside the space dimension is not observed: leaving it is a {@code leave}, so their
 * sky is forgotten and a return is sent a full one. Nothing here reads a position from a client.
 *
 * <p><b>The celestial clock is the overworld's game time</b>, which the world save carries, not the
 * server's tick count, which restarts at zero every boot: a review found Earth jumping back to
 * the same point on its orbit at every restart.
 *
 * <p><b>Nothing here may take the server down.</b> A failure to boot leaves space off for the run
 * and the file in place (the caller logs it, as every other Voidcraft store does), and a failure
 * to project or send one player's sky is logged once for that player and skipped.
 *
 * <p>It also keeps the counters {@code /voidcraftdev space stats} reports — the service's own cost
 * per tick, the sky bytes it queued, the server's tick time and heap — so a live run on reference
 * hardware can measure them where they happen rather than infer them.
 */
public final class SpaceRuntime {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/space");

    /** How often the contents are compared with the last save, in ticks. */
    private static final int SAVE_CHECK_INTERVAL_TICKS = 200;

    /**
     * How often hulls are re-placed in their sectors: once a second. Sectors are 1,000 km wide, so
     * no hull crosses one between passes, and a review found the per-tick pass framing every active
     * hull in every dimension just to read which dimension it was in.
     */
    private static final int SHIP_PASS_INTERVAL_TICKS = 20;

    /** How many per-tick cost samples a stats window keeps: one minute at 20 TPS. */
    private static final int COST_SAMPLES = 1200;

    /** How often the object state is compared with what was last handed to the writer, in ticks. */
    private static final int SAVE_CHECK_INTERVAL_TICKS_FOR_STATE = 20;

    /** The most cells {@code space objects verify} will scan on the server thread: a 128 m rock's box is 17 million. */
    private static final long VERIFY_MAX_CELLS = 4_000_000L;

    /** The operator's content file, beside {@code space.dat}. */
    static final String OPERATOR_FILE = "space-content.json";


    /**
     * What the runtime asks of the Ship API (ADR-0109 D11), supplied by the composition root over the one adapter and
     * the application's {@code VesselPoses}: nothing here names an engine type, and the runtime writes no ship.
     */
    public interface VesselShips {

        /**
         * @param player a player
         * @return the ship the server holds them aboard, empty when aboard none
         */
        Optional<ShipKey> aboard(ServerPlayer player);

        /**
         * @param ship a ship's key
         * @return whether it exists now, in whatever dimension
         */
        boolean exists(ShipKey ship);

        /**
         * @param ships the ships to read
         * @return the place and extent of each that resolves in the space dimension; the others are absent
         */
        Map<ShipKey, VesselPose> poses(Collection<ShipKey> ships);
    }

    /** How often the bound ships are read: every fifth tick, so a vessel's direction is at most 0.25 s old. */
    private static final int VESSEL_PASS_INTERVAL_TICKS = 5;

    private final MinecraftServer server;
    private final VesselShips ships;
    private final SpaceSkyService service;
    private final SpaceStore store;
    private final ObjectsPersistence persistence;
    private final Path directory;
    private volatile String bandLine = "";
    /** Who was in the dimension last tick, with the uuid that finds them again to tell them they left. */
    private final Map<ActorKey, UUID> observed = new HashMap<>();
    private final Set<ActorKey> failedOnce = new HashSet<>();
    /** A player whose sky failed is not projected again before this celestial tick. */
    private final Map<ActorKey, Long> retryAt = new HashMap<>();
    private SpaceContents lastSaved;
    /** The pin as the file holds it, to which every snapshot of object state is added; null when nothing is saved. */
    private SpaceObjectsSnapshot pinned;
    private long lastPersistedVersion;
    private SpaceRealizationWorld realization;
    private final RealizationFailures realizationFailures = new RealizationFailures(new RealizationFailures.Sink() {
        @Override
        public void failed(RuntimeException failure) {
            LOGGER.error("Voidcraft space could not realize its objects; said once until it works again", failure);
        }

        @Override
        public void recovered() {
            LOGGER.info("Voidcraft space realizes its objects again");
        }
    });
    private boolean persistFailing;
    /** Told the catalog after boot and after every reload that was applied (Issue #414). */
    private java.util.function.BiConsumer<dev.voidcraft.domain.content.ContentCatalog,
            Optional<dev.voidcraft.domain.content.ObjectPlanner>> catalogListener;

    /** What the space step of each tick cost, and what each whole tick cost (see {@link #recordWholeTick}). */
    private final TickTimeWindow cost = new TickTimeWindow(COST_SAMPLES);
    private final TickTimeWindow wholeTick = new TickTimeWindow(COST_SAMPLES);
    private long windowStartTick;
    private long skiesSent;
    private long skyBytes;
    private int aggregateMaxTickBytes;
    private boolean overBudget;
    private boolean shipPassFailing;
    private boolean vesselPassFailing;
    private boolean sectorsFailing;
    private int maxSkyBytes;

    private SpaceRuntime(MinecraftServer server, VesselShips ships, SpaceSkyService service, SpaceStore store,
            ObjectsPersistence persistence, Path directory) {
        this.server = server;
        this.ships = ships;
        this.service = service;
        this.store = store;
        this.persistence = persistence;
        this.directory = directory;
    }

    /**
     * Boot space for one server run.
     *
     * @param server the server
     * @param ships what the runtime may ask of the Ship API
     * @return the running binding
     * @throws RuntimeException when {@code space.dat} cannot be read or was written under another
     *     lattice; the file is left exactly as it was, and the caller runs without space
     */
    public static SpaceRuntime start(MinecraftServer server, VesselShips ships) {
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(ships, "ships");
        Path directory = server.getWorldPath(LevelResource.ROOT).resolve("voidcraft");
        SpaceStore store = new FileSpaceStore(directory, new SpaceCodec());
        SpaceSkyService service = SpaceSkyService.standard();
        Optional<SpaceContents> saved = store.load().map(snapshot -> {
            snapshot.requireLayout(service.layout());
            return new SpaceContents(snapshot.systems(), snapshot.bodies(), snapshot.transitions());
        });
        // ADR-0126 D1: no planet may be drawn through the match arena. Set before boot so the first content applied is
        // judged against it.
        dev.voidcraft.bootstrap.match.MatchArena arena =
                dev.voidcraft.bootstrap.match.MatchArena.fromSystemProperties();
        if (arena.dimension().equals(dev.voidcraft.bootstrap.match.MatchArena.SPACE)) {
            service.keepClear(List.of(new dev.voidcraft.domain.content.VisualClearance.KeepClear("the match arena",
                    arena.centre(), Math.sqrt((double) arena.halfX() * arena.halfX() + (double) arena.halfY()
                            * arena.halfY() + (double) arena.halfZ() * arena.halfZ()))));
        }
        SpaceSkyService.BootReport report = service.boot(saved, celestialTick(server));
        // Issue #414: a vessel template that names a block the game lacks is refused at admission (the engine would
        // build it as air and say nothing).
        service.blockVocabulary(type -> net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .containsKey(new net.minecraft.resources.ResourceLocation(type.namespace(), type.path())));
        SpaceRuntime runtime = new SpaceRuntime(server, ships, service, store,
                new ObjectsPersistence(new FileSpaceObjectsStore(directory, new SpaceObjectsCodec()),
                        service.layout(), ObjectsPersistence.QUIET_MILLIS, ObjectsPersistence.MAX_DELAY_MILLIS,
                        objectsWriteLog()),
                directory);
        runtime.windowStartTick = server.getTickCount();
        LOGGER.info("Voidcraft space booted: {} systems, {} bodies, {} quarantined, seeded={}, "
                        + "transitions rolled back={} settled={}",
                runtime.service.contents().systems().size(), runtime.service.contents().bodies().size(),
                report.load().quarantinedKeys().size(), report.seeded(),
                report.recovery().rolledBack().size(), report.recovery().settled().size());
        if (report.needsSave()) {
            runtime.saveIfChanged();
        } else {
            // A clean load is already what the file holds; rewriting it would only risk it.
            runtime.lastSaved = service.contents();
        }
        // Content is applied over what boot loaded, after lastSaved records what the file holds, so
        // the pack's bodies reach space.dat on the next save check and not before.
        runtime.startContent();
        return runtime;
    }

    /**
     * ADR-0194: which galaxy each player's sky names, by where they are.
     *
     * @param lookup which galaxy a point is in
     */
    public void useGalaxyAt(dev.voidcraft.replication.space.SkyProjector.GalaxyLookup lookup) {
        service.useGalaxyAt(lookup);
    }

    /**
     * What the object-state writer says to the log: the first failed write with its stack trace, a one-line
     * count once a minute while it keeps failing, and the recovery. A full disk is not a stack trace every
     * two seconds.
     */
    private static DebouncedWriter.Listener objectsWriteLog() {
        return new DebouncedWriter.Listener() {
            @Override
            public void failed(RuntimeException failure, long failuresInARow) {
                if (failuresInARow == 1) {
                    LOGGER.error("Voidcraft space-objects.dat did not save; the previous file is intact and the write "
                            + "is retried every few seconds (this is said once, then once a minute while it keeps "
                            + "failing)", failure);
                } else {
                    LOGGER.warn("Voidcraft space-objects.dat still does not save: {} failed writes in a row, the "
                            + "latest: {}", failuresInARow, LogText.safe(String.valueOf(failure.getMessage())));
                }
            }

            @Override
            public void recovered(long failuresInARow) {
                LOGGER.info("Voidcraft space-objects.dat saved again after {} failed writes", failuresInARow);
            }
        };
    }

    /**
     * Pin the world's seed and generation, read the default pack and the operator's file, and apply
     * them. Nothing here may take space down: a failure is logged and the registry's sky runs on.
     */
    private void startContent() {
        try {
            SpaceSkyService.ObjectsPin pin = new SpaceSkyService.ObjectsPin(0L, 0, false);
            List<ObjectState> states = List.of();
            List<Discovery> discoveries = List.of();
            List<VesselBinding> bindings = List.of();
            Optional<SpaceObjectsSnapshot> loaded = loadOrCreatePin();
            if (loaded.isPresent()) {
                pinned = loaded.get();
                pin = new SpaceSkyService.ObjectsPin(pinned.spaceSeed(), pinned.generation(), true);
                states = pinned.states();
                discoveries = pinned.discoveries();
                bindings = pinned.bindings();
            }
            Loaded contents = loadContents();
            SpaceSkyService.ContentReport report = service.applyContent(contents.contents(), pin, states,
                    discoveries, bindings, celestialTick(server));
            lastPersistedVersion = service.stateVersion();
            logContent(report);
            reportBand(pin);
            notifyCatalog();
            LOGGER.info("Voidcraft space object state: {} records, {} for a generation this build lacks; "
                            + "{} discoveries, {} vessel bindings", states.size(),
                    service.activity().map(activity -> activity.unappliedGenerations()).orElse(0),
                    discoveries.size(), bindings.size());
        } catch (RuntimeException failure) {
            LOGGER.error("Voidcraft space content did not start; the registry's sky still runs", failure);
        }
    }

    /**
     * The world's pin and object state, from {@code space-objects.dat}, created on the first run with content. A
     * file that cannot be read, was written by a newer build, or was written under another lattice is
     * <b>never overwritten</b>: procedural placement is off for the run (generation 0), curated content
     * continues, and what is realized this run is remembered in memory only, and the error says so.
     *
     * @return the pin and state to run on, or empty when nothing can be saved this run
     */
    private Optional<SpaceObjectsSnapshot> loadOrCreatePin() {
        try {
            Optional<SpaceObjectsSnapshot> snapshot = persistence.pin(() -> SpaceObjectsSnapshot.of(service.layout(),
                    ContentRandom.mix(server.overworld().getSeed()), ObjectGeneration.LATEST));
            if (snapshot.isEmpty()) {
                LOGGER.error("Voidcraft space-objects.dat could not be used ({}) and was left in place; procedural "
                        + "objects are off for this run, curated ones continue, and what they build is remembered "
                        + "only until the server stops", persistence.loaded().reason());
            } else if (persistence.loaded().snapshot().isEmpty()) {
                LOGGER.info("Voidcraft space pinned this world to placement generation {}",
                        snapshot.get().generation());
            }
            return snapshot;
        } catch (RuntimeException failure) {
            LOGGER.error("Voidcraft space-objects.dat could not be created; procedural objects are off for this run "
                    + "and curated ones continue", failure);
            return Optional.empty();
        }
    }

    /**
     * The world's band is the pinned generation's, and the dimension owes it containment. A band the dimension does
     * not hold is reported loudly and never clamped; block realization then refuses it on its own, because
     * {@code ActivationManager} asks {@code RealizationWorld.holdsBand} (ADR-0113 D3).
     */
    private void reportBand(SpaceSkyService.ObjectsPin pin) {
        // The band the catalog was admitted under is the one placement uses; the pin's own is only the fallback for a
        // run on which content did not start, so the two cannot be reported apart.
        SlabBand band = service.catalog().map(catalog -> catalog.band())
                .orElseGet(() -> SlabBand.forGeneration(pin.generation()).orElseGet(SlabBand::narrowest));
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level == null) {
            bandLine = "Voidcraft space band: voidcraft:space is not loaded; " + band.describe()
                    + " cannot be checked";
            LOGGER.error("{}", bandLine);
            return;
        }
        SpaceResult<SlabBand> fit = band.requireContainedIn(level.getMinBuildHeight(), level.getMaxBuildHeight());
        boolean fits = fit.isAvailable();
        bandLine = SpaceBandReport.line(band, level.getMinBuildHeight(), level.getMaxBuildHeight());
        if (fits) {
            LOGGER.info("{}", bandLine);
        } else {
            LOGGER.error("{}: {}", bandLine, fit.fault().orElseThrow().detail().orElse(""));
        }
    }

    /**
     * What the default pack and the operator's file add up to.
     *
     * @param contents the default pack with the operator's file laid over it
     * @param declared the operator's own elements, which a reload's guard counts
     * @param droppedElements how many of the operator's elements the parser dropped, which the guard counts
     *     too: a file whose every element was dropped is a mistake, not an empty file
     * @param fileNotes what the parser dropped or warned about, for the reload reply
     * @param operatorRefused whether the operator's file was refused whole
     */
    private record Loaded(ContentContents contents, ContentContents declared, int droppedElements,
            List<String> fileNotes, boolean operatorRefused) {
    }

    private Loaded loadContents() {
        ContentContents base = SpaceContentFiles.defaultPack();
        Path file = directory.resolve(OPERATOR_FILE);
        SpaceContentFiles.ParseResult operator = SpaceContentFiles.readOperatorFile(file);
        operator.errors().forEach(error -> LOGGER.warn("Voidcraft space content: {}", error));
        operator.warnings().forEach(warning -> LOGGER.warn("Voidcraft space content: {}", warning));
        if (operator.contents().isEmpty()) {
            LOGGER.error("Voidcraft space content: {} was refused whole; the default pack alone applies", file);
            return new Loaded(base, ContentContents.empty(), 0, List.of(), true);
        }
        List<String> notes = new ArrayList<>(operator.errors());
        notes.addAll(operator.warnings());
        // The merged content goes first, because the call that reads a file is the one that reports why it was
        // refused; the operator's own declarations then reuse what it read, and their refusals are the same ones.
        java.util.Map<CelestialKey, Optional<dev.voidcraft.model.content.VesselTemplate>> read =
                new java.util.LinkedHashMap<>();
        VesselTemplateFiles.Attached merged = VesselTemplateFiles.attach(
                SpaceContentFiles.overlay(base, operator.contents().get()), directory, read);
        VesselTemplateFiles.Attached declared = VesselTemplateFiles.attach(operator.contents().get(), directory,
                read);
        merged.errors().forEach(error -> LOGGER.warn("Voidcraft space content: {}", error));
        notes.addAll(merged.errors());
        return new Loaded(merged.contents(), declared.contents(), operator.droppedElements() + merged.dropped(),
                notes, false);
    }

    private static void logRefusals(SpaceSkyService.ContentReport report) {
        for (var refusal : report.refusals()) {
            LOGGER.warn("Voidcraft space content refused {} {}: {}: {}", refusal.kind(),
                    LogText.safe(refusal.key().toString()), refusal.code(), LogText.safe(refusal.detail()));
        }
    }

    private void logContent(SpaceSkyService.ContentReport report) {
        logRefusals(report);
        SpaceSkyService.ContentStats stats = service.contentStats().orElseThrow();
        LOGGER.info("Voidcraft space content: types={} regions={} distributions={} curated={} addressable={} "
                        + "generation={} fingerprint={} refused={}",
                stats.types(), stats.regions(), stats.distributions(), stats.curated(), stats.addressableObjects(),
                stats.generation(), String.format(Locale.ROOT, "%016x", stats.fingerprint()),
                report.refusals().size());
    }

    /**
     * Asks to be told the content catalog: at once, if content has started, and again after every reload that is
     * applied. Issue #414's vessel spawner is the one listener.
     *
     * @param listener what to tell
     */
    public void onCatalog(java.util.function.BiConsumer<dev.voidcraft.domain.content.ContentCatalog,
            Optional<dev.voidcraft.domain.content.ObjectPlanner>> listener) {
        catalogListener = Objects.requireNonNull(listener, "listener");
        notifyCatalog();
    }

    private void notifyCatalog() {
        java.util.function.BiConsumer<dev.voidcraft.domain.content.ContentCatalog,
                Optional<dev.voidcraft.domain.content.ObjectPlanner>> listener = catalogListener;
        if (listener != null) {
            service.catalog().ifPresent(catalog -> listener.accept(catalog, service.planner()));
        }
    }

    /** @return slice 3's vessel binding, for the spawner (Issue #414) */
    public dev.voidcraft.domain.vessel.VesselBindings vesselBindings() {
        return new dev.voidcraft.domain.vessel.VesselBindings() {
            @Override
            public boolean bind(CelestialKey vessel, ShipKey ship) {
                VesselRegistry.Bind outcome = service.bindVessel(vessel, ship);
                if (outcome == VesselRegistry.Bind.BOUND) {
                    LOGGER.info("Voidcraft space: vessel {} bound to {}", LogText.safe(vessel.toString()), ship);
                }
                return outcome == VesselRegistry.Bind.BOUND || outcome == VesselRegistry.Bind.ALREADY_BOUND;
            }

            @Override
            public void unbind(CelestialKey vessel) {
                if (service.unbindVessel(vessel)) {
                    LOGGER.info("Voidcraft space: vessel {} unbound", LogText.safe(vessel.toString()));
                }
            }

            @Override
            public Optional<ShipKey> boundTo(CelestialKey vessel) {
                return service.vesselStatus().stream().filter(line -> line.vessel().equals(vessel)).findFirst()
                        .flatMap(VesselRegistry.VesselStatus::ship);
            }
        };
    }

    /**
     * Re-read the operator's file and swap the content in, validated whole first. A file that is
     * refused, or that declares something and admits none of it, leaves the previous content in place.
     *
     * @return what happened, one line each
     */
    public List<String> reloadContent() {
        if (service.catalog().isEmpty()) {
            return List.of("space content never started this run; see the server log");
        }
        Loaded loaded = loadContents();
        if (loaded.operatorRefused()) {
            return List.of(OPERATOR_FILE + " was refused (see the server log); the previous content stays");
        }
        SpaceSkyService.ContentReport report = service.reloadContent(loaded.contents(), loaded.declared(),
                loaded.droppedElements(), celestialTick(server));
        logRefusals(report);
        if (report.applied()) {
            notifyCatalog();
        }
        String status = service.contentStats().map(SpaceRuntime::statusLine).orElse("");
        return ReloadReport.reply(report.applied(), loaded.fileNotes(), report.refusals(), status);
    }

    /** @return what the content is: counts, the pin, the fingerprint and the cache */
    public List<String> contentStatus() {
        Optional<SpaceSkyService.ContentStats> stats = service.contentStats();
        if (stats.isEmpty()) {
            return List.of("space content is not running; see the server log");
        }
        List<String> lines = new ArrayList<>();
        lines.add(statusLine(stats.get()));
        if (!bandLine.isEmpty()) {
            lines.add(bandLine);
        }
        lines.add(cacheLine(stats.get()));
        Path operatorFile = directory.resolve(OPERATOR_FILE).normalize();
        lines.add("operator file: " + operatorFile + (Files.exists(operatorFile) ? "" : " (none)"));
        return lines;
    }

    private static String statusLine(SpaceSkyService.ContentStats stats) {
        return String.format(Locale.ROOT, "space content: types=%d regions=%d distributions=%d curated=%d "
                        + "addressable=%d generation=%d procedural=%s fingerprint=%016x revision=%d",
                stats.types(), stats.regions(), stats.distributions(), stats.curated(), stats.addressableObjects(),
                stats.generation(), stats.proceduralEnabled() ? "on" : "OFF", stats.fingerprint(),
                stats.contentRevision());
    }

    private static String cacheLine(SpaceSkyService.ContentStats stats) {
        long asks = stats.cacheHits() + stats.cacheMisses();
        return String.format(Locale.ROOT, "space content cache: cells=%d/%d hits=%d misses=%d hitRate=%.3f "
                        + "lastCellsVisited=%d cellCapHits=%d", stats.cachedCells(), stats.cacheCapacity(),
                stats.cacheHits(), stats.cacheMisses(), asks == 0 ? 0.0 : stats.cacheHits() / (double) asks,
                stats.lastCellsVisited(), stats.cellCapHits());
    }

    /**
     * The content objects around a position, for {@code space objects near}.
     *
     * @param x the position's x
     * @param y the position's y
     * @param z the position's z
     * @param radiusMetres how far to look
     * @param limit the most objects to list
     * @param asPlayer the player who asked, judged as themselves (what they discovered, what they are aboard); empty
     *     for a console
     * @return one line per object, nearest first
     */
    public List<String> objectsNear(double x, double y, double z, int radiusMetres, int limit,
            Optional<UUID> asPlayer) {
        if (service.catalog().isEmpty()) {
            return List.of("space content is not running; see the server log");
        }
        ServerPlayer asking = asPlayer.map(uuid -> server.getPlayerList().getPlayer(uuid)).orElse(null);
        SpaceSkyService.NearbyReport near = service.objectsNear(new WorldPoint(x, y, z), radiusMetres, limit,
                celestialTick(server).tick(), Optional.ofNullable(asking).map(p -> ActorKeys.fromUuid(p.getUUID())),
                Optional.ofNullable(asking).flatMap(ships::aboard));
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT,
                "%d object(s) within %d m of (%.1f, %.1f, %.1f), nearest first, at most %d",
                near.objects().size(), radiusMetres, x, y, z, limit));
        for (SpaceSkyService.NearbyObject object : near.objects()) {
            lines.add(String.format(Locale.ROOT, "%s %s %.1f m %.6f rad lod=%s %s", object.key(), object.kind(),
                    object.distanceMetres(), object.angularRadiusRadians(),
                    object.lod().map(Enum::name).orElse("none"), object.note()));
        }
        if (near.incomplete()) {
            lines.add("(incomplete: the query ran out of cells, so the farthest objects are not listed)");
        }
        return lines;
    }

    /** How far beyond a volume an object's centre is looked for: past the largest object a pack may declare. */
    private static final int CONTENT_REACH_METRES = 1_024;

    /**
     * The first space object, not yet realized or already standing, whose bounds reach into a volume: what a
     * scenario arena must not be built over ({@code ScenarioStage.reservedContent}). Anomalies (fields, no blocks)
     * and tracked vessels (ships, which the stage already sees) are not counted. Each object is taken as a sphere
     * of its own radius and the volume as the sphere around it, so the answer errs toward refusing.
     *
     * @param dimension the volume's dimension
     * @param region the volume
     * @return the object's key and class, or why the question could not be answered in full; empty when none
     *     reaches in, and always outside {@code voidcraft:space} or with no content running
     */
    public Optional<String> contentIn(dev.voidcraft.model.space.DimensionKey dimension,
            dev.voidcraft.model.space.BlockRegion region) {
        if (!SpaceDimension.KEY.equals(dimension) || service.catalog().isEmpty()) {
            return Optional.empty();
        }
        double sizeX = region.max().x() - region.min().x() + 1.0;
        double sizeY = region.max().y() - region.min().y() + 1.0;
        double sizeZ = region.max().z() - region.min().z() + 1.0;
        WorldPoint centre = new WorldPoint(region.min().x() + sizeX / 2.0, region.min().y() + sizeY / 2.0,
                region.min().z() + sizeZ / 2.0);
        double halfDiagonal = Math.sqrt(sizeX * sizeX + sizeY * sizeY + sizeZ * sizeZ) / 2.0;
        int radius = (int) Math.ceil(halfDiagonal) + CONTENT_REACH_METRES;
        SpaceSkyService.NearbyReport near = service.objectsNear(centre, radius, 4_096, celestialTick(server).tick(),
                Optional.empty(), Optional.empty());
        for (SpaceSkyService.NearbyObject object : near.objects()) {
            if ("vessel".equals(object.kind()) || "anomaly".equals(object.kind())) {
                continue;
            }
            double distance = object.distanceMetres();
            double objectRadius = distance < 1.0e-6 ? Double.MAX_VALUE
                    : distance * Math.tan(object.angularRadiusRadians());
            if (distance - objectRadius <= halfDiagonal) {
                return Optional.of(object.key() + " (" + object.kind() + ", " + Math.round(distance) + " m away)");
            }
        }
        if (near.incomplete()) {
            return Optional.of("the space content around it could not all be read (the query's cell budget ran out)");
        }
        return Optional.empty();
    }

    /**
     * What the server knows about one key, for {@code space objects inspect}.
     *
     * @param key {@code namespace:path}
     * @param x the asking position's x
     * @param y the asking position's y
     * @param z the asking position's z
     * @return display lines
     */
    public List<String> inspect(String key, double x, double y, double z) {
        int colon = key.indexOf(':');
        if (colon <= 0 || colon == key.length() - 1) {
            return List.of(LogText.safe("\"" + key + "\" is not a namespaced key of the form namespace:path"));
        }
        return service.inspect(new CelestialKey(key.substring(0, colon), key.substring(colon + 1)),
                new WorldPoint(x, y, z), celestialTick(server).tick()).stream().map(LogText::safe).toList();
    }

    /**
     * Every celestial body as the sky draws it, for {@code space bodies} (Issue #40).
     *
     * @param x the asking position's x
     * @param y the asking position's y
     * @param z the asking position's z
     * @return display lines
     */
    public List<String> bodies(double x, double y, double z) {
        return service.bodyReport(new WorldPoint(x, y, z), celestialTick(server).tick()).stream()
                .map(LogText::safe).toList();
    }

    /**
     * One server tick. Called every server tick, ahead of ADR-0059's slow-motion gate, from the
     * hulls' and players' positions as the server holds them now.
     *
     * <p>Order: hulls first, so sector residency is current before any sky is projected from it;
     * then each player in the dimension; then the departures; then dormancy, which must see this
     * tick's residency; then the save check.
     *
     * @param directory the Ship API directory
     * @param state the Ship API state port
     */
    public void tick(ShipDirectory directory, ShipStatePort state) {
        long started = System.nanoTime();
        TickStamp tick = celestialTick(server);
        ServerLevel space = server.getLevel(SpaceDimension.LEVEL);
        int tickBytes = 0;

        if (server.getTickCount() % SHIP_PASS_INTERVAL_TICKS == 0) {
            try {
                Set<ShipKey> present = new HashSet<>();
                if (space != null) {
                    for (ShipHandle handle : directory.activeShips()) {
                        Optional<ShipFrame> frame = state.frameOf(handle).value();
                        if (frame.isPresent() && frame.get().dimension().equals(SpaceDimension.KEY)) {
                            present.add(handle.ship());
                            service.trackShip(handle.ship(), frame.get().worldAnchor(), tick);
                        }
                    }
                }
                service.retainShips(present, tick);
                shipPassFailing = false;
            } catch (RuntimeException failure) {
                if (!shipPassFailing) {
                    LOGGER.error("Voidcraft space could not place its hulls; said once until it recovers", failure);
                }
                shipPassFailing = true;
            }
        }

        trackVessels(space != null, tick);
        boolean vesselsTracked = service.trackingVessels();

        Map<ActorKey, UUID> here = new HashMap<>();
        // Every player in the dimension, whether or not their sky works this tick: nobody is built into, observed
        // or not (review m-e). A player whose sky threw is not an observer for a refresh interval.
        List<WorldPoint> everyone = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ActorKey key = ActorKeys.fromUuid(player.getUUID());
            if (space == null || player.level() != space) {
                continue;
            }
            here.put(key, player.getUUID());
            Vec3 at = player.position();
            everyone.add(new WorldPoint(at.x, at.y, at.z));
            Long retry = retryAt.get(key);
            if (retry != null && tick.tick() < retry) {
                continue;
            }
            retryAt.remove(key);
            try {
                // Only asked while a ship is tracked: the ship a player is aboard is never projected to them.
                Optional<ShipKey> aboard = vesselsTracked ? ships.aboard(player) : Optional.empty();
                Optional<SkyProjection> sky = service.observe(key, new WorldPoint(at.x, at.y, at.z), tick, aboard);
                if (sky.isPresent()) {
                    tickBytes += send(player, key, sky.get(), tick);
                }
            } catch (RuntimeException failure) {
                // One player's sky must not stop the server: forget them, wait a refresh interval
                // before retrying from scratch, and say so once rather than at every retry.
                service.leave(key, tick);
                retryAt.put(key, tick.tick() + SpaceSkyService.REFRESH_INTERVAL_TICKS);
                if (failedOnce.add(key)) {
                    LOGGER.error("Voidcraft space could not send {} their sky; retrying at the next refresh",
                            player.getGameProfile().getName(), failure);
                }
            }
        }
        for (Map.Entry<ActorKey, UUID> previous : observed.entrySet()) {
            ActorKey gone = previous.getKey();
            if (!here.containsKey(gone)) {
                // Still connected but out of the dimension (a disconnect has already left): they
                // are owed one omission so their client stops drawing space's sky — even if the
                // service had already forgotten them after a failed send, which is why the
                // omission is sent here rather than only when depart() returns one.
                service.depart(gone, tick);
                retryAt.remove(gone);
                ServerPlayer player = server.getPlayerList().getPlayer(previous.getValue());
                if (player != null) {
                    try {
                        tickBytes += Math.max(0, SkyProjectionSend.send(player, SkyProjection.omitted()));
                    } catch (RuntimeException failure) {
                        LOGGER.error("Voidcraft space could not clear {}'s sky", player.getGameProfile().getName(),
                                failure);
                    }
                }
            }
        }
        observed.clear();
        observed.putAll(here);

        announceDiscoveries(here, tick.tick());
        realizeAndRemember(space, tick, everyone);

        try {
            SectorTickResult sectors = service.tick(tick);
            boolean over = sectors.overSectorBudget() || !sectors.overCapacity().isEmpty();
            if (over && !overBudget) {
                // Over budget and visible beats over budget and quiet (ADR-0025 D5): said once when it
                // starts, and shown by /voidcraftdev space stats for as long as it lasts.
                LOGGER.warn("Voidcraft space is over its sector budget: {} active sectors, over capacity {}",
                        sectors.activeSectors(), sectors.overCapacity());
            }
            overBudget = over;
            if (server.getTickCount() % SAVE_CHECK_INTERVAL_TICKS == 0) {
                saveIfChanged();
            }
            sectorsFailing = false;
        } catch (RuntimeException failure) {
            if (!sectorsFailing) {
                LOGGER.error("Voidcraft space could not advance its sectors; said once until it recovers", failure);
            }
            sectorsFailing = true;
        }
        aggregateMaxTickBytes = Math.max(aggregateMaxTickBytes, tickBytes);
        cost.record(System.nanoTime() - started);
    }

    /**
     * Records how long one whole server tick took, from Voidcraft's start-of-tick listener to the end of its
     * end-of-tick listener. Vanilla's own tick times (the {@code server:} line of the stats) are tallied before
     * Fabric's end-of-tick event, so they leave out the space step and every other end-of-tick system; this includes
     * them (ADR-0109 D12: 50 ms is the limit for 20 TPS). It still leaves out the work between ticks and other mods'
     * listeners that run outside Voidcraft's two, so the ticks a second the server really keeps is the cross-check.
     *
     * @param nanos the duration
     */
    public void recordWholeTick(long nanos) {
        wholeTick.record(nanos);
    }

    /**
     * Read the bound ships through the Ship API every few ticks and hand the service where they are (ADR-0109 D11).
     * A ship that does not resolve is simply not in the answer: its binding is kept and it is tracked again when it
     * does. A failure is said once and skips the pass.
     */
    private void trackVessels(boolean spaceLoaded, TickStamp tick) {
        if (!spaceLoaded || server.getTickCount() % VESSEL_PASS_INTERVAL_TICKS != 0) {
            return;
        }
        try {
            Set<ShipKey> bound = service.boundVessels();
            if (!bound.isEmpty() || service.trackingVessels()) {
                service.trackVessels(ships.poses(bound), tick);
            }
            vesselPassFailing = false;
        } catch (RuntimeException failure) {
            if (!vesselPassFailing) {
                LOGGER.error("Voidcraft space could not read its vessels' ships; said once until it recovers",
                        failure);
            }
            vesselPassFailing = true;
        }
    }

    /**
     * Log every discovery this tick made, and tell the player who made it, once, that they have found something. A
     * discovery the durable cap refused is warned about and not announced: the player has not been told, and will
     * not be.
     */
    private void announceDiscoveries(Map<ActorKey, UUID> here, long gameTick) {
        for (SpaceSkyService.DiscoveryEvent event : service.drainDiscoveries()) {
            UUID uuid = here.get(event.player());
            ServerPlayer player = uuid == null ? null : server.getPlayerList().getPlayer(uuid);
            String who = player == null ? event.player().toString()
                    : LogText.safe(player.getGameProfile().getName());
            String what = LogText.safe(event.object().toString());
            if (event.outcome() == DiscoveryLedger.Outcome.RECORDED) {
                LOGGER.info("Voidcraft space: {} discovered {} at tick {}", who, what, gameTick);
                if (player != null) {
                    SpaceMessages.ionCurrentEntered(player);
                }
            } else {
                LOGGER.warn("Voidcraft space could not record {}'s discovery of {} at tick {}: the durable record cap "
                        + "is full (STATE_CAP). It is not sent to them, and its effect still acts", who, what,
                        gameTick);
            }
        }
    }

    /**
     * A planet's authoritative frame in the space dimension at one tick (Issue #39's transfer prototype).
     *
     * @param body the body
     * @param tick the server tick
     * @return its frame and drawn extents, or empty when it is unknown or unplaced
     */
    public java.util.Optional<dev.voidcraft.replication.space.SpaceSkyService.PlanetGeometry> planetGeometry(
            CelestialKey body, long tick) {
        return service.planetGeometry(body, dev.voidcraft.adapter.fabric.space.SpaceDimension.KEY, tick);
    }

    /**
     * An upper bound on how fast a body's centre moves through space (ADR-0181), for the interception solver.
     *
     * @param body the body
     * @return world metres a second, empty for an unknown or unplaced body
     */
    public java.util.OptionalDouble centreSpeedBound(CelestialKey body) {
        return service.centreSpeedBound(body);
    }

    /**
     * What the ion currents push a weightless player at a position, per tick: the one thing the life-support hook
     * asks of space.
     *
     * @param at the player's position
     * @return the velocity change per tick, in metres per tick; zero outside every field
     */
    public WorldVector ionAcceleration(WorldPoint at) {
        return service.ionAccelerationAt(at);
    }

    /**
     * Activation, realization and the memory of what was built (ADR-0109 D6 to D8): hold and build what is near,
     * log every deferral and eviction once, and hand the object state to the writer when it has changed. Neither
     * half may take the server down or stop the other.
     */
    private void realizeAndRemember(ServerLevel space, TickStamp tick, List<WorldPoint> everyone) {
        if (space != null) {
            RuntimeException failure = null;
            try {
                if (realization == null) {
                    realization = new SpaceRealizationWorld(space);
                }
                service.contentTick(tick, realization, everyone);
            } catch (RuntimeException thrown) {
                failure = thrown;
            }
            // What happened is told even in a tick that failed: a deferral must not wait for the next good one.
            for (ActivationEvent event : service.drainActivationEvents()) {
                logActivation(event);
            }
            realizationFailures.afterTick(failure, service.activationFailing());
        }
        if (server.getTickCount() % SAVE_CHECK_INTERVAL_TICKS_FOR_STATE == 0) {
            rememberState();
        }
    }

    /** Hand the writer the object state if it changed since it last did. The snapshot is immutable. */
    private void rememberState() {
        if (pinned == null || service.stateVersion() == lastPersistedVersion) {
            return;
        }
        try {
            long version = service.stateVersion();
            persistence.submit(pinned.withRecords(service.stateSnapshot(), service.discoverySnapshot(),
                    service.vesselBindingSnapshot()));
            lastPersistedVersion = version;
            persistFailing = false;
        } catch (RuntimeException failure) {
            if (!persistFailing) {
                LOGGER.error("Voidcraft space could not snapshot its object state; said once until it recovers",
                        failure);
            }
            persistFailing = true;
        }
    }

    private static void logActivation(ActivationEvent event) {
        if (event.isDeferral()) {
            // A failed build carries what it threw, and the one event of the episode logs it with its stack, so the
            // log says where (review m-f). A deferral for any other reason has none, and logs as it did.
            LOGGER.warn("Voidcraft space deferred {}: {} ({})", LogText.safe(event.key().toString()), event.cause(),
                    LogText.safe(event.detail()), event.failure());
        } else if (event.isOccupancyStall()) {
            LOGGER.info("Voidcraft space {} waits: {}", LogText.safe(event.key().toString()),
                    LogText.safe(event.detail()));
        } else if (event.isEviction()) {
            LOGGER.info("Voidcraft space evicted {}: {} ({})", LogText.safe(event.key().toString()), event.cause(),
                    LogText.safe(event.detail()));
        } else {
            LOGGER.debug("Voidcraft space {} {}->{}: {} ({})", LogText.safe(event.key().toString()), event.from(),
                    event.to(), event.cause(), LogText.safe(event.detail()));
        }
    }

    /**
     * The block-built stations and derelicts around a point of the space dimension (ADR-0152 Amendment 22).
     *
     * @param at where to look from
     * @param rangeMetres how far, to a centre
     * @param limit the most to return
     * @return the structures, nearest first
     */
    public List<dev.voidcraft.model.content.SpaceObject> structuresNear(WorldPoint at, double rangeMetres,
            int limit) {
        return service.structuresNear(at, (int) Math.min(Integer.MAX_VALUE, Math.ceil(rangeMetres)), limit);
    }

    /**
     * The space objects a ship's survey pass may read near her (plan 8.2).
     *
     * @param at where she is
     * @param radiusMetres her instruments' farthest reach
     * @param limit the most to return
     * @return the objects, nearest first
     */
    public List<dev.voidcraft.model.content.SpaceObject> surveyCandidates(WorldPoint at, int radiusMetres,
            int limit) {
        return service.surveyCandidates(at, radiusMetres, limit);
    }

    /**
     * A crew member learned of a hidden anomaly from their ship's space sensor (plan 8.9, Q5's default).
     *
     * @param player the crew member
     * @param anomaly the anomaly
     */
    public void discoverBySensor(dev.voidcraft.model.actor.ActorKey player, CelestialKey anomaly) {
        service.discoverBySensor(player, anomaly);
    }

    /**
     * @param object a structure
     * @return what a console calls it: its content type's name, in capitals
     */
    public String structureName(dev.voidcraft.model.content.SpaceObject object) {
        return object.type().path().replace('_', ' ').replace('/', ' ').toUpperCase(java.util.Locale.ROOT);
    }

    /**
     * Holds a structure realized as a transporter's destination (cause {@code TRANSPORT_DESTINATION}), counted on
     * the content's own clock.
     *
     * @param object the structure
     * @param holdTicks how many more ticks it is wanted for
     */
    public void demandDestination(dev.voidcraft.model.content.SpaceObject object, long holdTicks) {
        service.demandDestination(object, celestialTick(server).tick() + holdTicks);
    }

    /**
     * @param key a structure
     * @return whether it is built and resident now
     */
    public boolean structureReady(CelestialKey key) {
        return service.structureReady(key);
    }

    /**
     * A player changed a block in the space dimension.
     *
     * @param x the block's {@code x}
     * @param y the block's {@code y}
     * @param z the block's {@code z}
     */
    public void onBlockTouched(int x, int y, int z) {
        try {
            for (CelestialKey key : service.touchBlock(x, y, z)) {
                LOGGER.info("Voidcraft space marked {} modified: a player changed a block at ({}, {}, {})",
                        LogText.safe(key.toString()), x, y, z);
            }
        } catch (RuntimeException failure) {
            LOGGER.error("Voidcraft space could not record a block change at ({}, {}, {})", x, y, z, failure);
        }
    }

    /**
     * @param player the name of an online player, or an empty string for everyone
     * @return who has discovered what, one line each
     */
    public List<String> discoveries(String player) {
        Map<ActorKey, String> names = new HashMap<>();
        for (ServerPlayer online : server.getPlayerList().getPlayers()) {
            names.put(ActorKeys.fromUuid(online.getUUID()), online.getGameProfile().getName());
        }
        Optional<ActorKey> only = Optional.empty();
        if (!player.isEmpty()) {
            only = names.entrySet().stream().filter(entry -> entry.getValue().equalsIgnoreCase(player))
                    .map(Map.Entry::getKey).findFirst();
            if (only.isEmpty()) {
                return List.of(LogText.safe("no online player is called " + player));
            }
        }
        return SpaceDiscoveryReport.discoveries(service.discoveryReport(),
                actor -> names.getOrDefault(actor, actor.toString()), only);
    }

    /** @return each declared vessel, its binding and what the last pass found, one line each */
    public List<String> vessels() {
        int range = service.catalog().map(catalog -> catalog.limits().nakedEyeRangeMetres())
                .orElse(dev.voidcraft.model.content.ContentLimits.standard().nakedEyeRangeMetres());
        return SpaceDiscoveryReport.vessels(service.vesselStatus(), service.vesselsOutsideEnvelope(), range);
    }

    /**
     * Bind a declared vessel to a ship that exists now.
     *
     * @param key {@code namespace:path} of the vessel
     * @param ship the number {@code ship list} prints
     * @return one reply line
     */
    public List<String> bindVessel(String key, long ship) {
        Optional<CelestialKey> vessel = SpaceDiscoveryReport.parseKey(key);
        if (vessel.isEmpty()) {
            return List.of(LogText.safe("\"" + key + "\" is not a namespaced key of the form namespace:path"));
        }
        ShipKey shipKey;
        try {
            shipKey = new ShipKey(ship);
        } catch (IllegalArgumentException invalid) {
            return List.of("refused: " + ship + " is not a ship number");
        }
        if (!ships.exists(shipKey)) {
            return List.of("refused: no active " + shipKey + " exists now (`/voidcraftdev ship list` shows them)");
        }
        if (service.catalog().flatMap(catalog -> catalog.vessel(vessel.get()))
                .map(declaration -> declaration.spawn().isPresent()).orElse(false)) {
            return List.of("refused: " + LogText.safe(vessel.get().toString()) + " is built from a template, so its "
                    + "ship is the one its label finds; `space vessels despawn` it and raise its revision to "
                    + "replace it");
        }
        VesselRegistry.Bind outcome = service.bindVessel(vessel.get(), shipKey);
        Optional<ShipKey> boundTo = service.vesselStatus().stream()
                .filter(line -> line.vessel().equals(vessel.get())).findFirst()
                .flatMap(VesselRegistry.VesselStatus::ship);
        Optional<CelestialKey> heldBy = service.vesselStatus().stream()
                .filter(line -> line.ship().filter(shipKey::equals).isPresent())
                .map(VesselRegistry.VesselStatus::vessel).findFirst();
        if (outcome == VesselRegistry.Bind.BOUND) {
            LOGGER.info("Voidcraft space: vessel {} bound to {}", LogText.safe(vessel.get().toString()), shipKey);
        }
        return List.of(SpaceDiscoveryReport.bind(vessel.get(), shipKey, outcome, boundTo, heldBy));
    }

    /**
     * @param key {@code namespace:path} of the vessel
     * @return one reply line
     */
    public List<String> unbindVessel(String key) {
        Optional<CelestialKey> vessel = SpaceDiscoveryReport.parseKey(key);
        if (vessel.isEmpty()) {
            return List.of(LogText.safe("\"" + key + "\" is not a namespaced key of the form namespace:path"));
        }
        boolean removed = service.unbindVessel(vessel.get());
        if (removed) {
            LOGGER.info("Voidcraft space: vessel {} unbound", LogText.safe(vessel.get().toString()));
        }
        return List.of(removed ? "unbound " + LogText.safe(vessel.get().toString())
                : LogText.safe(vessel.get().toString()) + " was not bound");
    }

    /** @return what activation is doing now, one line each */
    public List<String> activity() {
        return service.activity().map(SpaceActivityReport::lines)
                .orElse(List.of("space content is not running; see the server log"));
    }

    /**
     * How much of one object's blueprint the world holds, read only.
     *
     * @param key {@code namespace:path}
     * @return one line
     */
    public List<String> verify(String key) {
        int colon = key.indexOf(':');
        if (colon <= 0 || colon == key.length() - 1) {
            return List.of(LogText.safe("\"" + key + "\" is not a namespaced key of the form namespace:path"));
        }
        if (realization == null) {
            ServerLevel space = server.getLevel(SpaceDimension.LEVEL);
            if (space == null) {
                return List.of("the space dimension is not loaded");
            }
            realization = new SpaceRealizationWorld(space);
        }
        CelestialKey object = new CelestialKey(key.substring(0, colon), key.substring(colon + 1));
        return List.of(SpaceActivityReport.verify(object,
                service.audit(object, realization, VERIFY_MAX_CELLS)));
    }

    private int send(ServerPlayer player, ActorKey key, SkyProjection sky, TickStamp tick) {
        int bytes = SkyProjectionSend.send(player, sky);
        if (bytes < 0) {
            // The client cannot take the channel (yet: the first ticks after join, before channel
            // registration). The projector has already recorded this sky as sent, so forget the
            // observer, and wait a little before projecting for them again: a client that never
            // registers the channel must not cost a projection every tick.
            service.leave(key, tick);
            retryAt.put(key, tick.tick() + SkyProjector.MIN_RESEND_GAP_TICKS);
            return 0;
        }
        failedOnce.remove(key);
        skiesSent++;
        skyBytes += bytes;
        maxSkyBytes = Math.max(maxSkyBytes, bytes);
        return bytes;
    }

    /**
     * A player disconnected.
     *
     * @param player the player
     */
    public void disconnect(ServerPlayer player) {
        ActorKey key = ActorKeys.fromUuid(player.getUUID());
        failedOnce.remove(key);
        retryAt.remove(key);
        if (observed.remove(key) != null) {
            service.leave(key, celestialTick(server));
        }
    }

    /** The celestial clock: the overworld's game time, which survives a restart. */
    private static TickStamp celestialTick(MinecraftServer server) {
        return new TickStamp(server.overworld().getGameTime());
    }

    /** @return the celestial registry, for navigation to read (ADR-0169 D2) */
    public dev.voidcraft.domain.space.CelestialRegistry registry() {
        return service.registry();
    }

    /**
     * @param key a body
     * @return its admitted look, for the Helm map's drawing (ADR-0169 D7)
     */
    public Optional<dev.voidcraft.model.celestial.BodyLook> lookOf(CelestialKey key) {
        return Optional.ofNullable(service.admittedLooks().get(key));
    }

    /** @return where bodies are, as navigation reads them (ADR-0169 D5) */
    public dev.voidcraft.domain.navigation.NavigationSpace navigationSpace() {
        return dev.voidcraft.domain.navigation.NavigationSpace.of(service.registry(), service.layout());
    }

    /** @return the celestial tick now: the overworld's game time, as the sky and the registry read it */
    public long celestialTickNow() {
        return celestialTick(server).tick();
    }

    /**
     * Stop for the run: save the registry if it changed, then write the object state synchronously, so that a
     * clean shutdown loses nothing the debounced writer had not got to (ADR-0109 D8).
     */
    public void stop() {
        saveIfChanged();
        try {
            rememberState();
            persistence.close();
        } catch (RuntimeException failure) {
            LOGGER.error("Voidcraft space-objects.dat did not save on shutdown; the previous file is intact", failure);
        }
    }

    /** Write the contents back if they changed since the last save; called on shutdown too. */
    public void saveIfChanged() {
        try {
            SpaceContents now = service.contents();
            if (now.equals(lastSaved)) {
                return;
            }
            store.save(SpaceSnapshot.of(service.layout(), now.systems(), now.bodies(), now.transitions()));
            lastSaved = now;
        } catch (RuntimeException failure) {
            LOGGER.error("Voidcraft space did not save; the previous space.dat is intact", failure);
        }
    }

    /**
     * The stats lines {@code /voidcraftdev space stats} prints. The sky counters cover the window
     * since the last reset; the cost percentiles cover at most the last {@value #COST_SAMPLES}
     * ticks of it; the {@code server:} tick times are vanilla's own last 100 ticks, which are tallied before the
     * end-of-tick work Voidcraft does, and the {@code server whole tick} line is the wall time of the whole tick,
     * the end-of-tick work included (see {@link #recordWholeTick}).
     * {@code maxSkyBytes} is the per-observer, per-tick figure ADR-0003's ceiling applies to (one
     * sky per observer per tick at most); {@code aggregateMaxTickBytes} is every observer's sky in
     * the busiest tick together.
     *
     * @return the lines
     */
    public List<String> stats() {
        long ticks = Math.max(1L, server.getTickCount() - windowStartTick);
        long[] costs = cost.sorted();
        long[] whole = wholeTick.sorted();
        long[] mspt = server.tickTimes.clone();
        Arrays.sort(mspt);
        long windowSamples = Math.min(ticks, COST_SAMPLES);
        Runtime heap = Runtime.getRuntime();
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT,
                "space: observers=%d ships=%d activeSectors=%d registryRevision=%d bodies=%d",
                service.observers(), service.trackedShips(), service.activeSectors(),
                service.registryRevision(), service.contents().bodies().size()));
        if (overBudget) {
            lines.add("space sectors: OVER BUDGET (see the server log for which)");
        }
        service.contentStats().ifPresent(content -> {
            lines.add(statusLine(content));
            lines.add(cacheLine(content));
        });
        lines.add(String.format(Locale.ROOT,
                "space cost: samples=%d p50Us=%.1f p95Us=%.1f maxUs=%.1f",
                Math.min(costs.length, windowSamples), TickTimeWindow.percentile(costs, 0.50) / 1000.0,
                TickTimeWindow.percentile(costs, 0.95) / 1000.0, TickTimeWindow.percentile(costs, 1.0) / 1000.0));
        lines.add(String.format(Locale.ROOT,
                "space sky: windowTicks=%d sent=%d bytes=%d bytesPerTick=%.2f maxSkyBytes=%d "
                        + "aggregateMaxTickBytes=%d",
                ticks, skiesSent, skyBytes, skyBytes / (double) ticks, maxSkyBytes, aggregateMaxTickBytes));
        lines.add(String.format(Locale.ROOT,
                "server: last100Ticks msptP50=%.2f msptP95=%.2f msptMax=%.2f heapUsedMiB=%d heapMaxMiB=%d",
                TickTimeWindow.percentile(mspt, 0.50) / 1.0e6, TickTimeWindow.percentile(mspt, 0.95) / 1.0e6,
                TickTimeWindow.percentile(mspt, 1.0) / 1.0e6,
                (heap.totalMemory() - heap.freeMemory()) >> 20, heap.maxMemory() >> 20));
        lines.add(TickTimeWindow.wholeTickLine(whole));
        lines.add(loadedChunksLine());
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ActorKey key = ActorKeys.fromUuid(player.getUUID());
            Vec3 at = player.position();
            lines.add(String.format(Locale.ROOT, "observer %s dimension=%s x=%.3f y=%.3f z=%.3f sector=%s",
                    player.getGameProfile().getName(), player.level().dimension().location(), at.x, at.y, at.z,
                    service.sectorOfObserver(key).map(Object::toString).orElse("none")));
        }
        return lines;
    }

    /** What the world is holding in memory, by dimension: the cost of every ticket, the ships' included. */
    private String loadedChunksLine() {
        StringBuilder line = new StringBuilder("server chunks loaded:");
        for (ServerLevel level : server.getAllLevels()) {
            line.append(' ').append(level.dimension().location()).append('=')
                    .append(level.getChunkSource().getLoadedChunksCount());
        }
        return line.toString();
    }

    /** @return one line confirming the stats window was reset */
    public List<String> resetStats() {
        cost.reset();
        wholeTick.reset();
        windowStartTick = server.getTickCount();
        skiesSent = 0;
        skyBytes = 0;
        aggregateMaxTickBytes = 0;
        maxSkyBytes = 0;
        return List.of("space stats window reset at tick " + windowStartTick);
    }
}
