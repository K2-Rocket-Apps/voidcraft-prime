package dev.voidcraft.adapter.fabric.client.terrain;

import dev.voidcraft.adapter.fabric.terrain.IntegratedTerrainSnapshot;
import dev.voidcraft.adapter.fabric.terrain.RemoteTerrainService;
import dev.voidcraft.client.terrain.RemoteTerrainPages;
import dev.voidcraft.client.terrain.TerrainLodMesh;
import dev.voidcraft.client.terrain.TerrainLodMesh.Material;
import dev.voidcraft.client.terrain.TerrainLodMesh.Sample;
import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import dev.voidcraft.contract.terrain.TerrainPageWire;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Distant ground from the server's pages (Issue #1002): on a dedicated server, on another dimension of this world,
 * and on a world whose generator the client cannot run (a flat world). It holds no level, chunk or ticket; the
 * server reads what it already has and the client only interpolates.
 *
 * <p>The server decides where there is ground at all: in space, under a ceiling, or with the operator's switch off,
 * its info refuses and this source draws nothing. A column the server has no surface for (never generated, unless the
 * operator lets it run the generator) is drawn as water at sea level, so the horizon is not holed.
 */
final class RemoteTerrainSource implements TerrainSource {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/terrain-lod");
    private static final int DEFAULT_GRASS = 0x91bd59;
    private static final int DEFAULT_FOLIAGE = 0x77ab2f;
    private static final int DEFAULT_WATER = 0x3f76e4;
    private static volatile RemoteTerrainSource current;
    private static long malformed;

    private final RemoteTerrainPages pages = new RemoteTerrainPages();
    private final Registry<Biome> biomes;
    private final Map<String, Biome> resolved = new ConcurrentHashMap<>();
    private final AtomicLong builds = new AtomicLong();
    private final AtomicLong unknownColumns = new AtomicLong();
    private final int radiusChunks;
    private volatile TerrainPageWire.Info info;
    private long requestsSent;
    private int maximumCoverage;
    private boolean closed;

    private RemoteTerrainSource(ClientLevel level, int radiusChunks) {
        this.biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
        this.radiusChunks = radiusChunks;
    }

