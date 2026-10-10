package dev.voidcraft.bootstrap.vessel;

import dev.voidcraft.application.vessel.VesselRefusal;
import dev.voidcraft.application.vessel.VesselSpawner;
import dev.voidcraft.bootstrap.space.LogText;
import dev.voidcraft.domain.content.ContentCatalog;
import dev.voidcraft.domain.content.ObjectPlanner;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.vessel.ArrivalHold;
import dev.voidcraft.domain.vessel.ShipConstructionPort;
import dev.voidcraft.domain.vessel.VesselBindings;
import dev.voidcraft.domain.vessel.VesselLog;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselDeclaration;
import dev.voidcraft.model.content.VesselTemplate;
import dev.voidcraft.persistence.space.AsyncVesselLedger;
import dev.voidcraft.persistence.space.FileVesselLedgerStore;
import dev.voidcraft.persistence.space.VesselLedgerCodec;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Production vessel spawning on a running server (Issue #414, ADR-0111): the spawner, its ledger file and the adapters
 * that join it to the Ship API, the atmosphere, slice 2's chunk tickets and slice 3's bindings.
 *
 * <p>Nothing here is gated by the developer-commands flag: a declared vessel is built in production. Only the two
 * commands that look at it and despawn it are behind that flag and permission level 4.
 *
 * <p>Thread ownership: the server game thread, from {@code startTick} (P3) and {@code endTick} (P8). A failure in the
 * spawner is logged and skipped, never allowed out of the tick.
 */
public final class VesselRuntime {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/vessel");

    /** Every this many failed ticks in a row, the failure is logged again with its stack trace. */
    private static final int FAILURE_LOG_PERIOD = 600;

    private final MinecraftServer server;
    private final VesselSpawner spawner;
    private final AsyncVesselLedger ledger;
    private int failuresInARow;

    private VesselRuntime(MinecraftServer server, VesselSpawner spawner, AsyncVesselLedger ledger) {
        this.server = server;
        this.spawner = spawner;
        this.ledger = ledger;
    }

    /**
     * Opens the ledger beside {@code space-objects.dat} and builds the spawner. An unreadable ledger does not stop
     * this from starting: it disables spawning for the run and says why (ADR-0111 D9), and nothing else.
     *
     * @param server the running server
     * @param directory the world's {@code voidcraft} directory
     * @param ports the Ship API ports the spawner reads and commits through
     * @param yard the engine-specific half
     * @param arrival the atmosphere's arrival hold
     * @param bindings slice 3's binding
     * @return the running binding
     */
    public static VesselRuntime start(MinecraftServer server, Path directory, ShipPorts ports,
            ShipConstructionPort yard, ArrivalHold arrival, VesselBindings bindings) {
        Objects.requireNonNull(server, "server");
        AsyncVesselLedger ledger = new AsyncVesselLedger(
                new FileVesselLedgerStore(directory, new VesselLedgerCodec()));
        if (!ledger.usable()) {
            LOGGER.error("Voidcraft vessel ledger unusable ({}): no vessel is built this run, and the file is left "
                    + "exactly as it is", LogText.safe(ledger.unusableReason()));
        }
        VesselSpawner spawner = new VesselSpawner(new VesselSpawner.Deps(ports.directory(), ports.state(),
                ports.blocks(), yard, ledger, bindings, new RegionSiteTickets(server), arrival,
                () -> saveWorld(server), new Log()));
        return new VesselRuntime(server, spawner, ledger);
    }

    /**
     * Writes every level to disk and waits for it, as {@code save-all flush} does, so that the ledger's STANDING
     * never outruns the engine's own copy of the ship (ADR-0111 D6).
     */
    private static void saveWorld(MinecraftServer server) {
        if (!server.saveAllChunks(true, true, true)) {
            throw new IllegalStateException("the server saved no level");
        }
    }

    /** The Ship API ports the spawner needs. */
    public record ShipPorts(ShipDirectory directory, ShipStatePort state, ShipBlockPort blocks) {

        public ShipPorts {
            Objects.requireNonNull(directory, "directory");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(blocks, "blocks");
        }
    }

    /** Sends the spawner's lines to the server log, each made safe to print. */
    private static final class Log implements VesselLog {
        @Override
        public void info(String line) {
            LOGGER.info("{}", LogText.safe(line));
        }

        @Override
        public void warn(String line) {
            LOGGER.warn("{}", LogText.safe(line));
        }
    }

    /**
     * Takes the vessels a catalog declares with a spawn, after boot and after every content reload.
     *
     * @param catalog the catalog now in force
     * @param planner the world's procedural placement, empty when it is off (then no procedural object is there to
     *     reach a hull)
     */
    public void onCatalog(ContentCatalog catalog, Optional<ObjectPlanner> planner) {
        Objects.requireNonNull(catalog, "catalog");
        Objects.requireNonNull(planner, "planner");
        List<VesselSpawner.Declared> declared = new ArrayList<>();
        for (VesselDeclaration vessel : catalog.vessels()) {
            if (vessel.spawn().isEmpty()) {
                continue;
            }
            Optional<VesselTemplate> template = catalog.template(vessel.spawn().get().template());
            if (template.isEmpty()) {
                LOGGER.warn("Voidcraft vessel {} names template {}, which the catalog does not hold; skipped",
                        LogText.safe(vessel.key().toString()),
                        LogText.safe(vessel.spawn().get().template().toString()));
                continue;
            }
            Optional<String> planned = catalog.site(vessel.key())
                    .flatMap(site -> planner.flatMap(placing -> placing.blockBuiltReaching(site)))
                    .map(object -> object.key() + " (" + object.contentClass() + ", radius " + object.radiusMetres()
                            + " m)");
            declared.add(new VesselSpawner.Declared(vessel.key(), vessel.spawn().get(), template.get(), planned));
        }
        spawner.catalogChanged(declared, catalog.limits().vesselBlocksPerTick());
    }

    /** P3: ledger completions, the build's phases and, when something is unsettled, a look at the vessels. */
    public void tick() {
        try {
            spawner.tick(server.getTickCount());
            failuresInARow = 0;
        } catch (RuntimeException failure) {
            failed("tick", failure);
        }
    }

    /** P8: the block commits of the build under way, within the per-tick budget. */
    public void commit() {
        try {
            spawner.commit(server.getTickCount());
        } catch (RuntimeException failure) {
            failed("commit", failure);
        }
    }

    private void failed(String where, RuntimeException failure) {
        if (failuresInARow++ % FAILURE_LOG_PERIOD == 0) {
            LOGGER.error("Voidcraft vessel spawner failed in {} ({} in a row); the tick goes on", where,
                    failuresInARow, failure);
        }
    }

    /** @return one line per declared vessel and the counters, for {@code space vessels status} */
    public List<String> status() {
        return spawner.status();
    }

    /**
     * Deletes the ship a vessel's label finds, writes REMOVED and unbinds it.
     *
     * @param key {@code namespace:path}
     * @return what was done, or the refusal's reason as one line
     */
    public List<String> despawn(String key) {
        Optional<CelestialKey> parsed = parse(key);
        if (parsed.isEmpty()) {
            return List.of(LogText.safe("\"" + key + "\" is not a namespaced key of the form namespace:path"));
        }
        try {
            return spawner.despawn(parsed.get());
        } catch (VesselRefusal refused) {
            return List.of(LogText.safe(refused.getMessage()));
        }
    }

    private static Optional<CelestialKey> parse(String key) {
        int colon = key.indexOf(':');
        if (colon <= 0 || colon == key.length() - 1) {
            return Optional.empty();
        }
        try {
            return Optional.of(new CelestialKey(key.substring(0, colon), key.substring(colon + 1)));
        } catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    /** Waits for the writes already handed to the ledger's writer, then stops it. */
    public void shutdown() {
        ledger.flushForShutdown();
    }
}
