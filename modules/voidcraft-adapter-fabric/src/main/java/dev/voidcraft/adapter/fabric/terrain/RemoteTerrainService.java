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
 * surface invalidate the pages holding them once a second.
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

    private static volatile RemoteTerrainService running;

    /**
     * The operator's settings, {@code config/voidcraft-terrain-server.properties}.
     *
     * @param enabled whether pages are served at all
     * @param maxRadiusChunks the farthest a page may be from its player
     * @param generateUnknown whether a never-generated column is estimated from the noise generator
     * @param playerBytesPerTick page bytes one player is sent a tick
     * @param totalBytesPerTick page bytes all players are sent a tick
     */
    public record Config(boolean enabled, int maxRadiusChunks, boolean generateUnknown, int playerBytesPerTick,
            int totalBytesPerTick) {
        public static final String FILE = "voidcraft-terrain-server.properties";

        public Config {
            maxRadiusChunks = Math.max(16, Math.min(1_024, maxRadiusChunks));
            playerBytesPerTick = Math.max(4_096, Math.min(262_144, playerBytesPerTick));
            totalBytesPerTick = Math.max(playerBytesPerTick, Math.min(1_048_576, totalBytesPerTick));
        }

        public static Config defaults() {
            return new Config(true, 256, false, 24_576, 98_304);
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
                    number(properties, "totalBytesPerTick", base.totalBytesPerTick()));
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

        Viewer(UUID player, int radiusChunks) {
            this.player = player;
            this.radiusChunks = radiusChunks;
        }
    }

    /** One page being built: the chunks it reads, captured or on their way from disk. */
    private static final class Job {
        final Key key;
        final ServerLevel level;
        /**
         * The one column of each chunk the page samples, by chunk: samples sit every 16, 32 or 64 blocks from a page
         * corner, so each falls on its chunk's north-west corner, and nothing else of the chunk is kept.
         */
        final Map<Long, TerrainChunkSurface.Column> chunks = new HashMap<>();
        final Map<Long, CompletableFuture<Optional<TerrainChunkSurface.Column>>> reading = new HashMap<>();
        final ArrayDeque<Long> toCapture = new ArrayDeque<>();
        final Set<Long> planned = new HashSet<>();
        boolean submitted;

        Job(Key key, ServerLevel level) {
            this.key = key;
            this.level = level;
        }
    }

    private record Built(Key key, byte[] bytes, int unknown) { }

    private final MinecraftServer server;
    private final Config config;
    private final Map<UUID, Viewer> viewers = new LinkedHashMap<>();
    private final Map<Key, Job> jobs = new LinkedHashMap<>();
    private final Map<Key, byte[]> cache = new LinkedHashMap<>(64, 0.75f, true);
    private final ConcurrentLinkedQueue<Built> built = new ConcurrentLinkedQueue<>();
    private final Map<String, Set<Long>> dirty = new HashMap<>();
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
                service.viewers.remove(handler.getPlayer().getUUID());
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
        Set<Long> chunks = service.dirty.computeIfAbsent(level.dimension().location().toString(),
                ignored -> new HashSet<>());
        if (chunks.size() < MAX_DIRTY) {
            chunks.add(chunk.getPos().toLong());
        }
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
        Viewer viewer = new Viewer(player.getUUID(), Math.min(radiusChunks, config.maxRadiusChunks()));
        viewers.put(player.getUUID(), viewer);
        sendInfo(player, viewer);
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
        for (Built done; (done = built.poll()) != null; ) {
            jobs.remove(done.key());
            cache.put(done.key(), done.bytes());
            while (cache.size() > CACHED_PAGES) {
                Iterator<Key> oldest = cache.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
            pagesBuilt++;
            unknownColumns += done.unknown();
        }
        if (viewers.isEmpty()) {
            return;
        }
        for (Viewer viewer : List.copyOf(viewers.values())) {
            ServerPlayer player = server.getPlayerList().getPlayer(viewer.player);
            if (player == null) {
                viewers.remove(viewer.player);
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
                } else if (!jobs.containsKey(key) && jobs.size() < 256) {
                    jobs.put(key, start(key, player.serverLevel()));
                }
            }
        }
        advanceJobs();
        sendPages();
        if (server.getTickCount() % 20 == 0) {
            invalidate();
        }
    }

    private Job start(Key key, ServerLevel level) {
        Job job = new Job(key, level);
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
                } else if (inFlight < READS_IN_FLIGHT) {
                    int minY = job.level.getMinBuildHeight();
                    int height = job.level.getHeight();
                    job.reading.put(chunk, job.level.getChunkSource().chunkMap.read(new ChunkPos(x, z))
                            .thenApplyAsync(tag -> decode(tag, minY, height, x << 4, z << 4), decoder));
                    inFlight++;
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
                    worker.execute(() -> build(job.key, job.level, surfaces));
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
    private void build(Key key, ServerLevel level, Map<Long, TerrainChunkSurface.Column> surfaces) {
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
            built.add(new Built(key, TerrainPageWire.encodePage(page), page.unknown()));
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException failure) {
            LOG.debug("distant terrain page {} failed: {}", key, failure.toString());
            built.add(new Built(key, TerrainPageWire.encodePage(unknownPage(key.page())),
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
        Map<String, Set<Long>> changed = new HashMap<>(dirty);
        dirty.clear();
        changed.forEach((dimension, chunks) -> {
            Set<TerrainPageWire.PageKey> stale = new HashSet<>();
            for (long chunk : chunks) {
                int blockX = ChunkPos.getX(chunk) << 4;
                int blockZ = ChunkPos.getZ(chunk) << 4;
                for (int level = 0; level < 3; level++) {
                    // A chunk on a page's west or north edge is also the sample row of the page before it.
                    for (int dx = -1; dx <= 0; dx++) {
                        for (int dz = -1; dz <= 0; dz++) {
                            TerrainPageWire.PageKey page = TerrainPageWire.PageKey.containing(
                                    blockX + dx * 16, blockZ + dz * 16, level);
                            stale.add(page);
                        }
                    }
                }
            }
            stale.forEach(page -> cache.remove(new Key(dimension, page)));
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
                for (long chunk : chunks) {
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
                    + " outgoing=" + viewer.outgoing.size() + " sent=" + viewer.sent.size());
        }
        return lines;
    }
}
