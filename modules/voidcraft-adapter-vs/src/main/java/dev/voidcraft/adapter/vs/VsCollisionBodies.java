package dev.voidcraft.adapter.vs;

import dev.voidcraft.domain.collision.CollisionBodyPort;
import dev.voidcraft.domain.collision.CollisionCommand;
import dev.voidcraft.domain.collision.CollisionFixtures;
import dev.voidcraft.domain.collision.CollisionObservations;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.valkyrienskies.core.api.ships.ServerShip;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/** Issue #659's developer-only adapter. All engine lookups and teleport syntax stay here. */
public final class VsCollisionBodies implements CollisionBodyPort {
    private record Placed(ServerLevel level, BlockPos at, BlockState before, BlockState ours) { }
    private record Ticket(ServerLevel level, long chunk) { }
    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final VsTestShipFixture fixture;
    private final CollisionObservations observations = new CollisionObservations(8192);
    private final VsNativeContacts contacts;
    private final List<Placed> terrain = new ArrayList<>();
    private final Set<Ticket> tickets = new HashSet<>();
    private final Set<Long> owned = new HashSet<>();
    private final Map<ShipHandle, Map<BlockPos, BlockState>> census = new HashMap<>();
    private final Map<ShipHandle, Set<BlockPos>> dirty = new HashMap<>();
    private final Map<ShipHandle, BlockRegion> regions = new HashMap<>();
    private final Map<ShipHandle, String> fullDigests = new HashMap<>();
    /** Dirty cells the census follows between two ticks; above a carve's largest removal (#666). */
    private static final int CENSUS_DIRTY_CELLS = 16_384;

