package dev.voidcraft.adapter.fabric.terrain;

import dev.voidcraft.contract.terrain.TerrainPageBuilder;
import dev.voidcraft.contract.terrain.TerrainPageWire;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #1002's server half of distant terrain: answers a client's pages of its dimension's surface, so a player on a
 * server sees distant ground as a singleplayer one does.
 *
 * <p><b>What it reads, in order.</b> A chunk the server holds (its surface captured on the server thread, within
 * {@link #CAPTURES_PER_TICK} a tick); a chunk saved on disk at the current data version and fully generated (read
 * through the engine's own chunk storage, asynchronously, at most {@link #READS_IN_FLIGHT} at once); for a column in
 * neither, a superflat world's layers, or the noise generator's estimate only where the operator chose
 * {@code ungenerated=generator}; otherwise the column is sent as unknown. It never loads, generates or tickets a chunk.
 *
 * <p><b>What it refuses.</b> A request for a page beyond the client's radius or the server's
 * ({@code maxRadiusChunks}), in another dimension than the player's, or past {@link #QUEUED_PER_PLAYER} queued pages;
 * a dimension with no ground ({@code voidcraft:space}) or a ceiling (the Nether), named to the client in its info.
 *
 * <p><b>Budgets.</b> {@link Config#playerBytesPerTick} and {@link Config#totalBytesPerTick} of pages a tick; one
 * daemon worker with a bounded queue; a cache of {@link #CACHED_PAGES} built pages shared by every player; edits to a
 * surface invalidate the pages holding them once a second, whether or not anybody is connected, and more edits in a
 * second than {@link #MAX_DIRTY} chunks forget every page of the dimension ({@link TerrainDirtyBook}).
 *
 * <p><b>Each player's share.</b> A player may have {@link Config#playerReadsInFlight} reads in flight,
 * {@link #JOBS_PER_PLAYER} pages being built and {@link Config#playerPagesPerSecond} new builds a second
 * ({@link TerrainShare}); a page already cached is sent without spending any of it. A hello within a second of the last
 * is held and the last one held answered when the second is up ({@code HelloGate}).
 */
public final class RemoteTerrainService {
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/terrain-server");
    public static final ResourceLocation HELLO = new ResourceLocation("voidcraft", "terrain_hello");
    public static final ResourceLocation INFO = new ResourceLocation("voidcraft", "terrain_info");
    public static final ResourceLocation REQUEST = new ResourceLocation("voidcraft", "terrain_request");
    public static final ResourceLocation PAGE = new ResourceLocation("voidcraft", "terrain_page");
    public static final ResourceLocation INVALIDATE = new ResourceLocation("voidcraft", "terrain_invalidate");
    static final int CAPTURES_PER_TICK = 48;
    static final int READS_IN_FLIGHT = 192;
    static final int QUEUED_PER_PLAYER = 96;
    static final int CACHED_PAGES = 768;
    static final int MAX_DIRTY = 4_096;
    /**
     * The most pages one player may have being built at once: twice the default builds a second, so a player's
     * builds overlap their reads without one player filling the service's 256.
     */
    static final int JOBS_PER_PLAYER = 16;
    /** The most pages being built at once, for everyone. */
    static final int JOBS = 256;

    private static volatile RemoteTerrainService running;

    /**
     * The operator's settings, {@code config/voidcraft-terrain-server.properties}.
     *
     * @param enabled whether pages are served at all
     * @param maxRadiusChunks the farthest a page may be from its player
     * @param generateUnknown whether a never-generated column is estimated from the noise generator
     * @param playerBytesPerTick page bytes one player is sent a tick
     * @param totalBytesPerTick page bytes all players are sent a tick
     * @param playerReadsInFlight saved-chunk reads one player may have in flight: by default a quarter of the
     *     service's {@value #READS_IN_FLIGHT}, so four players' pages are read side by side, and at most half, so one
     *     player never holds every read the server's chunk storage is given
     * @param playerPagesPerSecond new pages one player's requests may start building a second: by default 8, which
     *     builds a fresh player's {@value #QUEUED_PER_PLAYER} queued pages in 12 s while the cache answers repeats free
     */
    public record Config(boolean enabled, int maxRadiusChunks, boolean generateUnknown, int playerBytesPerTick,
            int totalBytesPerTick, int playerReadsInFlight, int playerPagesPerSecond) {
        public static final String FILE = "voidcraft-terrain-server.properties";

        public Config {
            maxRadiusChunks = Math.max(16, Math.min(1_024, maxRadiusChunks));
            playerBytesPerTick = Math.max(4_096, Math.min(262_144, playerBytesPerTick));
            totalBytesPerTick = Math.max(playerBytesPerTick, Math.min(1_048_576, totalBytesPerTick));
            playerReadsInFlight = Math.max(8, Math.min(READS_IN_FLIGHT / 2, playerReadsInFlight));
            playerPagesPerSecond = Math.max(1, Math.min(64, playerPagesPerSecond));
        }

        public static Config defaults() {
            return new Config(true, 256, false, 24_576, 98_304, READS_IN_FLIGHT / 4, 8);
        }

        public static Config load(Path configDirectory) {
            Path file = configDirectory.resolve(FILE);
            if (!Files.isRegularFile(file)) {
                return defaults();
            }
            Properties properties = new Properties();
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                properties.load(reader);
            } catch (IOException | IllegalArgumentException unreadable) {
                LOG.warn("{} is unreadable ({}); distant terrain uses its defaults", file, unreadable.getMessage());
                return defaults();
            }
            return parse(properties);
        }

        static Config parse(Properties properties) {
            Config base = defaults();
            return new Config(!"false".equalsIgnoreCase(properties.getProperty("enabled", "true").trim()),
                    number(properties, "maxRadiusChunks", base.maxRadiusChunks()),
                    "generator".equalsIgnoreCase(properties.getProperty("ungenerated", "hidden").trim()),
                    number(properties, "playerBytesPerTick", base.playerBytesPerTick()),
                    number(properties, "totalBytesPerTick", base.totalBytesPerTick()),
                    number(properties, "playerReadsInFlight", base.playerReadsInFlight()),
                    number(properties, "playerPagesPerSecond", base.playerPagesPerSecond()));
        }

        private static int number(Properties properties, String key, int fallback) {
            try {
                return Integer.parseInt(properties.getProperty(key, Integer.toString(fallback)).trim());
            } catch (NumberFormatException typo) {
                LOG.warn("{}={} is not a whole number; {} applies", key, properties.getProperty(key), fallback);
                return fallback;
            }
        }
    }

    private record Key(String dimension, TerrainPageWire.PageKey page) { }

    private static final class Viewer {
        final UUID player;
        int radiusChunks;
        String dimension = "";
        final ArrayDeque<Key> wanted = new ArrayDeque<>();
        final Set<Key> queued = new HashSet<>();
        final ArrayDeque<byte[]> outgoing = new ArrayDeque<>();
        final Set<Key> sent = new LinkedHashSet<>();
        final TerrainShare share;

        Viewer(UUID player, int radiusChunks, TerrainShare share) {
            this.player = player;
            this.radiusChunks = radiusChunks;
            this.share = share;
        }
    }

    /** One page being built: the chunks it reads, captured or on their way from disk. */
    private static final class Job {
        final Key key;
        final ServerLevel level;
        /** Whose share its reads and its build count against: the player whose request started it. */
        final TerrainShare share;
        /**
         * The one column of each chunk the page samples, by chunk: samples sit every 16, 32 or 64 blocks from a page
         * corner, so each falls on its chunk's north-west corner, and nothing else of the chunk is kept.
         */
        final Map<Long, TerrainChunkSurface.Column> chunks = new HashMap<>();
        final Map<Long, CompletableFuture<Optional<TerrainChunkSurface.Column>>> reading = new HashMap<>();
        final ArrayDeque<Long> toCapture = new ArrayDeque<>();
        final Set<Long> planned = new HashSet<>();
        boolean submitted;

        Job(Key key, ServerLevel level, TerrainShare share) {
            this.key = key;
            this.level = level;
            this.share = share;
        }
    }

    private record Built(Job job, byte[] bytes, int unknown) { }

    private final MinecraftServer server;
    private final Config config;
    private final Map<UUID, Viewer> viewers = new LinkedHashMap<>();
    private final Map<Key, Job> jobs = new LinkedHashMap<>();
    private final Map<Key, byte[]> cache = new LinkedHashMap<>(64, 0.75f, true);
    private final ConcurrentLinkedQueue<Built> built = new ConcurrentLinkedQueue<>();
    private final TerrainDirtyBook dirty = new TerrainDirtyBook(MAX_DIRTY);
    /** Each connected player's share and hello gate, kept across their hellos so a hello cannot reset either. */
    private final Map<UUID, TerrainShare> shares = new HashMap<>();
    private final Map<UUID, dev.voidcraft.contract.farhull.HelloGate> gates = new HashMap<>();
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(64), runnable -> {
                Thread thread = new Thread(runnable, "voidcraft-terrain-pages");
                thread.setDaemon(true);
                thread.setPriority(Thread.NORM_PRIORITY - 1);
                return thread;
            });
    /** Decodes finished disk reads off the server thread; its queue is bounded by {@link #READS_IN_FLIGHT}. */
    private final ThreadPoolExecutor decoder = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS,
            new java.util.concurrent.LinkedBlockingQueue<>(), runnable -> {
                Thread thread = new Thread(runnable, "voidcraft-terrain-decode");
                thread.setDaemon(true);
                thread.setPriority(Thread.NORM_PRIORITY - 1);
                return thread;
            });
    private int inFlight;
    private long pagesBuilt;
    private long pagesSent;
    private long bytesSent;
    private long refused;
    private long savedReads;
    private long captures;
    private long unknownColumns;

    /**
     * @param server the server
     * @param config the operator's settings
     */
    public RemoteTerrainService(MinecraftServer server, Config config) {
        this.server = server;
        this.config = config;
        worker.allowCoreThreadTimeOut(true);
    }

    // ------------------------------------------------------------------ registration

    /** Registers the receivers; once, at mod start. */
    public static void registerNetworking() {
        ServerPlayNetworking.registerGlobalReceiver(HELLO, (server, player, handler, buf, sender) -> {
            int radius;
            try {
                radius = TerrainPageWire.decodeHello(buf.readByteArray(TerrainPageWire.HELLO_BYTES));
            } catch (RuntimeException malformed) {
                return;
            }
            server.execute(() -> {
                RemoteTerrainService service = running;
                if (service != null) {
                    service.hello(player, radius);
                }
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(REQUEST, (server, player, handler, buf, sender) -> {
            List<TerrainPageWire.PageKey> pages;
            try {
                pages = TerrainPageWire.decodeRequest(buf.readByteArray(TerrainPageWire.REQUEST_BYTES));
            } catch (RuntimeException malformed) {
                return;
            }
            server.execute(() -> {
                RemoteTerrainService service = running;
                if (service != null) {
                    service.request(player, pages);
                }
            });
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> server.execute(() -> {
            RemoteTerrainService service = running;
            if (service != null) {
                service.left(handler.getPlayer().getUUID());
            }
        }));
    }

    /** @param service the service for this server run, or null when it stops */
    public static void install(RemoteTerrainService service) {
        RemoteTerrainService previous = running;
        running = service;
        if (previous != null && previous != service) {
            previous.worker.shutdownNow();
            previous.decoder.shutdownNow();
        }
    }

    /** @return the running service, or null */
    public static RemoteTerrainService running() {
        return running;
    }

    /**
     * A block changed in a loaded chunk: if it is at or above the surface, the pages holding the chunk are stale.
     * Called on the server thread from the chunk's block-change hook.
     */
    public static void blockChanged(LevelChunk chunk, BlockPos pos) {
        RemoteTerrainService service = running;
        if (service == null || !(chunk.getLevel() instanceof ServerLevel level)
                || pos.getY() < chunk.getHeight(Heightmap.Types.WORLD_SURFACE, pos.getX(), pos.getZ())) {
            return;
        }
        service.dirty.changed(level.dimension().location().toString(), chunk.getPos().toLong());
    }

    // ------------------------------------------------------------------ messages

    private static TerrainPageWire.Refusal refusal(ServerLevel level, Config config) {
        if (!config.enabled()) {
            return TerrainPageWire.Refusal.OFF;
        }
        if (level.dimension().location().toString().equals("voidcraft:space")
                || level.dimension() == net.minecraft.world.level.Level.END) {
            // The End's islands float over the void: an unknown column there would be drawn as a sea at y 0.
            return TerrainPageWire.Refusal.NO_GROUND;
        }
        if (level.dimensionType().hasCeiling()) {
            return TerrainPageWire.Refusal.CEILING;
        }
        return TerrainPageWire.Refusal.NONE;
    }

    void hello(ServerPlayer player, int radiusChunks) {
        if (radiusChunks <= 0) {
            viewers.remove(player.getUUID());
            return;
        }
        UUID id = player.getUUID();
        if (gates.computeIfAbsent(id, ignored -> new dev.voidcraft.contract.farhull.HelloGate())
                .offer(radiusChunks, server.getTickCount())) {
            start(player, radiusChunks);
        }
    }

    private void start(ServerPlayer player, int radiusChunks) {
        TerrainShare share = shares.computeIfAbsent(player.getUUID(), ignored -> new TerrainShare(
                config.playerReadsInFlight(), config.playerPagesPerSecond(), JOBS_PER_PLAYER));
        Viewer viewer = new Viewer(player.getUUID(), Math.min(radiusChunks, config.maxRadiusChunks()), share);
        viewers.put(player.getUUID(), viewer);
        sendInfo(player, viewer);
    }

    private void left(UUID player) {
        viewers.remove(player);
        gates.remove(player);
        shares.remove(player); // its jobs keep their own reference and run out
    }

    private void sendInfo(ServerPlayer player, Viewer viewer) {
        ServerLevel level = player.serverLevel();
        viewer.dimension = level.dimension().location().toString();
        viewer.wanted.clear();
        viewer.queued.clear();
        viewer.outgoing.clear();
        viewer.sent.clear();
        int seaLevel = level.getSeaLevel();
        var info = new TerrainPageWire.Info(refusal(level, config), seaLevel, level.getMinBuildHeight(),
                level.getHeight(), viewer.radiusChunks);
        send(player, INFO, TerrainPageWire.encodeInfo(info));
    }

    void request(ServerPlayer player, List<TerrainPageWire.PageKey> pages) {
        Viewer viewer = viewers.get(player.getUUID());
        ServerLevel level = player.serverLevel();
        if (viewer == null || !viewer.dimension.equals(level.dimension().location().toString())
                || refusal(level, config) != TerrainPageWire.Refusal.NONE) {
            refused += pages.size();
            return;
        }
        int chunkX = player.chunkPosition().x;
        int chunkZ = player.chunkPosition().z;
        for (TerrainPageWire.PageKey page : pages) {
            int centreX = (page.minX() + TerrainPageWire.PAGE_BLOCKS / 2) >> 4;
            int centreZ = (page.minZ() + TerrainPageWire.PAGE_BLOCKS / 2) >> 4;
            double distance = Math.hypot(centreX - chunkX, centreZ - chunkZ);
            Key key = new Key(viewer.dimension, page);
            if (distance > viewer.radiusChunks + 32 || viewer.queued.size() >= QUEUED_PER_PLAYER
                    || !viewer.queued.add(key)) {
                refused++;
                continue;
            }
            viewer.wanted.add(key);
        }
    }

    // ------------------------------------------------------------------ the tick

    /** One server tick. */
    public void tick() {
        long tick = server.getTickCount();
        for (Built done; (done = built.poll()) != null; ) {
            done.job().share.finished();
            // A job its page's surface changed under, or forgotten with its dimension, was dropped from the jobs:
            // what it built is stale and is not cached.
            if (jobs.get(done.job().key) != done.job()) {
                continue;
            }
            jobs.remove(done.job().key);
            cache.put(done.job().key, done.bytes());
            while (cache.size() > CACHED_PAGES) {
                Iterator<Key> oldest = cache.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
            pagesBuilt++;
            unknownColumns += done.unknown();
        }
        // Before anything that waits for a viewer: a change made while nobody is connected stales its pages too.
        if (tick % 20 == 0) {
            invalidate();
        }
        if (viewers.isEmpty()) {
            return;
        }
        for (Viewer viewer : List.copyOf(viewers.values())) {
            ServerPlayer player = server.getPlayerList().getPlayer(viewer.player);
            if (player == null) {
                viewers.remove(viewer.player);
                gates.remove(viewer.player);
                shares.remove(viewer.player);
                continue;
            }
            java.util.OptionalInt held = gates.containsKey(viewer.player) ? gates.get(viewer.player).due(tick)
                    : java.util.OptionalInt.empty();
            if (held.isPresent()) {
                start(player, held.getAsInt());
                continue;
            }
            if (!viewer.dimension.equals(player.serverLevel().dimension().location().toString())) {
                sendInfo(player, viewer); // a dimension change: the client empties its pages on the new info
            }
            for (Iterator<Key> it = viewer.wanted.iterator(); it.hasNext(); ) {
                Key key = it.next();
                byte[] page = cache.get(key);
                if (page != null) {
                    viewer.outgoing.add(page);
                    viewer.sent.add(key);
                    if (viewer.sent.size() > 2 * CACHED_PAGES) {
                        viewer.sent.remove(viewer.sent.iterator().next());
                    }
                    viewer.queued.remove(key);
                    it.remove();
                } else if (!jobs.containsKey(key) && jobs.size() < JOBS && viewer.share.mayStart(tick)) {
                    viewer.share.started(tick);
                    jobs.put(key, start(key, player.serverLevel(), viewer.share));
                }
            }
        }
        advanceJobs();
        sendPages();
    }

    private Job start(Key key, ServerLevel level, TerrainShare share) {
        Job job = new Job(key, level, share);
        int side = TerrainPageWire.side(key.page().level());
        int spacing = TerrainPageWire.spacing(key.page().level());
        for (int row = 0; row < side; row++) {
            for (int column = 0; column < side; column++) {
                int x = key.page().minX() + Math.min(column * spacing, TerrainPageWire.PAGE_BLOCKS);
                int z = key.page().minZ() + Math.min(row * spacing, TerrainPageWire.PAGE_BLOCKS);
                long chunk = ChunkPos.asLong(x >> 4, z >> 4);
                if (job.planned.add(chunk)) {
                    job.toCapture.add(chunk);
                }
            }
        }
        return job;
    }

    private void advanceJobs() {
        int captureBudget = CAPTURES_PER_TICK;
        for (Job job : jobs.values()) {
            if (job.submitted) {
                continue;
            }
            while (!job.toCapture.isEmpty() && captureBudget > 0) {
                long chunk = job.toCapture.peek();
                int x = ChunkPos.getX(chunk);
                int z = ChunkPos.getZ(chunk);
                LevelChunk loaded = job.level.getChunkSource().getChunkNow(x, z);
                if (loaded != null) {
                    TerrainChunkSurface.Column corner = TerrainChunkSurface.capture(loaded).at(x << 4, z << 4);
                    if (corner != null) {
                        job.chunks.put(chunk, corner);
                    }
                    captures++;
                    captureBudget--;
                } else if (inFlight < READS_IN_FLIGHT && job.share.mayRead()) {
                    int minY = job.level.getMinBuildHeight();
                    int height = job.level.getHeight();
                    job.reading.put(chunk, job.level.getChunkSource().chunkMap.read(new ChunkPos(x, z))
                            .thenApplyAsync(tag -> decode(tag, minY, height, x << 4, z << 4), decoder));
                    inFlight++;
                    job.share.reading();
                    savedReads++;
                } else {
                    break;
                }
                job.toCapture.poll();
            }
            for (Iterator<Map.Entry<Long, CompletableFuture<Optional<TerrainChunkSurface.Column>>>> it =
                    job.reading.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<Long, CompletableFuture<Optional<TerrainChunkSurface.Column>>> read = it.next();
                if (read.getValue().isDone()) {
                    inFlight--;
                    job.share.read();
                    it.remove();
                    try {
                        read.getValue().getNow(Optional.empty()).ifPresent(corner -> job.chunks.put(read.getKey(),
                                corner));
                    } catch (RuntimeException unreadable) {
                        // A failed read or decode: the column stays unknown.
                    }
                }
            }
            if (job.toCapture.isEmpty() && job.reading.isEmpty() && worker.getQueue().remainingCapacity() > 0) {
                job.submitted = true;
                Map<Long, TerrainChunkSurface.Column> surfaces = Map.copyOf(job.chunks);
                try {
                    worker.execute(() -> build(job, surfaces));
                } catch (RuntimeException busy) {
                    job.submitted = false;
                }
            }
        }
    }

    /**
     * Decodes a saved chunk on the decoder thread: only a fully generated one at this data version, and only the one
     * column the page samples.
     */
    private static Optional<TerrainChunkSurface.Column> decode(Optional<CompoundTag> tag, int minY, int height,
            int cornerX, int cornerZ) {
        try {
            if (tag.isEmpty()) {
                return Optional.empty();
            }
            CompoundTag data = tag.orElseThrow();
            String status = data.getString("Status");
            int version = net.minecraft.SharedConstants.getCurrentVersion().getDataVersion().getVersion();
            if (data.getInt("DataVersion") != version || !(status.equals("minecraft:full") || status.equals("full"))) {
                return Optional.empty();
            }
            TerrainChunkSurface surface = TerrainChunkSurface.decode(data, minY, height);
            return surface == null ? Optional.empty() : Optional.ofNullable(surface.at(cornerX, cornerZ));
        } catch (RuntimeException unreadable) {
            return Optional.empty();
        }
    }

    /** On the worker: samples every column and encodes the page. */
    private void build(Job job, Map<Long, TerrainChunkSurface.Column> surfaces) {
        Key key = job.key;
        ServerLevel level = job.level;
        var generator = level.getChunkSource().getGenerator();
        var random = level.getChunkSource().randomState();
        var biomes = generator.getBiomeSource();
        TerrainPageBuilder.Column flat = flatColumn(level);
        try {
            TerrainPageWire.Page page = TerrainPageBuilder.build(key.page(), (x, z) -> {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException();
                }
                TerrainChunkSurface.Column column = surfaces.get(ChunkPos.asLong(x >> 4, z >> 4));
                int top;
                String block;
                if (column != null) {
                    top = column.top();
                    block = column.blockId();
                } else if (flat != null) {
                    top = flat.surface();
                    block = flat.blockId();
                } else if (config.generateUnknown() && generator instanceof NoiseBasedChunkGenerator) {
                    top = generator.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, level, random);
                    block = top <= generator.getSeaLevel() ? "minecraft:water" : "minecraft:grass_block";
                } else {
                    return null;
                }
                if (top <= level.getMinBuildHeight()) {
                    return null; // a void column (void_air to the bottom) has no surface to draw
                }
                var holder = biomes.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(top), QuartPos.fromBlock(z),
                        random.sampler());
                String biome = holder.unwrapKey().map(found -> found.location().toString())
                        .orElse(TerrainPageBuilder.UNKNOWN_BIOME);
                return new TerrainPageBuilder.Column(top, block, biome);
            });
            built.add(new Built(job, TerrainPageWire.encodePage(page), page.unknown()));
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            LOG.debug("distant terrain page {} failed: {}", key, failure.toString());
            built.add(new Built(job, TerrainPageWire.encodePage(unknownPage(key.page())),
                    TerrainPageWire.side(key.page().level()) * TerrainPageWire.side(key.page().level())));
        }
    }

    private static TerrainPageWire.Page unknownPage(TerrainPageWire.PageKey key) {
        try {
            return TerrainPageBuilder.build(key, (x, z) -> null);
        } catch (InterruptedException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** @return a superflat world's surface, the same everywhere, or null for any other generator */
    private static TerrainPageBuilder.Column flatColumn(ServerLevel level) {
        if (!(level.getChunkSource().getGenerator() instanceof FlatLevelSource flat)) {
            return null;
        }
        List<BlockState> layers = flat.settings().getLayers();
        int top = level.getMinBuildHeight();
        String block = "minecraft:air";
        for (int i = 0; i < layers.size(); i++) {
            BlockState state = layers.get(i);
            if (state != null && !state.isAir()) {
                top = level.getMinBuildHeight() + i + 1;
                block = BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
            }
        }
        return new TerrainPageBuilder.Column(top, block, "");
    }

    private void sendPages() {
        int total = config.totalBytesPerTick();
        for (Viewer viewer : viewers.values()) {
            if (total <= 0) {
                return;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(viewer.player);
            if (player == null) {
                continue;
            }
            int budget = Math.min(config.playerBytesPerTick(), total);
            int used = 0;
            while (!viewer.outgoing.isEmpty() && (used == 0 || used + viewer.outgoing.peek().length <= budget)) {
                byte[] page = viewer.outgoing.poll();
                if (!send(player, PAGE, page)) {
                    viewer.outgoing.clear();
                    break;
                }
                used += page.length;
                pagesSent++;
                bytesSent += page.length;
            }
            total -= used;
        }
    }

    private void invalidate() {
        if (dirty.isEmpty()) {
            return;
        }
        dirty.drain().forEach((dimension, changes) -> {
            if (changes.everything()) {
                forgetDimension(dimension);
                return;
            }
            Set<TerrainPageWire.PageKey> stale = TerrainDirtyBook.stalePages(changes.chunks());
            stale.forEach(page -> {
                Key key = new Key(dimension, page);
                cache.remove(key);
                drop(jobs.get(key));
            });
            for (Viewer viewer : viewers.values()) {
                if (!viewer.dimension.equals(dimension)) {
                    continue;
                }
                viewer.sent.removeIf(key -> stale.contains(key.page()));
                ServerPlayer player = server.getPlayerList().getPlayer(viewer.player);
                if (player == null) {
                    continue;
                }
                // Only edits within the player's own radius are named to them.
                List<int[]> named = new ArrayList<>();
                for (long chunk : changes.chunks()) {
                    if (Math.hypot(ChunkPos.getX(chunk) - player.chunkPosition().x,
                            ChunkPos.getZ(chunk) - player.chunkPosition().z) <= viewer.radiusChunks + 32) {
                        named.add(new int[] {ChunkPos.getX(chunk), ChunkPos.getZ(chunk)});
                    }
                }
                for (int from = 0; from < named.size(); from += TerrainPageWire.MAX_CHUNKS) {
                    send(player, INVALIDATE, TerrainPageWire.encodeInvalidate(
                            named.subList(from, Math.min(named.size(), from + TerrainPageWire.MAX_CHUNKS))));
                }
            }
        });
    }

    /**
     * More of a dimension changed in a second than can be named: every page of it is forgotten, here and by each
     * player in it, who is sent the info again, which empties their pages and restarts their requests.
     */
    private void forgetDimension(String dimension) {
        cache.keySet().removeIf(key -> key.dimension().equals(dimension));
        for (Job job : List.copyOf(jobs.values())) {
            if (job.key.dimension().equals(dimension)) {
                drop(job);
            }
        }
        for (Viewer viewer : viewers.values()) {
            ServerPlayer player = server.getPlayerList().getPlayer(viewer.player);
            if (player != null && viewer.dimension.equals(dimension)) {
                sendInfo(player, viewer);
            }
        }
        LOG.debug("distant terrain: over {} chunks of {} changed in a second; its pages are forgotten", MAX_DIRTY,
                dimension);
    }

    /**
     * Drops a page being built from surfaces that may be stale: what it builds is not cached, and what it held of its
     * player's share and the service's reads is given back now. A submitted job gives its build back when it ends.
     */
    private void drop(Job job) {
        if (job == null) {
            return;
        }
        jobs.remove(job.key);
        inFlight -= job.reading.size();
        for (int i = 0; i < job.reading.size(); i++) {
            job.share.read();
        }
        job.reading.clear();
        if (!job.submitted) {
            job.share.finished();
        }
        // The players who wanted the page still do: the next tick starts it again from fresh surfaces.
    }

    private static boolean send(ServerPlayer player, ResourceLocation channel, byte[] bytes) {
        if (!ServerPlayNetworking.canSend(player, channel)) {
            return false;
        }
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(bytes.length + 5));
        buf.writeByteArray(bytes);
        ServerPlayNetworking.send(player, channel, buf);
        return true;
    }

    /** Stops the worker; the server is stopping. */
    public void stop() {
        worker.shutdownNow();
        decoder.shutdownNow();
        viewers.clear();
        jobs.clear();
        if (running == this) {
            running = null;
        }
    }

    /** @return {@code /voidcraftdev terrain}'s lines */
    public List<String> describe() {
        List<String> lines = new ArrayList<>();
        lines.add("distant terrain #1002: " + (config.enabled() ? "on" : "off") + " radius<=" + config.maxRadiusChunks()
                + " chunks ungenerated=" + (config.generateUnknown() ? "generator" : "hidden") + " viewers="
                + viewers.size() + " jobs=" + jobs.size() + " cached=" + cache.size() + " built=" + pagesBuilt
                + " sent=" + pagesSent + " bytes=" + bytesSent + " refused=" + refused + " captures=" + captures
                + " savedReads=" + savedReads + " unknownColumns=" + unknownColumns);
        for (Viewer viewer : viewers.values()) {
            ServerPlayer player = server.getPlayerList().getPlayer(viewer.player);
            lines.add("  " + (player == null ? viewer.player : player.getGameProfile().getName()) + " in "
                    + viewer.dimension + " radius=" + viewer.radiusChunks + " queued=" + viewer.queued.size()
                    + " outgoing=" + viewer.outgoing.size() + " sent=" + viewer.sent.size() + " reads="
                    + viewer.share.reads() + "/" + config.playerReadsInFlight() + " building=" + viewer.share.jobs()
                    + " pages/s<=" + config.playerPagesPerSecond());
        }
        return lines;
    }
}
