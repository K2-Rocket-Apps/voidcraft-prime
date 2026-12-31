package dev.voidcraft.adapter.fabric.appearance;

import dev.voidcraft.adapter.fabric.match.MatchBlockGuard;
import dev.voidcraft.adapter.fabric.orientation.OrientationRegistrations.PlacedBlockLocator;
import dev.voidcraft.adapter.fabric.space.PlacedBlocks;
import dev.voidcraft.contract.appearance.AppearanceChunkCodec;
import dev.voidcraft.contract.appearance.AppearanceChunkPayload;
import dev.voidcraft.contract.appearance.AppearanceRequest;
import dev.voidcraft.model.appearance.AppearanceFilter;
import dev.voidcraft.model.appearance.AppearanceOperation;
import dev.voidcraft.model.appearance.AppearanceSweep;
import dev.voidcraft.model.appearance.AppearanceSweepScheduler;
import dev.voidcraft.model.appearance.CellOutcome;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.space.WorldPoint;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server's half of the appearance tool: decides every restyle and restore, stores the result with the chunk,
 * and tells the players who can see that chunk.
 *
 * <p>Nothing here changes a block. A record says how a cell is drawn and nothing else, so collision, hitboxes,
 * block entities, ship physics, damage, repair and every Voidcraft system keep seeing the block that is really
 * there. Every request is re-decided from the world: the client sends only what it wants restyled, and the server
 * re-reads each block, checks the player may change it, and skips what cannot be restyled.
 *
 * <p>A large selection is walked over several ticks within {@link AppearanceSweepScheduler}'s shared budget, and
 * every record that changed in a tick goes to the players watching its chunk in one payload per chunk.
 *
 * <p>Server thread only.
 */
public final class AppearanceService {

    /** How far from a creative or operator player, in metres, the block a selection is measured from may be. */
    public static final double MAX_ANCHOR_DISTANCE = 64.0;

    /** How far from any other player the block may be: a block they could reach to build on. */
    public static final double SURVIVAL_ANCHOR_DISTANCE = 8.0;

    /** The fewest ticks between two requests from one player. */
    public static final int REQUEST_INTERVAL_TICKS = 5;

    private static final int PROGRESS_INTERVAL_TICKS = 10;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/appearance");

    private static final AppearanceChunkCodec CHUNK_CODEC = new AppearanceChunkCodec();

    /** A chunk column's records, saved with the chunk. */
    public static final AttachmentType<ChunkAppearances> ATTACHMENT =
            AttachmentRegistry.createPersistent(AppearanceChannels.CHUNK_ATTACHMENT, ChunkAppearances.CODEC);

    private static volatile PlacedBlockLocator locator = block -> Optional.empty();

    private static final AppearanceSweepScheduler<UUID> SWEEPS = new AppearanceSweepScheduler<>();
    private static final Map<UUID, Job> JOBS = new HashMap<>();
    private static final Map<UUID, Long> LAST_REQUEST = new HashMap<>();
    private static final Map<ResourceKey<Level>, Long2ObjectOpenHashMap<IntOpenHashSet>> PENDING =
            new LinkedHashMap<>();

    private AppearanceService() {
    }

    private record Job(ResourceKey<Level> level, AppearanceRequest request, Block target, BlockState appearance,
            AppearanceSweep sweep, long startedTick) {
    }

    /**
     * Installs where a ship's block is in the world now, so the reach check follows a flying ship.
     *
     * @param shipBlocks the locator the bootstrap builds from the Ship API
     */
    public static void installLocator(PlacedBlockLocator shipBlocks) {
        locator = Objects.requireNonNull(shipBlocks, "shipBlocks");
    }

    /** Forgets every pending sweep and change, when the server stops. */
    public static void reset() {
        for (UUID owner : JOBS.keySet()) {
            SWEEPS.cancel(owner);
        }
        JOBS.clear();
        LAST_REQUEST.clear();
        PENDING.clear();
    }

    /**
     * @param chunk a chunk
     * @return its column's records, or null when none of its cells is restyled
     */
    public static ChunkAppearances appearancesOf(LevelChunk chunk) {
        return ((AttachmentTarget) (Object) chunk).getAttached(ATTACHMENT);
    }

