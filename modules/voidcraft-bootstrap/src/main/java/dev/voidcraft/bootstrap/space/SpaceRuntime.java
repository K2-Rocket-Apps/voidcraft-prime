package dev.voidcraft.bootstrap.space;

import dev.voidcraft.adapter.fabric.space.SkyProjectionSend;
import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.space.SpaceCodec;
import dev.voidcraft.persistence.space.SpaceSnapshot;
import dev.voidcraft.persistence.space.SpaceStore;
import dev.voidcraft.persistence.space.FileSpaceStore;
import dev.voidcraft.replication.space.SpaceContents;
import dev.voidcraft.replication.space.SpaceSkyService;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
 * <p>A player outside the space dimension is not observed: leaving it is a {@code leave}, so their
 * sky is forgotten and a return is sent a full one. Nothing here reads a position from a client.
 *
 * <p>It also keeps the counters {@code /voidcraftdev space stats} reports — the service's own cost
 * per tick, the sky bytes it queued, the server's tick time and heap — so a live run on reference
 * hardware can measure them where they happen rather than infer them.
 */
public final class SpaceRuntime {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/space");

    /** How often the contents are compared with the last save, in ticks. */
    private static final int SAVE_CHECK_INTERVAL_TICKS = 200;

    /** How many per-tick cost samples a stats window keeps: one minute at 20 TPS. */
    private static final int COST_SAMPLES = 1200;

    private final MinecraftServer server;
    private final SpaceSkyService service;
    private final SpaceStore store;
    private final Set<ActorKey> observed = new HashSet<>();
    private SpaceContents lastSaved;

    private final long[] costNanos = new long[COST_SAMPLES];
    private int costCount;
    private int costNext;
    private long windowStartTick;
    private long skiesSent;
    private long skyBytes;
    private int maxTickBytes;
    private int maxSkyBytes;

    private SpaceRuntime(MinecraftServer server, SpaceSkyService service, SpaceStore store) {
        this.server = server;
        this.service = service;
        this.store = store;
    }

    /**
     * Boot space for one server run.
     *
     * @param server the server
     * @return the running binding
     */
    public static SpaceRuntime start(MinecraftServer server) {
        Objects.requireNonNull(server, "server");
        Path directory = server.getWorldPath(LevelResource.ROOT).resolve("voidcraft");
        SpaceStore store = new FileSpaceStore(directory, new SpaceCodec());
        SpaceSkyService service = SpaceSkyService.standard();
        Optional<SpaceContents> saved = store.load().map(snapshot -> {
            snapshot.requireLayout(service.layout());
            return new SpaceContents(snapshot.systems(), snapshot.bodies(), snapshot.transitions());
        });
        TickStamp tick = new TickStamp(server.getTickCount());
        SpaceSkyService.BootReport report = service.boot(saved, tick);
        SpaceRuntime runtime = new SpaceRuntime(server, service, store);
        runtime.windowStartTick = tick.tick();
        LOGGER.info("Voidcraft space booted: {} systems, {} bodies, {} quarantined, seeded={}, "
                        + "transitions rolled back={} settled={}",
                runtime.service.contents().systems().size(), runtime.service.contents().bodies().size(),
                report.load().quarantinedKeys().size(), report.seeded(),
                report.recovery().rolledBack().size(), report.recovery().settled().size());
        runtime.saveIfChanged();
        return runtime;
    }

    /**
     * One server tick, after the simulation commit.
     *
     * @param directory the Ship API directory
     * @param state the Ship API state port
     */
    public void tick(ShipDirectory directory, ShipStatePort state) {
        long started = System.nanoTime();
        TickStamp tick = new TickStamp(server.getTickCount());
        ServerLevel space = server.getLevel(SpaceDimension.LEVEL);
        int tickBytes = 0;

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

        Set<ActorKey> here = new HashSet<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ActorKey key = ActorKeys.fromUuid(player.getUUID());
            if (space == null || player.level() != space) {
                continue;
            }
            here.add(key);
            Vec3 at = player.position();
            Optional<SkyProjection> sky = service.observe(key, new WorldPoint(at.x, at.y, at.z), tick);
            if (sky.isPresent()) {
                int bytes = SkyProjectionSend.send(player, sky.get());
                if (bytes >= 0) {
                    skiesSent++;
                    skyBytes += bytes;
                    tickBytes += bytes;
                    maxSkyBytes = Math.max(maxSkyBytes, bytes);
                }
            }
        }
        for (ActorKey gone : List.copyOf(observed)) {
            if (!here.contains(gone)) {
                service.leave(gone, tick);
            }
        }
        observed.clear();
        observed.addAll(here);