    /** Registers the client's receivers once; each hands what it decoded to the open source on the client thread. */
    static void registerNetworking() {
        ClientPlayNetworking.registerGlobalReceiver(RemoteTerrainService.INFO, (client, handler, buf, sender) -> {
            TerrainPageWire.Info decoded;
            try {
                decoded = TerrainPageWire.decodeInfo(buf.readByteArray(TerrainPageWire.INFO_BYTES));
            } catch (RuntimeException bad) {
                malformed++;
                return;
            }
            client.execute(() -> {
                RemoteTerrainSource source = current;
                if (source != null) {
                    source.info(decoded);
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(RemoteTerrainService.PAGE, (client, handler, buf, sender) -> {
            TerrainPageWire.Page decoded;
            try {
                decoded = TerrainPageWire.decodePage(buf.readByteArray(TerrainPageWire.PAGE_BYTES));
            } catch (RuntimeException bad) {
                malformed++;
                return;
            }
            client.execute(() -> {
                RemoteTerrainSource source = current;
                if (source != null && source.info != null) {
                    source.pages.accept(decoded);
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(RemoteTerrainService.INVALIDATE, (client, handler, buf, sender) -> {
            List<int[]> decoded;
            try {
                decoded = TerrainPageWire.decodeInvalidate(buf.readByteArray(TerrainPageWire.INVALIDATE_BYTES));
            } catch (RuntimeException bad) {
                malformed++;
                return;
            }
            client.execute(() -> {
                RemoteTerrainSource source = current;
                if (source != null && source.info != null) {
                    for (int[] chunk : decoded) {
                        source.pages.invalidate(chunk[0], chunk[1]);
                    }
                }
            });
        });
    }

    /** @return whether this server offers distant ground at all; on the client thread */
    static boolean offered() {
        try {
            return Minecraft.getInstance().getConnection() != null
                    && ClientPlayNetworking.canSend(RemoteTerrainService.HELLO);
        } catch (IllegalStateException notConnected) {
            return false;
        }
    }

    /**
     * Opens the source for a level and says hello; any source open before is closed.
     *
     * @param radiusChunks the visual distance wanted
     */
    static RemoteTerrainSource open(ClientLevel level, int radiusChunks) {
        RemoteTerrainSource before = current;
        if (before != null) {
            before.close();
        }
        RemoteTerrainSource source = new RemoteTerrainSource(level, radiusChunks);
        current = source;
        hello(radiusChunks);
        return source;
    }

    private static void hello(int radiusChunks) {
        if (!offered()) {
            return;
        }
        var buf = PacketByteBufs.create();
        buf.writeByteArray(TerrainPageWire.encodeHello(Math.min(radiusChunks, 0xffff)));
        ClientPlayNetworking.send(RemoteTerrainService.HELLO, buf);
    }

    private void info(TerrainPageWire.Info next) {
        info = next;
        // A new info is a new stream: the server forgot every request, so must we, and every tile is out of date.
        pages.clear();
        LOGGER.info("Distant terrain from the server: {} sea={} radius={} chunks", next.refusal(), next.seaLevel(),
                next.radiusChunks());
    }

    /** @return the server's last info, or null before it answered */
    TerrainPageWire.Info info() {
        return info;
    }

    @Override
    public boolean drawable() {
        TerrainPageWire.Info known = info;
        return !closed && known != null && known.refusal() == TerrainPageWire.Refusal.NONE;
    }

    @Override
    public int seaLevel() {
        TerrainPageWire.Info known = info;
        return known == null ? 63 : known.seaLevel();
    }

    @Override
    public void setDuty(int percent) {
        // Interpolating pages is cheap next to running a generator; there is nothing to throttle.
    }

    @Override
    public boolean ready(Tile tile) {
        TerrainPageWire.Info known = info;
        if (!drawable() || known == null) {
            return false;
        }
        // The server answers only within the radius it granted (its cap may be below the setting): a tile beyond it
        // is never asked for, so it does not hold a request slot for ten seconds at a time, forever.
        var player = Minecraft.getInstance().player;
        if (player != null) {
            double dx = tile.x() + tile.blocks() / 2.0 - player.getX();
            double dz = tile.z() + tile.blocks() / 2.0 - player.getZ();
            if (Math.hypot(dx, dz) > known.radiusChunks() * 16.0) {
                return false;
            }
        }
        return pages.ready(tile.x(), tile.z(), tile.blocks(), System.nanoTime());
    }

    @Override
    public MeshResult mesh(Tile tile, boolean speculative) {
        long began = System.nanoTime();
        int level = RemoteTerrainPages.levelFor(tile.blocks());
        int sea = seaLevel();
        TerrainLodMesh mesh = TerrainLodMesh.build(tile, (x, z) -> sample(x, z, level, sea));
        builds.incrementAndGet();
        return new MeshResult(mesh, 0, System.nanoTime() - began);
    }

    private Sample sample(int x, int z, int level, int sea) {
        RemoteTerrainPages.Column column = pages.column(x, z, level);
        if (column == null || column.unknown()) {
            unknownColumns.incrementAndGet();
            Biome biome = column == null ? null : biome(column.biome());
            return new Sample(sea - 0.12f, biome == null ? DEFAULT_WATER : biome.getWaterColor(), Material.WATER);
        }
        Material material = Material.values()[column.material()];
        Biome biome = biome(column.biome());
        int tint = switch (material) {
            case WATER -> biome == null ? DEFAULT_WATER : biome.getWaterColor();
            case OAK_FOREST, SPRUCE_FOREST -> biome == null ? DEFAULT_FOLIAGE : biome.getFoliageColor();
            case GRASS -> biome == null ? DEFAULT_GRASS : biome.getGrassColor(x, z);
            default -> 0xffffff;
        };
        return new Sample(column.height() - 0.12f, tint, material);
    }

    private Biome biome(String id) {
        if (id.isEmpty()) {
            return null;
        }
        Biome known = resolved.get(id);
        if (known != null) {
            return known;
        }
        ResourceLocation location = ResourceLocation.tryParse(id);
        Biome found = location == null ? null : biomes.get(location);
        if (found != null && resolved.size() < 256) {
            resolved.put(id, found);
        }
        return found;
    }

    @Override
    public Map<Tile, Long> changedSavedRegions(Map<Tile, Long> previous) {
        return Map.of();
    }

    @Override
    public void visible(float radius) {
        maximumCoverage = Math.max(maximumCoverage, (int) radius);
    }

    @Override
    public String statistics() {
        return "remote " + pages.describe() + " builds=" + builds.get() + " unknownColumns=" + unknownColumns.get()
                + " requests=" + requestsSent + " malformed=" + malformed + " maxRadius=" + maximumCoverage;
    }

    @Override
    public void interest(int x, int z, int radius) {
        // The server bounds requests by the radius said in the hello; the plan already asks only for tiles in view.
    }

    @Override
    public void clearInterest() {
    }

    @Override
    public boolean prefetchAllowed() {
        return true;
    }

    @Override
    public IntegratedTerrainSnapshot.Changes changesAfter(long sequence) {
        RemoteTerrainPages.Changes changes = pages.changesAfter(sequence);
        List<ChunkPos> chunks = new ArrayList<>(changes.chunks().size());
        for (int[] chunk : changes.chunks()) {
            chunks.add(new ChunkPos(chunk[0], chunk[1]));
        }
        return new IntegratedTerrainSnapshot.Changes(changes.sequence(), chunks, changes.overflow());
    }

    @Override
    public long sequence() {
        return pages.sequence();
    }

    @Override
    public void tick() {
        if (closed || info == null || !offered()) {
            return;
        }
        List<TerrainPageWire.PageKey> asked = pages.takeRequests(System.nanoTime(), TerrainPageWire.MAX_REQUESTS);
        if (asked.isEmpty()) {
            return;
        }
        var buf = PacketByteBufs.create();
        buf.writeByteArray(TerrainPageWire.encodeRequest(asked));
        ClientPlayNetworking.send(RemoteTerrainService.REQUEST, buf);
        requestsSent += asked.size();
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        pages.clear();
        if (current == this) {
            current = null;
            // Stops the server's work for us; on a disconnect there is nobody to tell.
            try {
                hello(0);
            } catch (RuntimeException gone) {
                LOGGER.debug("Distant terrain could not say goodbye", gone);
            }
        }
    }

    /** @return the radius this source said hello with, chunks */
    int radiusChunks() {
        return radiusChunks;
    }
}