    @Override
    public int carve(Body body, int count, String face) {
        requireThread();
        ServerLevel level = level(body.frame().dimension());
        BlockCell min = body.extent().min();
        BlockCell max = body.extent().max();
        boolean front = face.equals("front");
        int removed = 0;
        // Outermost layer first: +z for the bow, +x for the side; within a layer, top down.
        int outer = front ? max.z() : max.x();
        int inner = front ? min.z() : min.x();
        for (int layer = outer; layer >= inner && removed < count; layer--) {
            for (int y = max.y(); y >= min.y() && removed < count; y--) {
                int from = front ? min.x() : min.z();
                int to = front ? max.x() : max.z();
                for (int across = from; across <= to && removed < count; across++) {
                    BlockPos at = front ? new BlockPos(across, y, layer) : new BlockPos(layer, y, across);
                    if (level.getBlockState(at).isAir()) {
                        continue;
                    }
                    if (level.setBlock(at, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),
                            Block.UPDATE_CLIENTS)) {
                        removed++;
                    }
                }
            }
        }
        return removed;
    }

    @Override
    public void struckFace(Body body, String axis, double direction) {
        BlockCell min = body.extent().min(); BlockCell max = body.extent().max();
        int[] low = {min.x(), min.y(), min.z()};
        int[] high = {max.x(), max.y(), max.z()};
        int face = axis.equals("x") ? 0 : axis.equals("y") ? 1 : 2;
        for (int i = 0; i < 3; i++) {
            int centre = low[i] + (high[i] - low[i]) / 2;
            if (i == face && direction != 0) { centre = direction > 0 ? high[i] : low[i]; }
            low[i] = Math.max(low[i], centre - 4);
            high[i] = Math.min(high[i], centre + 4);
        }
        regions.put(body.ship(), BlockRegion.between(new BlockCell(low[0], low[1], low[2]),
                new BlockCell(high[0], high[1], high[2])));
    }

    public VsCollisionBodies(MinecraftServer server, VsShipAdapter ships) {
        this.server = server;
        this.ships = ships;
        fixture = VsTestShipFixture.attachedTo(server);
        contacts = new VsNativeContacts(8192, ships::physicsStep);
        ships.blocks().addStructureListener(change -> {
            if (!census.containsKey(change.ship())) { return; }
            Set<BlockPos> pending = dirty.computeIfAbsent(change.ship(), key -> new HashSet<>());
            if (change.region().cellCount() + pending.size() > CENSUS_DIRTY_CELLS) {
                // A change too broad to follow cell by cell (a 5,000-block carve's bounding box): count the ship
                // again once, from the world, on her next census (bounded by the 1,000,000-cell extent limit).
                recount(change.ship());
                return;
            }
            for (BlockPos at : BlockPos.betweenClosed(pos(change.region().min()), pos(change.region().max()))) {
                pending.add(at.immutable());
            }
        });
    }

    @Override
    public Body body(String token) {
        requireThread();
        long number = Long.parseLong(token.replaceFirst("^ship#", ""));
        ShipHandle handle = ships.directory().resolve(new ShipKey(number)).orElseThrow();
        return new Body(handle, ships.state().frameOf(handle).orElseThrow(),
                ships.blocks().extentOf(handle).orElseThrow());
    }

    @Override
    public double supportHeight(Body body) {
        requireThread();
        WorldPoint anchor = body.frame().worldAnchor();
        ServerLevel level = level(body.frame().dimension());
        int x = (int) Math.floor(anchor.x());
        int z = (int) Math.floor(anchor.z());
        return terrain.stream().filter(p -> p.level() == level && p.at().getX() == x && p.at().getZ() == z
                && !p.ours().getCollisionShape(p.level(), p.at()).isEmpty())
                .mapToDouble(p -> p.at().getY() + 1.0).max()
                .orElseGet(() -> worldGround(level, x, z));
    }

    /**
     * With no range pad beneath her (a real hull built by {@code ship spawn}), the world's own ground in her anchor's
     * column: the motion-blocking heightmap of a loaded chunk. Ships live in the shipyard, so none of hers is counted.
     */
    private static double worldGround(ServerLevel level, int x, int z) {
        if (!level.hasChunk(x >> 4, z >> 4)) {
            throw new IllegalArgumentException("drop requires a range pad or loaded ground beneath the ship");
        }
        int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z);
        if (top <= level.getMinBuildHeight()) {
            throw new IllegalArgumentException("drop requires a range pad or ground beneath the ship");
        }
        return top;
    }

    @Override
    public void move(Body body, WorldPoint position, WorldVector velocity, WorldVector spin, boolean opposing) {
        requireThread();
        ServerLevel level = level(body.frame().dimension());
        long id = ships.engineIdFor(body.ship().ship()).orElseThrow();
        // The supported teleport command already used by VsTestShipFixture.turn, with its velocity triples.
        // A range launch deliberately normalises orientation to world axes for reproducible fixture geometry.
        String command = String.format(Locale.ROOT,
                "vs teleport @v[id=%d] %.9f %.9f %.9f (0 %d 0) (%.9f %.9f %.9f) (%.9f %.9f %.9f)",
                id, position.x(), position.y(), position.z(), opposing ? 180 : 0,
                velocity.x(), velocity.y(), velocity.z(),
                spin.x(), spin.y(), spin.z());
        ships.markCollisionTeleport(body.ship());
        int result = server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withLevel(level)
                .withSuppressedOutput().withPermission(4), command);
        if (result <= 0) { throw new IllegalStateException("VS refused range teleport: " + command); }
    }

    @Override
    public String fixture(CollisionCommand.Fixture request, DimensionKey dimension) {
        requireThread();
        ServerLevel level = level(dimension);
        if (terrain.size() > 50000 || owned.size() >= 8) { throw new IllegalStateException("reset the range first"); }
        if (request.hull()) {
            ticket(level, request.x() >> 4, request.z() >> 4);
            var spawn = fixture.spawn(dimension, new VsTestShipPlan(request.x(), request.y(), request.z()));
            owned.add(spawn.engineShipId());
            if (!spawn.matchedThePlan()) { throw new IllegalStateException("range assembler footprint mismatch"); }
            ServerShip ship = engine(spawn.engineShipId());
            var box = ship.getShipAABB();
            BlockState material = block(CollisionFixtures.material(request.kind()));
            for (BlockPos at : BlockPos.betweenClosed(box.minX(), box.minY(), box.minZ(),
                    box.maxX() - 1, box.maxY() - 1, box.maxZ() - 1)) {
                if (!level.getBlockState(at).isAir()) { level.setBlock(at, material, Block.UPDATE_ALL); }
            }
            // Issue #679 (D3): one component on the deck above the plate's centre, where a landing's shock reaches.
            var component = CollisionFixtures.component(request.kind());
            if (component.isPresent()) {
                BlockPos deck = new BlockPos(Math.floorDiv(box.minX() + box.maxX() - 1, 2), box.maxY(),
                        Math.floorDiv(box.minZ() + box.maxZ() - 1, 2));
                if (!level.setBlock(deck, block(component.get()), Block.UPDATE_ALL)) {
                    throw new IllegalStateException("range hull component refused at " + deck);
                }
            }
            fixture.name(spawn.engineShipId(), "voidcraft-collision-" + spawn.engineShipId());
            return "collision hull engine=" + spawn.engineShipId() + " material=" + request.kind()
                    + "; resolve its ship# with collide status after discovery";
        }
        List<Placed> plan = new ArrayList<>();
        for (var cell : CollisionFixtures.terrain(request.kind())) {
            BlockPos at = new BlockPos(request.x() + cell.cell().x(), request.y() + cell.cell().y(),
                    request.z() + cell.cell().z());
            if (level.isOutsideBuildHeight(at) || Math.abs((long) at.getX()) >= 29999900
                    || Math.abs((long) at.getZ()) >= 29999900) {
                throw new IllegalArgumentException("range fixture exceeds world bounds");
            }
            ticket(level, at.getX() >> 4, at.getZ() >> 4);
            BlockState before = level.getBlockState(at);
            if (!before.isAir() || ValkyrienSkies.api().getShipManagingBlock(level, at) != null) {
                throw new IllegalArgumentException("range terrain requires empty, unowned cells: " + at);
            }
            plan.add(new Placed(level, at, before, block(cell.block())));
        }
        for (Placed p : plan) {
            terrain.add(p); // Ledger before mutation, so reset can recover a partial write.
            if (!level.setBlock(p.at(), p.ours(), Block.UPDATE_ALL)) {
                throw new IllegalStateException("range fixture write refused at " + p.at());
            }
        }
        return "collision fixture=" + request.kind() + " blocks=" + plan.size() + " dimension=" + dimension;
    }

    @Override
    public void damaged(dev.voidcraft.model.damage.DamagePlan plan) {
        if (!census.containsKey(plan.ship()) || plan.mutations().isEmpty()) { return; }
        var pending = dirty.computeIfAbsent(plan.ship(), key -> new HashSet<>());
        if (pending.size() + plan.mutations().size() > CENSUS_DIRTY_CELLS) {
            recount(plan.ship());
            return;
        }
        for (var mutation : plan.mutations()) { pending.add(pos(mutation.cell())); }
    }

    private void recount(ShipHandle ship) {
        census.remove(ship);
        dirty.remove(ship);
        fullDigests.remove(ship);
    }

    @Override
    public BlockCell referenceCell(Body body) {
        requireThread();
        if (!CollisionBodyPort.fullCensus(body.extent())) {
            throw new IllegalArgumentException("rest requires a whole-hull census");
        }
        BlockPos at = census.get(body.ship()).keySet().stream()
                .min(java.util.Comparator.<BlockPos>comparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ)
                        .thenComparingInt(BlockPos::getY)).orElseThrow();
        return new BlockCell(at.getX(), at.getY(), at.getZ());
    }

    @Override
    public Blocks blocks(Body body) {
        requireThread();
        ServerLevel level = level(body.frame().dimension());
        BlockRegion region = regions.get(body.ship());
        if (region == null) { throw new IllegalStateException("select the range face before recording"); }
        int cells = 0;
        MessageDigest digest = sha256();
        for (BlockPos at : BlockPos.betweenClosed(pos(region.min()), pos(region.max()))) {
            String value = at.toShortString() + "=" + level.getBlockState(at) + "\n";
            digest.update(value.getBytes(StandardCharsets.UTF_8));
            cells++;
        }
        if (!CollisionBodyPort.fullCensus(body.extent())) {
            return Blocks.patch(region, HexFormat.of().formatHex(digest.digest()));
        }
        Map<BlockPos, BlockState> states = census.computeIfAbsent(body.ship(), key -> {
            Map<BlockPos, BlockState> initial = new HashMap<>();
            for (BlockPos at : BlockPos.betweenClosed(pos(body.extent().min()), pos(body.extent().max()))) {
                BlockState state = level.getBlockState(at);
                if (!state.isAir()) { initial.put(at.immutable(), state); }
            }
            return initial;
        });
        Set<BlockPos> changed = dirty.remove(body.ship());
        if (changed != null) {
            for (BlockPos at : changed) {
                BlockState state = level.getBlockState(at);
                if (state.isAir()) { states.remove(at); } else { states.put(at, state); }
            }
        }
        if (!fullDigests.containsKey(body.ship()) || (changed != null && !changed.isEmpty())) {
            MessageDigest whole = sha256();
            states.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                    whole.update((entry.getKey().toShortString() + "=" + entry.getValue() + "\n")
                            .getBytes(StandardCharsets.UTF_8)));
            fullDigests.put(body.ship(), HexFormat.of().formatHex(whole.digest()));
        }
        return new Blocks(states.size(), fullDigests.get(body.ship()), cells,
                HexFormat.of().formatHex(digest.digest()));
    }

    @Override
    public void observe(List<ShipHandle> bodies) {
        requireThread();
        // Resolve every engine id first, so a refusal leaves the previous selection untouched.
        Set<Long> engineIds = new HashSet<>();
        for (ShipHandle body : bodies) {
            engineIds.add(ships.engineIdFor(body.ship())
                    .orElseThrow(() -> new IllegalStateException("collision body has no engine ship: " + body)));
        }
        ships.observeCollisionPhysics(bodies.isEmpty() ? null : observations);
        observations.select(bodies);
        contacts.select(engineIds);
        census.clear();
        regions.clear();
        fullDigests.clear();
        dirty.clear();
    }

    @Override public List<Observation> drain() { return observations.drain(); }
    @Override public long dropped() { return observations.dropped(); }

    @Override
    public List<Contact> drainContacts() {
        requireThread();
        List<Contact> mapped = new ArrayList<>();
        for (VsNativeContacts.Raw raw : contacts.drain()) {
            mapped.add(new Contact(raw.phase(), dimension(raw.dimension()), label(raw.engineA()), label(raw.engineB()),
                    raw.globalStep(), raw.capturedNanos(), raw.pointCount(), raw.points()));
        }
        return mapped;
    }

    @Override public long contactsDropped() { return contacts.dropped(); }
    @Override public long contactsUnselected() { return contacts.unselected(); }

    /** The engine's dimension string matched, not parsed, against each level's (as VsShipAdapter does). */
    private DimensionKey dimension(String engineDimensionId) {
        for (ServerLevel level : server.getAllLevels()) {
            if (ValkyrienSkies.api().getDimensionId(level).equals(engineDimensionId)) {
                ResourceLocation location = level.dimension().location();
                return new DimensionKey(location.getNamespace(), location.getPath());
            }
        }
        return new DimensionKey("valkyrienskies", "unmapped");
    }

    private String label(long engineId) {
        return ships.handleForEngineId(engineId).map(h -> "ship#" + h.ship().value())
                .orElse("engine#" + engineId);
    }

    public List<String> ownedShips() {
        return owned.stream().sorted().map(id -> {
            ServerShip ship = engine(id);
            String yard = ship == null ? "unloaded" : String.format(Locale.ROOT, "%d %d %d %d %d %d",
                    ship.getShipAABB().minX(), ship.getShipAABB().minY(), ship.getShipAABB().minZ(),
                    ship.getShipAABB().maxX() - 1, ship.getShipAABB().maxY() - 1, ship.getShipAABB().maxZ() - 1);
            return "collision hull engine=" + id + " ship="
                    + ships.handleForEngineId(id).map(h -> h.ship().toString()).orElse("pending")
                    + " shipyard=" + yard;
        }).toList();
    }

    @Override
    public String reset() {
        requireThread();
        observe(List.of());
        int removed = 0;
        for (long id : List.copyOf(owned)) {
            ServerShip ship = engine(id);
            if (ship != null) {
                var bound = ship.getWorldAABB();
                boolean aboard = java.util.stream.StreamSupport.stream(server.getAllLevels().spliterator(), false)
                        .filter(level -> ValkyrienSkies.api().getDimensionId(level)
                                .equals(ship.getChunkClaimDimension()))
                        .flatMap(level -> level.players().stream()).anyMatch(player ->
                                player.getX() >= bound.minX() - 1 && player.getX() <= bound.maxX() + 1
                                && player.getY() >= bound.minY() - 1 && player.getY() <= bound.maxY() + 3
                                && player.getZ() >= bound.minZ() - 1 && player.getZ() <= bound.maxZ() + 1);
                if (aboard) { continue; } // Same occupied-hull refusal as ship despawn; retain ownership for retry.
            }
            if (fixture.delete(id)) { ships.retireDeleted(id); owned.remove(id); removed++; }
        }
        int restored = 0;
        for (Placed p : List.copyOf(terrain)) {
            BlockState current = p.level().getBlockState(p.at());
            if (current.equals(p.before()) || (current.equals(p.ours())
                    && p.level().setBlock(p.at(), p.before(), Block.UPDATE_ALL))) {
                terrain.remove(p); restored++;
            }
        }
        if (!owned.isEmpty() || !terrain.isEmpty()) {
            throw new IllegalStateException("range reset incomplete: ships=" + owned.size()
                    + " cells=" + terrain.size());
        }
        for (Ticket t : tickets) {
            ChunkPos chunk = new ChunkPos(t.chunk());
            t.level().setChunkForced(chunk.x, chunk.z, false);
        }
        int released = tickets.size();
        tickets.clear();
        return "collision reset ships=" + removed + " cells=" + restored + " tickets=" + released + " remaining=0";
    }

    private void ticket(ServerLevel level, int x, int z) {
        Ticket ticket = new Ticket(level, ChunkPos.asLong(x, z));
        if (tickets.size() >= 256 && !tickets.contains(ticket)) { throw new IllegalStateException("range ticket limit");
        }
        if (!level.getForcedChunks().contains(ticket.chunk())) {
            level.setChunkForced(x, z, true);
            tickets.add(ticket);
        }
    }

    private ServerShip engine(long id) {
        return ValkyrienSkies.api().getServerShipWorld(server).getAllShips().getById(id);
    }

    private ServerLevel level(DimensionKey dimension) {
        for (ServerLevel each : server.getAllLevels()) {
            if (each.dimension().location().toString().equals(dimension.toString())) { return each; }
        }
        throw new IllegalArgumentException("range dimension is not loaded: " + dimension);
    }

    private static BlockState block(String id) {
        ResourceLocation key = new ResourceLocation(id);
        if (!BuiltInRegistries.BLOCK.containsKey(key)) { throw new IllegalArgumentException("missing block " + id); }
        return BuiltInRegistries.BLOCK.get(key).defaultBlockState();
    }

    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    private static BlockPos pos(BlockCell cell) { return new BlockPos(cell.x(), cell.y(), cell.z()); }
    private void requireThread() {
        if (!server.isSameThread()) { throw new IllegalStateException("collision range requires server thread"); }
    }
}