        service.tick(tick);
        if (tick.tick() % SAVE_CHECK_INTERVAL_TICKS == 0) {
            saveIfChanged();
        }
        maxTickBytes = Math.max(maxTickBytes, tickBytes);
        costNanos[costNext] = System.nanoTime() - started;
        costNext = (costNext + 1) % COST_SAMPLES;
        costCount = Math.min(costCount + 1, COST_SAMPLES);
    }

    /**
     * A player disconnected.
     *
     * @param player the player
     */
    public void disconnect(ServerPlayer player) {
        ActorKey key = ActorKeys.fromUuid(player.getUUID());
        if (observed.remove(key)) {
            service.leave(key, new TickStamp(server.getTickCount()));
        }
    }

    /** Write the contents back if they changed since the last save; called on shutdown too. */
    public void saveIfChanged() {
        SpaceContents now = service.contents();
        if (now.equals(lastSaved)) {
            return;
        }
        try {
            store.save(SpaceSnapshot.of(service.layout(), now.systems(), now.bodies(), now.transitions()));
            lastSaved = now;
        } catch (RuntimeException failure) {
            LOGGER.error("Voidcraft space did not save; the previous space.dat is intact", failure);
        }
    }

    /** @return the stats lines {@code /voidcraftdev space stats} prints */
    public List<String> stats() {
        long ticks = Math.max(1L, server.getTickCount() - windowStartTick);
        long[] costs = Arrays.copyOf(costNanos, costCount);
        Arrays.sort(costs);
        long[] mspt = server.tickTimes.clone();
        Arrays.sort(mspt);
        Runtime heap = Runtime.getRuntime();
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT,
                "space: observers=%d ships=%d activeSectors=%d registryRevision=%d bodies=%d",
                service.observers(), service.trackedShips(), service.activeSectors(),
                service.registryRevision(), service.contents().bodies().size()));
        lines.add(String.format(Locale.ROOT,
                "space cost: samples=%d p50Us=%.1f p95Us=%.1f maxUs=%.1f",
                costs.length, micros(costs, 0.50), micros(costs, 0.95),
                costs.length == 0 ? 0.0 : costs[costs.length - 1] / 1000.0));
        lines.add(String.format(Locale.ROOT,
                "space sky: windowTicks=%d sent=%d bytes=%d bytesPerTick=%.2f maxTickBytes=%d maxSkyBytes=%d",
                ticks, skiesSent, skyBytes, skyBytes / (double) ticks, maxTickBytes, maxSkyBytes));
        lines.add(String.format(Locale.ROOT,
                "server: msptP50=%.2f msptP95=%.2f msptMax=%.2f heapUsedMiB=%d heapMaxMiB=%d",
                mspt[mspt.length / 2] / 1.0e6, mspt[(int) (mspt.length * 0.95)] / 1.0e6,
                mspt[mspt.length - 1] / 1.0e6,
                (heap.totalMemory() - heap.freeMemory()) >> 20, heap.maxMemory() >> 20));
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ActorKey key = ActorKeys.fromUuid(player.getUUID());
            Vec3 at = player.position();
            lines.add(String.format(Locale.ROOT, "observer %s dimension=%s x=%.3f y=%.3f z=%.3f sector=%s",
                    player.getGameProfile().getName(), player.level().dimension().location(), at.x, at.y, at.z,
                    service.sectorOfObserver(key).map(Object::toString).orElse("none")));
        }
        return lines;
    }

    /** @return one line confirming the stats window was reset */
    public List<String> resetStats() {
        Arrays.fill(costNanos, 0L);
        costCount = 0;
        costNext = 0;
        windowStartTick = server.getTickCount();
        skiesSent = 0;
        skyBytes = 0;
        maxTickBytes = 0;
        maxSkyBytes = 0;
        return List.of("space stats window reset at tick " + windowStartTick);
    }

    private static double micros(long[] sorted, double percentile) {
        if (sorted.length == 0) {
            return 0.0;
        }
        int index = (int) Math.ceil(percentile * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(sorted.length - 1, index))] / 1000.0;
    }
}
