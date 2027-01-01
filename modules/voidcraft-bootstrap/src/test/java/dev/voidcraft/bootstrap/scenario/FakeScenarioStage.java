package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

/**
 * The in-process stage: a flat world at a fixed surface height, and ships made by the fake adapter.
 *
 * <p>It keeps the books a leak test needs — how many chunks are forced, which pads stand, which
 * ships exist, whether the observer is moved — and refuses exactly what the live stage refuses: a
 * pad over something that is not air.
 */
final class FakeScenarioStage implements ScenarioStage {

    static final int SURFACE_Y = 62;
    /** The most cells one pad may cover, as on a live server. */
    static final long MAX_PAD_CELLS = 16_384L;
    static final BlockTypeId STONE = new BlockTypeId("minecraft", "stone");

    private final FakeShipWorld world;
    private final Map<Long, Integer> forced = new HashMap<>();
    private final Map<BlockCell, BlockTypeId> worldBlocks = new LinkedHashMap<>();
    private final List<LaidPad> pads = new ArrayList<>();
    private final Set<ShipKey> ships = new HashSet<>();
    private final Map<ShipKey, String> names = new HashMap<>();
    private final List<String> announcements = new ArrayList<>();
    private final Set<BlockRegion> obstructions = new HashSet<>();
    private final Map<UUID, ObserverSnapshot> observers = new HashMap<>();
    private final Map<UUID, WorldPoint> placed = new HashMap<>();
    private final Map<UUID, String> gameModes = new HashMap<>();
    private final Map<UUID, ObserverSnapshot> securing = new HashMap<>();
    private final Map<UUID, ObserverSnapshot> pendingSecureRejoin = new HashMap<>();
    private Guard guard;
    private Optional<BuildTuning> tuning = Optional.empty();

    /** Gives the stage a server's build tuning, as {@code FabricScenarioStage.configureBuild} does. */
    void configureBuild(BuildTuning given) {
        tuning = Optional.of(given);
    }

    @Override
    public Optional<BuildTuning> buildTuning() {
        return tuning;
    }

    /** One player kept off one volume, mirroring {@code FabricScenarioStage.Guard}. */
    private record Guard(UUID player, DimensionKey dimension, BlockRegion volume) {
    }
    private final Set<Long> operatorForced = new HashSet<>();
    private final Set<Long> unloaded = new HashSet<>();
    /** Unloaded chunks forced in the background, and how many more looks each needs before it reads as loaded. */
    private final Map<Long, Integer> loading = new HashMap<>();
    private int backgroundLooks;
    private int forcedInBackground;
    /** Chunks forced in the background on a server with no time to spare: only {@link #finishLoading} loads them. */
    private final Set<Long> starved = new HashSet<>();
    private int finishedPerCall = -1;
    private int starvedFromChunkX = Integer.MIN_VALUE;
    private int finishCalls;
    private int callsPerChunk;
    private int slowLimit = Integer.MAX_VALUE;
    private int slowFinished;
    private int finishCallAtLastLoad;
    private final Map<List<Object>, Integer> asks = new HashMap<>();
    private int asksUntilReady;
    private final Map<BlockRegion, String> occupants = new LinkedHashMap<>();
    private final List<Optional<UUID>> announcedTo = new ArrayList<>();
    private final List<Optional<UUID>> obstructionExceptions = new ArrayList<>();
    private final Set<UUID> offline = new HashSet<>();
    private final Set<ShipKey> undeletable = new HashSet<>();
    private boolean ceiling;
    private boolean voidWorld;
    private int buildTop = 320;
    private int nextPlate;
    int deleted;
    final Map<BlockCell, dev.voidcraft.model.helm.PilotControlStyle> pilotStyles = new LinkedHashMap<>();

    @Override
    public void configurePilotChair(DimensionKey dimension, BlockCell chair,
            dev.voidcraft.model.helm.PilotControlStyle style) {
        pilotStyles.put(chair, style);
    }


    /** Something a heightmap cannot see — an entity, a parked ship — standing in a region. */
    void occupy(BlockRegion region, String what) {
        occupants.put(region, what);
    }

    /** Whatever {@link #occupy} put in a region walks off. */
    void vacate(BlockRegion region) {
        occupants.remove(region);
    }