    /**
     * Restyles one block now: the tool's right-click with a block in the off hand.
     *
     * @param player who
     * @param pos the block
     * @param appearance the block to look like
     */
    public static void applySingle(ServerPlayer player, BlockPos pos, Block appearance) {
        if (!allowedHere(player, player.serverLevel(), pos)) {
            return;
        }
        if (!AppearanceStates.canWear(appearance.defaultBlockState())) {
            tell(player, Component.translatable("voidcraft.appearance.cannot_wear", appearance.getName()));
            return;
        }
        CellOutcome outcome = visit(player.serverLevel(), player, AppearanceOperation.APPLY, AppearanceFilter.ANY,
                null, appearance.defaultBlockState(), pos.getX(), pos.getY(), pos.getZ());
        tellSingle(player, outcome, AppearanceOperation.APPLY, appearance);
    }

    /**
     * Restores one block's own look now: the tool's sneak and right-click.
     *
     * @param player who
     * @param pos the block
     */
    public static void restoreSingle(ServerPlayer player, BlockPos pos) {
        if (!allowedHere(player, player.serverLevel(), pos)) {
            return;
        }
        CellOutcome outcome = visit(player.serverLevel(), player, AppearanceOperation.RESTORE, AppearanceFilter.ANY,
                null, null, pos.getX(), pos.getY(), pos.getZ());
        tellSingle(player, outcome, AppearanceOperation.RESTORE, null);
    }