    /** A chunk the operator force-loaded before the scenario; a release must leave it forced. */
    void operatorForces(int chunkX, int chunkZ) {
        long packed = pack(chunkX, chunkZ);
        operatorForced.add(packed);
        forced.put(packed, 1);
    }

    /** A chunk that is not loaded until something force-loads it. */
    void unload(int chunkX, int chunkZ) {
        unloaded.add(pack(chunkX, chunkZ));
    }

    /**
     * An unloaded chunk forced in the background reads as loaded only after this many looks at it, as the world's
     * chunk system takes ticks to load one ({@link #forceLoadInBackground}).
     */
    void loadsInBackgroundAfter(int looks) {
        backgroundLooks = looks;
    }

    /**
     * A server whose ticks leave no time between them (the 2026-12-28 gallery, Fault 3): every chunk forced in the
     * background from now on stays unloaded however often it is looked at, as Minecraft finishes such a chunk only in
     * the server's spare time. Only {@link #finishLoading} loads them, this many chunks of its box a call.
     *
     * @param chunksPerCall how many chunks each {@link #finishLoading} finishes; 0 finishes none, ever
     */
    void noTimeToSpare(int chunksPerCall) {
        noTimeToSpare(chunksPerCall, Integer.MIN_VALUE);
    }

    /**
     * {@link #noTimeToSpare(int)} for chunks from one chunk x east only: a test's shipyard plates stand at
     * x = 4,096 and beyond, its arenas round the origin.
     *
     * @param chunksPerCall how many chunks each {@link #finishLoading} finishes
     * @param fromChunkX the lowest chunk x starved
     */
    void noTimeToSpare(int chunksPerCall, int fromChunkX) {
        finishedPerCall = chunksPerCall;
        starvedFromChunkX = fromChunkX;
    }

    /**
     * {@link #noTimeToSpare(int, int)} at less than a chunk a call: each {@link #finishLoading} call that is a multiple
     * of {@code callsPerChunk} finishes one chunk, until {@code atMost} have been finished, and then none ever again.
     *
     * @param callsPerChunk calls a chunk takes
     * @param fromChunkX the lowest chunk x starved
     * @param atMost how many chunks are ever finished
     */
    void slowToLoad(int callsPerChunk, int fromChunkX, int atMost) {
        noTimeToSpare(0, fromChunkX);
        this.callsPerChunk = callsPerChunk;
        this.slowLimit = atMost;
    }

    /** @return the {@link #finishCalls()} count when {@link #slowToLoad} last finished a chunk */
    int finishCallAtLastLoad() {
        return finishCallAtLastLoad;
    }

    /** @return how many times a caller gave the chunk system a share of its tick */
    int finishCalls() {
        return finishCalls;
    }

    /** How often each rectangle has to be asked for before it is ready to be forced; none by default. */
    void readyAfter(int asks) {
        asksUntilReady = asks;
    }

    /** @return how often any rectangle was asked for */
    int asks() {
        return asks.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** @return the rectangles that were ready when they were last asked for */
    long ready() {
        return asks.values().stream().filter(each -> each > asksUntilReady).count();
    }

    @Override
    public boolean readyToForceLoad(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        return asks.merge(List.of(dimension, minX, minZ, maxX, maxZ), 1, Integer::sum) > asksUntilReady;
    }

    /** @return how many chunks were forced in the background */
    int forcedInBackground() {
        return forcedInBackground;
    }

    /** Empties every column, as {@code voidcraft:space} is: the heightmap reads the build floor everywhere. */
    void voidWorld(boolean empty) {
        this.voidWorld = empty;
    }

    void roofed(boolean roofed) {
        this.ceiling = roofed;
    }

    private final Set<ShipKey> heldStill = new HashSet<>();

    /** @return the ships the run holds still now */
    Set<ShipKey> heldStill() {
        return Set.copyOf(heldStill);
    }

    @Override
    public boolean holdStill(ShipKey ship, boolean still) {
        if (!ships.contains(ship)) {
            return false;
        }
        if (still) {
            heldStill.add(ship);
        } else {
            heldStill.remove(ship);
        }
        return true;
    }

    /** Moves the build limit (exclusive), as a ship standing far higher than she was built would see it. */
    void buildTop(int maxY) {
        this.buildTop = maxY;
    }

    void goOffline(UUID player) {
        offline.add(player);
    }

    /** Carried players a return is owed to, who were away when it was due, as FabricScenarioStage keeps them. */
    private final Map<UUID, ObserverSnapshot> pendingReturn = new HashMap<>();
    /** Players {@link #boardPlayerAcross} carried and nothing has returned yet, FabricScenarioStage's boardedFrom. */
    private final Set<UUID> boardedAcross = new HashSet<>();
    /** The production rule for a carried observer who logs out while the run stands. */
    private final dev.voidcraft.application.scenario.CarriedObservers carried =
            new dev.voidcraft.application.scenario.CarriedObservers();

    /**
     * A player logs out, as {@code FabricScenarioStage.leaving} has it: their game mode is put back before the game
     * saves them, wherever they stand.
     */
    void logOut(UUID player) {
        offline.add(player);
        ObserverSnapshot secured = securing.remove(player);
        if (secured != null) {
            gameModes.put(player, secured.gameMode());
            carried.leaving(player, Optional.of(secured),
                    boardedAcross.contains(player) && !pendingReturn.containsKey(player));
        }
    }

    /** They log back in, as {@code FabricScenarioStage.joined} has it: owed a return, they are put back. */
    void logIn(UUID player) {
        comeOnline(player);
        ObserverSnapshot owed = pendingReturn.remove(player);
        if (owed != null) {
            returnPlayerAcross(owed);
        }
        carried.joining(player).ifPresent(again -> {
            securing.put(player, again);
            gameModes.put(player, "creative");
        });
    }

    void comeOnline(UUID player) {
        offline.remove(player);
        ObserverSnapshot pending = pendingRejoin.remove(player);
        if (pending != null) {
            placed.remove(player);
        }
        ObserverSnapshot pendingSecure = pendingSecureRejoin.remove(player);
        if (pendingSecure != null) {
            gameModes.put(player, pendingSecure.gameMode());
        }
    }

    /**
     * An operator deletes a ship with {@code /vs delete}. The engine has her no more, but it says so to nobody: the
     * directory sees her leave the loaded set, as a ship that only unloads does, and retires her hours later.
     */
    void deletedByAnOperator(ShipKey ship) {
        ships.remove(ship);
        heldStill.remove(ship);
        world.suspend(ship);
    }

    /** The engine refuses to delete this ship, as a stuck /vs delete would. */
    void refuseDeletion(ShipKey ship) {
        undeletable.add(ship);
    }

    /** The engine deletes this ship again when asked. */
    void allowDeletion(ShipKey ship) {
        undeletable.remove(ship);
    }

    private final Map<UUID, ObserverSnapshot> pendingRejoin = new HashMap<>();

    private static long pack(int cx, int cz) {
        return (cx & 0xffffffffL) | ((long) cz << 32);
    }

    FakeScenarioStage(FakeShipWorld world) {
        this.world = world;
    }

    private final Map<BlockRegion, String> reserved = new LinkedHashMap<>();

    /** Marks space content a heightmap cannot see yet, which the survey must keep its arena clear of. */
    void reserve(BlockRegion region, String what) {
        reserved.put(region, what);
    }

    @Override
    public Optional<String> reservedContent(DimensionKey dimension, BlockRegion region) {
        for (Map.Entry<BlockRegion, String> each : reserved.entrySet()) {
            BlockRegion other = each.getKey();
            if (other.max().x() >= region.min().x() && other.min().x() <= region.max().x()
                    && other.max().y() >= region.min().y() && other.min().y() <= region.max().y()
                    && other.max().z() >= region.min().z() && other.min().z() <= region.max().z()) {
                return Optional.of(each.getValue());
            }
        }
        return Optional.empty();
    }

    /** Puts something in the way, which the survey must steer around. */
    void obstruct(BlockRegion region) {
        obstructions.add(region);
    }

    @Override
    public Optional<BuildLimits> buildLimits(DimensionKey dimension) {
        return Optional.of(new BuildLimits(-64, buildTop, ceiling));
    }

    @Override
    public boolean areaLoaded(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                long packed = pack(cx, cz);
                if (unloaded.contains(packed) && !forced.containsKey(packed) || starved.contains(packed)) {
                    return false;
                }
                Integer looks = loading.get(packed);
                if (looks != null && looks > 0) {
                    loading.put(packed, looks - 1);
                    return false;
                }
            }
        }
        return true;
    }

    @Override
    public OptionalInt highestSurface(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        if (!areaLoaded(dimension, minX, minZ, maxX, maxZ)) {
            return OptionalInt.empty();
        }
        int highest = voidWorld ? -65 : SURFACE_Y;
        for (BlockRegion region : obstructions) {
            if (region.max().x() >= minX && region.min().x() <= maxX && region.max().z() >= minZ
                    && region.min().z() <= maxZ) {
                highest = Math.max(highest, region.max().y());
            }
        }
        return OptionalInt.of(highest);
    }

    @Override
    public Optional<String> obstruction(DimensionKey dimension, BlockRegion region, Optional<UUID> except) {
        obstructionExceptions.add(except);
        for (Map.Entry<BlockRegion, String> occupant : occupants.entrySet()) {
            BlockRegion other = occupant.getKey();
            if (other.max().x() >= region.min().x() && other.min().x() <= region.max().x()
                    && other.max().y() >= region.min().y() && other.min().y() <= region.max().y()
                    && other.max().z() >= region.min().z() && other.min().z() <= region.max().z()) {
                return Optional.of(occupant.getValue());
            }
        }
        return Optional.empty();
    }

    @Override
    public Optional<String> occupant(DimensionKey dimension, BlockRegion region, Optional<UUID> except) {
        // The fake has no ships to find here either: occupants are exactly what a test put down.
        return obstruction(dimension, region, except);
    }

    @Override
    public boolean touchesShipyard(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        return false;
    }

    @Override
    public ForcedChunks forceLoad(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        int count = ((maxX >> 4) - (minX >> 4) + 1) * ((maxZ >> 4) - (minZ >> 4) + 1);
        if (count > 512) {
            // The same cap FabricScenarioStage applies.
            throw new ScenarioStageException("refusing to force-load " + count + " chunks at once");
        }
        List<Long> chunks = new ArrayList<>();
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                long packed = (cx & 0xffffffffL) | ((long) cz << 32);
                if (!forced.containsKey(packed)) {
                    forced.put(packed, 1);
                    chunks.add(packed);
                }
            }
        }
        return new ForcedChunks(dimension, chunks);
    }

    @Override
    public ForcedChunks forceLoadInBackground(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        ForcedChunks chunks = forceLoad(dimension, minX, minZ, maxX, maxZ);
        forcedInBackground += chunks.chunks().size();
        if (finishedPerCall >= 0) {
            chunks.chunks().stream().filter(chunk -> (int) chunk.longValue() >= starvedFromChunkX)
                    .forEach(starved::add);
        }
        for (long chunk : chunks.chunks()) {
            if (unloaded.contains(chunk)) {
                loading.put(chunk, backgroundLooks);
            }
        }
        return chunks;
    }

    @Override
    public boolean finishLoading(DimensionKey dimension, int minX, int minZ, int maxX, int maxZ) {
        finishCalls++;
        int left = finishedPerCall;
        if (callsPerChunk > 0 && finishCalls % callsPerChunk == 0 && slowFinished < slowLimit) {
            left = 1;
        }
        for (int cx = minX >> 4; cx <= maxX >> 4 && left > 0; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4 && left > 0; cz++) {
                if (starved.remove(pack(cx, cz))) {
                    left--;
                    if (callsPerChunk > 0) {
                        slowFinished++;
                        finishCallAtLastLoad = finishCalls;
                    }
                }
            }
        }
        return areaLoaded(dimension, minX, minZ, maxX, maxZ);
    }

    @Override
    public void release(ForcedChunks chunks) {
        chunks.chunks().stream().filter(chunk -> !operatorForced.contains(chunk)).forEach(forced::remove);
        chunks.chunks().forEach(starved::remove);
    }

    @Override
    public LaidPad layPad(DimensionKey dimension, BlockRegion region, BlockTypeId block) {
        if (region.cellCount() > MAX_PAD_CELLS) {
            // The same cap FabricScenarioStage applies: a hull whose pad passes it fails live and must fail here.
            throw new ScenarioStageException("a pad may cover at most " + MAX_PAD_CELLS + " cells");
        }
        for (int x = region.min().x(); x <= region.max().x(); x++) {
            for (int y = region.min().y(); y <= region.max().y(); y++) {
                for (int z = region.min().z(); z <= region.max().z(); z++) {
                    BlockCell cell = new BlockCell(x, y, z);
                    if (worldBlocks.containsKey(cell) || y <= SURFACE_Y) {
                        throw new ScenarioStageException("the pad would replace a block at " + cell);
                    }
                }
            }
        }
        for (int x = region.min().x(); x <= region.max().x(); x++) {
            for (int y = region.min().y(); y <= region.max().y(); y++) {
                for (int z = region.min().z(); z <= region.max().z(); z++) {
                    worldBlocks.put(new BlockCell(x, y, z), block);
                }
            }
        }
        LaidPad pad = new LaidPad(dimension, region, block);
        pads.add(pad);
        return pad;
    }

    @Override
    public int removePad(LaidPad pad) {
        int cleared = 0;
        for (int x = pad.region().min().x(); x <= pad.region().max().x(); x++) {
            for (int y = pad.region().min().y(); y <= pad.region().max().y(); y++) {
                for (int z = pad.region().min().z(); z <= pad.region().max().z(); z++) {
                    if (worldBlocks.remove(new BlockCell(x, y, z), pad.block())) {
                        cleared++;
                    }
                }
            }
        }
        pads.remove(pad);
        return cleared;
    }

    @Override
    public PlateTicket spawnPlate(DimensionKey dimension, int centreX, int centreY, int centreZ) {
        // Each plate gets its own far model region, as the engine gives each ship its own shipyard.
        nextPlate++;
        BlockCell centre = new BlockCell(4_096 * nextPlate, 128, 4_096 * nextPlate);
        Map<BlockCell, BlockTypeId> plate = new LinkedHashMap<>();
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                plate.put(centre.offset(dx, 0, dz), STONE);
            }
        }
        // In the dimension asked for, as the engine assembles it. Every plate was the overworld's until 2026-12-31, so
        // a hull built in voidcraft:space was flown by a Helm that carried her weight (FlightEnvironment of her frame):
        // the ambush's Warden was asked for 29.5 MN of lift in-process and none live.
        ShipFrame frame = new ShipFrame(dimension, centre.centreInModel(),
                new WorldPoint(centreX + 0.5, centreY + 0.5, centreZ + 0.5), Rotation.IDENTITY, 1.0);
        // Room for a capital hull either side of the plate, as a real shipyard claim (4096 blocks
        // square, full height) has; plates are 4096 apart, so neighbouring claims never overlap.
        BlockRegion claim = BlockRegion.between(centre.offset(-1_024, -128, -1_024), centre.offset(1_023, 383, 1_023));
        ShipKey ship = world.addShip(frame, new MassProperties(49 * 500.0, new ModelPoint(
                centre.x() + 0.5, centre.y() + 0.5, centre.z() + 0.5)), plate, claim);
        world.suspend(ship);
        world.reload(ship);
        ships.add(ship);
        return new PlateTicket(ship.value(), centreX, centreY, centreZ);
    }

    @Override
    public Optional<ShipKey> shipOf(PlateTicket ticket) {
        ShipKey ship = new ShipKey(ticket.engineShipId());
        var state = world.directory().stateOf(ship);
        return state.isAvailable() && state.orElseThrow() == ShipLifecycleState.ACTIVE
                ? Optional.of(ship) : Optional.empty();
    }

    @Override
    public boolean nameShip(ShipKey ship, String name) {
        // The same rule VsTestShipFixture.name enforces on a live server.
        if (!name.matches("[a-z0-9-]{1,64}")) {
            throw new IllegalArgumentException("not a usable ship name: " + name);
        }
        names.put(ship, name);
        return ships.contains(ship);
    }

    @Override
    public boolean deleteShip(PlateTicket ticket) {
        ShipKey ship = new ShipKey(ticket.engineShipId());
        if (undeletable.contains(ship)) {
            return false;
        }
        if (ships.remove(ship)) {
            heldStill.remove(ship);
            deleted++;
        }
        // As on a live server: deleting her here retires her at once, also when the engine had already lost her.
        if (world.directory().stateOf(ship).isAvailable()) {
            world.retire(ship);
        }
        return true;
    }

    /** Entities a test put in the world, with their scoreboard tags (Issue #315's stand-in for #336's crew). */
    private final Map<UUID, Set<String>> tagged = new LinkedHashMap<>();
    private int turns;

    /**
     * Puts an entity carrying tags in the world, as #336 will seat a crew member.
     *
     * @param tags its scoreboard tags
     * @return its id
     */
    UUID summonTagged(String... tags) {
        UUID id = UUID.randomUUID();
        tagged.put(id, new HashSet<>(List.of(tags)));
        return id;
    }

    /** @return how many times a ship was turned */
    int turns() {
        return turns;
    }

    @Override
    public boolean turnShip(ShipKey ship, double yawDegrees) {
        if (!ships.contains(ship)) {
            return false;
        }
        // As /vs teleport does: the same world position, a new yaw about world +Y.
        ShipFrame frame = world.frameOf(ship);
        world.reposition(ship, frame.worldAnchor(), Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(yawDegrees)));
        turns++;
        return true;
    }

    @Override
    public List<Long> engineShipsNamedWithPrefix(String prefix) {
        List<Long> found = new ArrayList<>();
        names.forEach((ship, name) -> {
            if (ships.contains(ship) && name.startsWith(prefix)) {
                found.add(ship.value());
            }
        });
        return found;
    }

    /** Every claim purged, in order. */
    final List<ShipyardClaim> purged = new ArrayList<>();
    boolean purgeReady = true;

    @Override
    public Optional<ShipyardClaim> shipyardOf(PlateTicket ticket) {
        ShipKey ship = new ShipKey(ticket.engineShipId());
        if (!ships.contains(ship)) {
            return Optional.empty();
        }
        BlockRegion claim = world.claimOf(ship);
        return Optional.of(new ShipyardClaim(world.frameOf(ship).dimension(),
                claim.min().x() >> 4, claim.min().z() >> 4, claim.max().x() >> 4, claim.max().z() >> 4));
    }

    @Override
    public Purge purgeShipyard(ShipyardClaim claim) {
        if (!purgeReady) {
            return new Purge(Purge.Status.WAITING, 0, 0L, "a chunk is still loaded");
        }
        purged.add(claim);
        return new Purge(Purge.Status.PURGED, 4, 4L * 2_174_976, "4 region files");
    }

    @Override
    public int engineShipCount() {
        return ships.size();
    }

    @Override
    public int removeTaggedEntities(String tag, Optional<String> unless) {
        int before = tagged.size();
        tagged.values().removeIf(tags -> tags.contains(tag) && unless.map(spare -> !tags.contains(spare)).orElse(true));
        return before - tagged.size();
    }

    @Override
    public int countTaggedEntities(String tag) {
        return (int) tagged.values().stream().filter(tags -> tags.contains(tag)).count();
    }

    @Override
    public List<Long> forcedChunks(DimensionKey dimension) {
        return List.copyOf(forced.keySet());
    }

    @Override
    public Optional<ObserverSnapshot> captureObserver(UUID player) {
        ObserverSnapshot snapshot = new ObserverSnapshot(player, FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, SURFACE_Y + 1, 0.5), 0f, 0f, "survival");
        observers.put(player, snapshot);
        return Optional.of(snapshot);
    }

    /** Where each player is standing, as a test walks them about. */
    private final Map<UUID, WorldPoint> standing = new HashMap<>();

    /**
     * Walks a player to a point.
     *
     * @param player the player
     * @param at where their feet are
     */
    void walk(UUID player, WorldPoint at) {
        standing.put(player, at);
    }

    @Override
    public Optional<ObserverSnapshot> standing(UUID player) {
        if (offline.contains(player)) {
            return Optional.empty();
        }
        return Optional.of(new ObserverSnapshot(player, dimensionOf(player),
                standing.getOrDefault(player, new WorldPoint(0.5, SURFACE_Y + 1, 0.5)), 0f, 0f,
                gameModes.getOrDefault(player, "survival")));
    }

    /**
     * The dimension each player is in, as the game would know it: the overworld until {@link #boardPlayerAcross}
     * carries them elsewhere, and back when {@link #returnPlayerAcross} returns them.
     */
    private final Map<UUID, DimensionKey> dimensions = new HashMap<>();

    /**
     * Puts a player in a dimension, as if they had gone there themselves before asking for a scenario.
     *
     * @param player the player
     * @param dimension where they are
     */
    void enter(UUID player, DimensionKey dimension) {
        dimensions.put(player, dimension);
    }

    /** @return the dimension a player is in now: the overworld unless a scenario carried them across */
    DimensionKey dimensionOf(UUID player) {
        return dimensions.getOrDefault(player, FakeShipWorld.OVERWORLD);
    }

    @Override
    public Optional<WorldPoint> observerPosition(UUID player, DimensionKey dimension) {
        if (offline.contains(player) || !dimensionOf(player).equals(dimension)) {
            return Optional.empty();
        }
        return Optional.ofNullable(standing.get(player));
    }

    @Override
    public Optional<ObserverSnapshot> boardPlayerAcross(UUID player, DimensionKey dimension, WorldPoint feet,
            WorldPoint lookAt) {
        DimensionKey from = dimensionOf(player);
        Optional<ObserverSnapshot> boardedFrom = boardPlayer(player, dimension, feet, lookAt);
        boardedFrom.ifPresent(before -> dimensions.put(player, dimension));
        boardedFrom.ifPresent(before -> boardedAcross.add(player));
        // Where they stood before, in the dimension they stood in, as the game's crossing records it.
        return boardedFrom.map(before -> new ObserverSnapshot(player, from, before.position(), before.yaw(),
                before.pitch(), before.gameMode()));
    }

    @Override
    public boolean returnPlayerAcross(ObserverSnapshot snapshot) {
        if (!returnPlayer(snapshot)) {
            if (offline.contains(snapshot.player())) {
                pendingReturn.put(snapshot.player(), snapshot);
            }
            return false;
        }
        boardedAcross.remove(snapshot.player());
        dimensions.put(snapshot.player(), snapshot.dimension());
        return true;
    }

    @Override
    public boolean placeObserver(UUID player, DimensionKey dimension, WorldPoint eye, WorldPoint lookAt) {
        if (offline.contains(player) || !observers.containsKey(player)) {
            return false;
        }
        placed.put(player, eye);
        return true;
    }

    /** Where {@link #boardPlayer} last put each player, and where they return to. */
    private final Map<UUID, WorldPoint> boarded = new HashMap<>();
    private final Map<UUID, WorldPoint> returned = new HashMap<>();

    @Override
    public Optional<ObserverSnapshot> boardPlayer(UUID player, DimensionKey dimension, WorldPoint feet,
            WorldPoint lookAt) {
        if (offline.contains(player)) {
            return Optional.empty();
        }
        WorldPoint before = standing.getOrDefault(player, new WorldPoint(0.5, SURFACE_Y + 1, 0.5));
        boarded.put(player, feet);
        standing.put(player, feet);
        return Optional.of(new ObserverSnapshot(player, dimension, before, 0f, 0f,
                gameModes.getOrDefault(player, "survival")));
    }

    @Override
    public boolean returnPlayer(ObserverSnapshot snapshot) {
        if (offline.contains(snapshot.player())) {
            return false;
        }
        boarded.remove(snapshot.player());
        standing.put(snapshot.player(), snapshot.position());
        returned.put(snapshot.player(), snapshot.position());
        return true;
    }

    /** @return where {@link #boardPlayer} put a player, while they are still aboard */
    Optional<WorldPoint> boardedAt(UUID player) {
        return Optional.ofNullable(boarded.get(player));
    }

    /** @return where {@link #returnPlayer} last put a player back */
    Optional<WorldPoint> returnedTo(UUID player) {
        return Optional.ofNullable(returned.get(player));
    }

    @Override
    public boolean restoreObserver(ObserverSnapshot snapshot) {
        if (observers.remove(snapshot.player()) == null) {
            return true;
        }
        if (offline.contains(snapshot.player())) {
            pendingRejoin.put(snapshot.player(), snapshot);
            return false;
        }
        placed.remove(snapshot.player());
        return true;
    }

    @Override
    public Optional<ObserverSnapshot> secureObserver(UUID player) {
        if (offline.contains(player)) {
            return Optional.empty();
        }
        String before = gameModes.getOrDefault(player, "survival");
        ObserverSnapshot snapshot = new ObserverSnapshot(player, FakeShipWorld.OVERWORLD,
                new WorldPoint(0.5, SURFACE_Y + 1, 0.5), 0f, 0f, before);
        securing.put(player, snapshot);
        gameModes.put(player, "creative");
        return Optional.of(snapshot);
    }

    @Override
    public boolean restoreObserverGameMode(ObserverSnapshot snapshot) {
        if (securing.remove(snapshot.player()) == null) {
            carried.released(snapshot.player());
            return true;
        }
        if (offline.contains(snapshot.player())) {
            pendingSecureRejoin.put(snapshot.player(), snapshot);
            return false;
        }
        gameModes.put(snapshot.player(), snapshot.gameMode());
        return true;
    }

    @Override
    public void guardFromObserver(UUID player, DimensionKey dimension, BlockRegion volume) {
        guard = new Guard(player, dimension, volume);
    }

    @Override
    public void clearObserverGuard() {
        guard = null;
    }

    @Override
    public void announce(Optional<UUID> player, String line) {
        announcements.add(line);
        announcedTo.add(player);
    }

    /** Every caption the run put on the picture, in order. */
    final List<dev.voidcraft.contract.scenario.ScenarioCaption> captions = new ArrayList<>();

    @Override
    public void caption(Optional<UUID> player, dev.voidcraft.contract.scenario.ScenarioCaption caption) {
        captions.add(caption);
    }

    /** @return who each announcement was addressed to, in order, empty for the log alone */
    List<Optional<UUID>> announcedTo() {
        return List.copyOf(announcedTo);
    }

    /** @return the player each obstruction check let stand in the volume it judged, empty for none */
    List<Optional<UUID>> obstructionExceptions() {
        return List.copyOf(obstructionExceptions);
    }

    @Override
    public OptionalLong lastServerTickNanos() {
        return OptionalLong.empty();
    }

    private long clockStep;
    private long clockNow;

    /** Makes {@link #nanoTime} advance by exactly this much each time it is read, from then on. */
    void steppedClock(long nanosPerRead) {
        clockStep = nanosPerRead;
    }

    @Override
    public long nanoTime() {
        if (clockStep == 0) {
            return System.nanoTime();
        }
        clockNow += clockStep;
        return clockNow;
    }

    /** @return chunks forced by the scenario, not counting the operator's own */
    int forcedChunks() {
        return (int) forced.keySet().stream().filter(chunk -> !operatorForced.contains(chunk)).count();
    }

    boolean operatorChunkStillForced(int chunkX, int chunkZ) {
        return forced.containsKey(pack(chunkX, chunkZ));
    }

    String nameOf(ShipKey ship) {
        return names.get(ship);
    }

    int padsStanding() {
        return pads.size();
    }

    /** @return the pads and pylons standing now, in the order they were laid */
    List<LaidPad> padsLaid() {
        return List.copyOf(pads);
    }

    int worldBlocks() {
        return worldBlocks.size();
    }

    int liveShips() {
        return ships.size();
    }

    boolean observerMoved(UUID player) {
        return placed.containsKey(player);
    }

    Optional<WorldPoint> observerAt(UUID player) {
        return Optional.ofNullable(placed.get(player));
    }

    String gameModeOf(UUID player) {
        return gameModes.getOrDefault(player, "survival");
    }

    boolean observerGuarded(UUID player) {
        return guard != null && guard.player().equals(player);
    }

    Optional<BlockRegion> guardVolume() {
        return Optional.ofNullable(guard).map(Guard::volume);
    }

    List<String> announcements() {
        return List.copyOf(announcements);
    }
}