    /**
     * Decides a request a player sent from the tool's panel.
     *
     * @param player who
     * @param address the stored block at the time of receipt
     * @param request what they asked for
     */
    static void handle(ServerPlayer player, PlacedBlock address, AppearanceRequest request) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        long now = server.getTickCount();
        Long last = LAST_REQUEST.get(player.getUUID());
        if (last != null && now - last < REQUEST_INTERVAL_TICKS) {
            return;
        }
        LAST_REQUEST.put(player.getUUID(), now);
        if (player.isSpectator() || !player.mayBuild()) {
            tell(player, Component.translatable("voidcraft.appearance.refused"));
            return;
        }
        if (!AppearanceToolItem.holding(player)) {
            return;
        }
        if (SWEEPS.busy(player.getUUID())) {
            tell(player, Component.translatable("voidcraft.appearance.busy"));
            return;
        }
        BlockState appearance = null;
        if (request.operation() == AppearanceOperation.APPLY) {
            Optional<Block> block = BuiltInRegistries.BLOCK.getOptional(new ResourceLocation(request.appearance()));
            if (block.isEmpty() || !AppearanceStates.canWear(block.get().defaultBlockState())) {
                tell(player, Component.translatable("voidcraft.appearance.unknown_block", request.appearance()));
                return;
            }
            appearance = block.get().defaultBlockState();
        }
        ServerLevel level = player.serverLevel();
        BlockCell anchor = request.selection().anchor();
        BlockPos anchorPos = new BlockPos(anchor.x(), anchor.y(), anchor.z());
        if (level instanceof PlacedBlocks.Aboard || !AppearanceWorlds.supports(request.selection())
                || !address.equals(PlacedBlocks.at(level, anchorPos))) {
            tell(player, Component.translatable("voidcraft.appearance.private_level"));
            return;
        }
        if (!level.isLoaded(anchorPos) || !withinReach(player, level, anchorPos)) {
            tell(player, Component.translatable("voidcraft.appearance.too_far"));
            return;
        }
        if (!allowedHere(player, level, anchorPos)) {
            return;
        }
        Block target = level.getBlockState(anchorPos).getBlock();
        if (request.selection().boxVolume() == 1) {
            CellOutcome outcome = visit(level, player, request.operation(), request.filter(), target, appearance,
                    anchor.x(), anchor.y(), anchor.z());
            tellSingle(player, outcome, request.operation(), appearance == null ? null : appearance.getBlock());
            return;
        }
        AppearanceSweep sweep = new AppearanceSweep(request.selection(), request.limit());
        SWEEPS.submit(player.getUUID(), sweep);
        JOBS.put(player.getUUID(), new Job(level.dimension(), request, target, appearance, sweep, now));
        LOG.debug("{} started {} over {} cells at {}", player.getGameProfile().getName(), request.operation(),
                sweep.size(), anchor);
    }

    /**
     * Whether a block is close enough to the player to be the anchor of a selection: where it is now, which for a
     * ship's block is its place in her live frame, not its shipyard position.
     *
     * @param player who
     * @param level their level
     * @param pos the stored position
     * @return true when it is within {@link #MAX_ANCHOR_DISTANCE}
     */
    static boolean withinReach(ServerPlayer player, ServerLevel level, BlockPos pos) {
        WorldPoint centre = shipCentre(level, pos)
                .orElse(new WorldPoint(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5));
        double dx = centre.x() - player.getX();
        double dy = centre.y() - player.getEyeY();
        double dz = centre.z() - player.getZ();
        double reach = privileged(player) ? MAX_ANCHOR_DISTANCE : SURVIVAL_ANCHOR_DISTANCE;
        return dx * dx + dy * dy + dz * dz <= reach * reach;
    }

    private static Optional<WorldPoint> shipCentre(ServerLevel level, BlockPos pos) {
        return locator.worldCentreOfShipBlock(PlacedBlocks.at(level, pos));
    }

    /**
     * @param player a player
     * @return whether they may restyle anything they may build on, at range: creative players and operators
     */
    static boolean privileged(ServerPlayer player) {
        return player.isCreative() || player.hasPermissions(2);
    }

    /**
     * Whether a player may restyle around a block at all. Creative players and operators may restyle anything they
     * may build on. Everyone else may restyle only a ship's blocks: ships are what players build, and restyling the
     * ground (stone as glass) would show every player the ores and caves under it. A selection anchored on a ship
     * stays inside her shipyard, which holds nothing but ships' blocks.
     *
     * @param player who
     * @param level their level
     * @param pos the clicked or anchor block
     * @return true when allowed; otherwise the player has been told why
     */
    static boolean allowedHere(ServerPlayer player, ServerLevel level, BlockPos pos) {
        if (level instanceof PlacedBlocks.Aboard || ShipBand.contains(pos.getX(), pos.getY(), pos.getZ())) {
            tell(player, Component.translatable("voidcraft.appearance.private_level"));
            return false;
        }
        if (privileged(player) || shipCentre(level, pos).isPresent()) {
            return true;
        }
        tell(player, Component.translatable("voidcraft.appearance.ships_only"));
        return false;
    }

    /**
     * Cancels a player's sweep, when they leave.
     *
     * @param owner the player
     */
    public static void cancel(UUID owner) {
        stopSweep(owner);
        LAST_REQUEST.remove(owner);
    }

    static void stopSweep(UUID owner) {
        SWEEPS.cancel(owner);
        JOBS.remove(owner);
    }

    /** @return how many sweeps are running */
    public static int runningSweeps() {
        return SWEEPS.pending();
    }

    /**
     * Runs a tick of sweeps within the shared budget, then tells clients what changed.
     *
     * @param server the server
     */
    public static void tick(MinecraftServer server) {
        if (SWEEPS.pending() > 0) {
            long now = server.getTickCount();
            SWEEPS.tick(owner -> {
                Job job = JOBS.get(owner);
                ServerPlayer player = server.getPlayerList().getPlayer(owner);
                ServerLevel level = job == null ? null : server.getLevel(job.level());
                if (job == null || player == null || level == null || player.serverLevel() != level) {
                    // A player who left, or left the dimension the selection is in, takes it with them.
                    JOBS.remove(owner);
                    return null;
                }
                return (x, y, z) -> visit(level, player, job.request().operation(), job.request().filter(),
                        job.target(), job.appearance(), x, y, z);
            }, (owner, sweep) -> {
                Job job = JOBS.remove(owner);
                ServerPlayer player = server.getPlayerList().getPlayer(owner);
                if (player != null && job != null) {
                    tellFinished(player, job, sweep);
                }
            });
            for (Map.Entry<UUID, Job> entry : JOBS.entrySet()) {
                Job job = entry.getValue();
                if ((now - job.startedTick()) % PROGRESS_INTERVAL_TICKS == 0) {
                    ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
                    if (player != null) {
                        tell(player, Component.translatable("voidcraft.appearance.progress",
                                (int) Math.round(job.sweep().progress() * 100), job.sweep().changed()));
                    }
                }
            }
        }
        flush(server);
    }

    /**
     * Decides one cell.
     *
     * @return what happened there
     */
    static CellOutcome visit(ServerLevel level, ServerPlayer player, AppearanceOperation operation,
            AppearanceFilter filter, Block target, BlockState appearance, int x, int y, int z) {
        if (level instanceof PlacedBlocks.Aboard || y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) {
            return CellOutcome.UNSUPPORTED;
        }
        LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null) {
            return CellOutcome.UNLOADED;
        }
        BlockPos pos = new BlockPos(x, y, z);
        BlockState real = chunk.getBlockState(pos);
        int key = ChunkAppearances.key(x, y, z);
        ChunkAppearances store = appearancesOf(chunk);
        if (operation == AppearanceOperation.RESTORE) {
            AppearanceEntry existing = store == null ? null : store.get(key);
            if (existing == null) {
                return CellOutcome.UNCHANGED;
            }
            if (filter == AppearanceFilter.MATCHING_TARGET && real.getBlock() != target) {
                return CellOutcome.FILTERED;
            }
            if (!mayChange(player, level, pos)) {
                return CellOutcome.REFUSED;
            }
            remove(level, chunk, store, key);
            return CellOutcome.CHANGED;
        }
        if (!AppearanceStates.canRestyle(real)) {
            return CellOutcome.UNSUPPORTED;
        }
        if (filter == AppearanceFilter.MATCHING_TARGET && real.getBlock() != target) {
            return CellOutcome.FILTERED;
        }
        if (!mayChange(player, level, pos)) {
            return CellOutcome.REFUSED;
        }
        if (appearance.getBlock() == real.getBlock()) {
            // Wearing its own look is no appearance at all.
            if (store != null && store.get(key) != null) {
                remove(level, chunk, store, key);
                return CellOutcome.CHANGED;
            }
            return CellOutcome.UNCHANGED;
        }
        if (store == null) {
            store = new ChunkAppearances();
            ((AttachmentTarget) (Object) chunk).setAttached(ATTACHMENT, store);
        }
        if (!store.put(key, new AppearanceEntry(real.getBlock(), appearance))) {
            return CellOutcome.UNCHANGED;
        }
        chunk.setUnsaved(true);
        markChanged(level, chunk.getPos(), key);
        return CellOutcome.CHANGED;
    }

    private static boolean mayChange(ServerPlayer player, ServerLevel level, BlockPos pos) {
        MinecraftServer server = level.getServer();
        return player.mayBuild() && !server.isUnderSpawnProtection(level, pos, player) && player.mayInteract(level, pos)
                && !MatchBlockGuard.guarded(level, pos);
    }

    private static void remove(ServerLevel level, LevelChunk chunk, ChunkAppearances store, int key) {
        if (!store.remove(key)) {
            return;
        }
        if (store.isEmpty()) {
            ((AttachmentTarget) (Object) chunk).removeAttached(ATTACHMENT);
        }
        chunk.setUnsaved(true);
        markChanged(level, chunk.getPos(), key);
    }

    /**
     * Called after a chunk's block changed on the server: a record whose block was replaced by a different one no
     * longer describes it and is dropped. A block that became air or fluid keeps its record, so a hull holed by
     * damage and repaired with the same block looks as it did; {@link #onPlayerBroke} drops the record of a block a
     * player broke on purpose.
     *
     * @param chunk the chunk
     * @param pos the block
     * @param now the block it holds now
     */
    public static void onBlockChanged(LevelChunk chunk, BlockPos pos, BlockState now) {
        if (!(chunk.getLevel() instanceof ServerLevel level) || !level.getServer().isSameThread()) {
            return;
        }
        ChunkAppearances store = appearancesOf(chunk);
        if (store == null) {
            return;
        }
        int key = ChunkAppearances.key(pos.getX(), pos.getY(), pos.getZ());
        AppearanceEntry entry = store.get(key);
        if (entry == null || entry.original() == now.getBlock() || now.isAir()
                || now.getBlock() instanceof LiquidBlock) {
            return;
        }
        remove(level, chunk, store, key);
    }

    /**
     * Called after a player broke a block: its record goes with it.
     *
     * @param level the level
     * @param pos the block
     */
    public static void onPlayerBroke(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel server)) {
            return;
        }
        LevelChunk chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) {
            return;
        }
        ChunkAppearances store = appearancesOf(chunk);
        if (store != null) {
            remove(server, chunk, store, ChunkAppearances.key(pos.getX(), pos.getY(), pos.getZ()));
        }
    }

    private static void markChanged(ServerLevel level, ChunkPos chunk, int key) {
        if (level instanceof PlacedBlocks.Aboard) {
            return;
        }
        PENDING.computeIfAbsent(level.dimension(), k -> new Long2ObjectOpenHashMap<>())
                .computeIfAbsent(chunk.toLong(), k -> new IntOpenHashSet())
                .add(key);
    }

    /**
     * Sends a player everything a chunk's column holds, right after the chunk itself was sent to them.
     *
     * @param player who
     * @param chunkPos the column
     */
    public static void sendSnapshot(ServerPlayer player, ChunkPos chunkPos) {
        // Not gated on canSend: the mod is required on both sides, and the chunks a player is sent as they join go
        // out before their client has registered its channels, so a gate would drop exactly those snapshots.
        if (player.serverLevel() instanceof PlacedBlocks.Aboard) {
            return;
        }
        LevelChunk chunk = player.serverLevel().getChunkSource().getChunkNow(chunkPos.x, chunkPos.z);
        if (chunk == null) {
            return;
        }
        for (AppearanceChunkPayload payload : AppearancePayloads.snapshot(chunkPos.x, chunkPos.z,
                appearancesOf(chunk))) {
            send(player, payload);
        }
    }

    private static void flush(MinecraftServer server) {
        if (PENDING.isEmpty()) {
            return;
        }
        for (Map.Entry<ResourceKey<Level>, Long2ObjectOpenHashMap<IntOpenHashSet>> perLevel : PENDING.entrySet()) {
            ServerLevel level = server.getLevel(perLevel.getKey());
            if (level == null) {
                continue;
            }
            for (Long2ObjectMap.Entry<IntOpenHashSet> perChunk : perLevel.getValue().long2ObjectEntrySet()) {
                ChunkPos chunkPos = new ChunkPos(perChunk.getLongKey());
                LevelChunk chunk = level.getChunkSource().getChunkNow(chunkPos.x, chunkPos.z);
                if (chunk == null) {
                    // Nobody can be watching an unloaded chunk; the next watcher is sent its snapshot.
                    continue;
                }
                var watchers = PlayerLookup.tracking(level, chunkPos);
                if (watchers.isEmpty()) {
                    continue;
                }
                ChunkAppearances store = appearancesOf(chunk);
                List<AppearanceChunkPayload> payloads = AppearancePayloads.delta(chunkPos.x, chunkPos.z,
                        perChunk.getValue().toIntArray(), key -> store == null ? null : store.get(key));
                for (ServerPlayer watcher : watchers) {
                    payloads.forEach(payload -> send(watcher, payload));
                }
            }
        }
        PENDING.clear();
    }

    private static void send(ServerPlayer player, AppearanceChunkPayload payload) {
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(CHUNK_CODEC.encode(payload));
        ServerPlayNetworking.send(player, AppearanceChannels.CHUNK, buf);
    }

    private static void tellSingle(ServerPlayer player, CellOutcome outcome, AppearanceOperation operation,
            Block appearance) {
        Component line = switch (outcome) {
            case CHANGED -> operation == AppearanceOperation.APPLY
                    ? Component.translatable("voidcraft.appearance.applied_one", appearance.getName())
                    : Component.translatable("voidcraft.appearance.restored_one");
            case UNCHANGED -> operation == AppearanceOperation.APPLY
                    ? Component.translatable("voidcraft.appearance.already")
                    : Component.translatable("voidcraft.appearance.nothing_to_restore");
            case UNSUPPORTED -> Component.translatable("voidcraft.appearance.unsupported");
            case FILTERED -> Component.translatable("voidcraft.appearance.filtered");
            case REFUSED -> Component.translatable("voidcraft.appearance.refused");
            case UNLOADED -> Component.translatable("voidcraft.appearance.unloaded");
        };
        tell(player, line);
    }

    private static void tellFinished(ServerPlayer player, Job job, AppearanceSweep sweep) {
        boolean apply = job.request().operation() == AppearanceOperation.APPLY;
        Component line = apply
                ? Component.translatable("voidcraft.appearance.applied_many", sweep.changed(),
                        job.appearance().getBlock().getName())
                : Component.translatable("voidcraft.appearance.restored_many", sweep.changed());
        int refused = sweep.count(CellOutcome.REFUSED);
        int unloaded = sweep.count(CellOutcome.UNLOADED);
        if (refused > 0 || unloaded > 0) {
            line = line.copy().append(Component.translatable("voidcraft.appearance.skipped", refused, unloaded));
        }
        tell(player, line);
        LOG.debug("{} finished {}: {} changed, {} unchanged, {} unsupported, {} filtered, {} refused, {} unloaded",
                player.getGameProfile().getName(), job.request().operation(), sweep.changed(),
                sweep.count(CellOutcome.UNCHANGED), sweep.count(CellOutcome.UNSUPPORTED),
                sweep.count(CellOutcome.FILTERED), refused, unloaded);
    }

    private static void tell(ServerPlayer player, Component line) {
        player.displayClientMessage(line, true);
    }
}
