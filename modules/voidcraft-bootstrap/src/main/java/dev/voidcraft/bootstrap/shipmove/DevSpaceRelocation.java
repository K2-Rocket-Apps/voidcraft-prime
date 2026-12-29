package dev.voidcraft.bootstrap.shipmove;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #745's {@code /voidcraftdev ship space} and {@code ship overworld}: moves a ship, and every player aboard her,
 * to {@code voidcraft:space} or back to the Overworld for testing. The ship is fenced and moved by
 * {@link VsShipAdapter#beginDeveloperRelocation}, the planet transfer's qualified native route; once the engine holds
 * her in the destination and she is ACTIVE again, each player is put back at the point of her deck they stood on, by
 * the planet transfer's own placement ({@link ShipCrewCarrier}). A ship sent to space is remembered where she left,
 * so {@code ship overworld} with no point brings her back there.
 *
 * <p>A developer fixture, not a gameplay path: there is no journal, so a crash mid-move is not recovered, and the
 * destination is not cleared. One move at a time. Server thread only.
 */
public final class DevSpaceRelocation {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/dev-relocation");
    private static final TicketType<ChunkPos> TICKET = TicketType.create(
            "voidcraft_dev_relocation", Comparator.comparingLong(ChunkPos::toLong));
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    /** Destination chunks ticketed while she is on her way; a hull needing more is refused. */
    static final int MAX_TICKETS = 1_024;
    /** Ticks she has to arrive before she is resumed wherever the engine holds her. */
    static final int ARRIVAL_TICKS = 200;

    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final Predicate<ShipKey> refusedShips;
    private final SpaceRelocationPlanner planner = new SpaceRelocationPlanner();
    private final ShipCrewCarrier crew = new ShipCrewCarrier();
    /** Where each ship this command sent to space stood in the Overworld when she left; this run only. */
    private final Map<ShipKey, WorldPoint> origins = new HashMap<>();
    private Pending pending;
    private String lastOutcome = "no ship has been moved by ship space or ship overworld this run";

    private record Rider(UUID player, String name, ModelPoint local) { }

    private static final class Pending {
        final ShipKey ship;
        final ShipHandle fenced;
        final ShipFrame source;
        final List<Rider> riders;
        final List<ChunkPos> tickets;
        final ServerLevel destination;
        final DimensionKey destinationKey;
        int ticks;
        boolean late;

        Pending(ShipKey ship, ShipHandle fenced, ShipFrame source, List<Rider> riders, List<ChunkPos> tickets,
                ServerLevel destination, DimensionKey destinationKey) {
            this.ship = ship; this.fenced = fenced; this.source = source; this.riders = riders;
            this.tickets = tickets; this.destination = destination; this.destinationKey = destinationKey;
        }
    }

    /** What a move is checked against once the ship has been read: her frame and extent give the answer. */
    private record Prepared(ShipFrame frame, BlockRegion extent) { }

    /**
     * @param refusedShips ships that may not be moved, such as a match's
     */
    public DevSpaceRelocation(MinecraftServer server, VsShipAdapter ships, Predicate<ShipKey> refusedShips) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.refusedShips = Objects.requireNonNull(refusedShips, "refusedShips");
    }

    /**
     * Sends a ship to space, or says why not.
     *
     * @param ship the ship
     * @param requested her world anchor in space, or empty for the default arrival
     * @return what was done
     * @throws IllegalStateException when she may not be sent, with the reason
     */
    public List<String> send(ShipKey ship, Optional<WorldPoint> requested) {
        Objects.requireNonNull(requested, "requested");
        return move(ship, SpaceDimension.LEVEL, SpaceDimension.KEY, (band, border, prepared, players) ->
                planner.plan(prepared.frame(), prepared.extent(), SpaceDimension.KEY, requested, band, border,
                        players));
    }

    /**
     * Brings a ship back to the Overworld, or says why not.
     *
     * @param ship the ship
     * @param requested her world anchor in the Overworld, or empty for where {@link #send} took her from
     * @return what was done
     * @throws IllegalStateException when she may not be moved, with the reason
     */
    public List<String> bringBack(ShipKey ship, Optional<WorldPoint> requested) {
        Objects.requireNonNull(requested, "requested");
        return move(ship, Level.OVERWORLD, OVERWORLD, (band, border, prepared, players) -> {
            Optional<WorldPoint> anchor = requested.or(() -> Optional.ofNullable(origins.get(ship)));
            if (anchor.isEmpty()) {
                return new SpaceRelocationPlanner.Refused("she was not sent to space by ship space this run, so"
                        + " there is no place to bring her back to; name one: ship overworld <here|id> <x> <y> <z>");
            }
            return planner.planTo(prepared.frame(), prepared.extent(), OVERWORLD, anchor.orElseThrow(), band, border,
                    players);
        });
    }

    /**
     * Moves a ship within her own dimension (Issue #43's {@code ship jump}), or says why not.
     *
     * @param ship the ship
     * @param anchor her new world anchor
     * @return what was done
     * @throws IllegalStateException when she may not be moved, with the reason
     */
    public List<String> jump(ShipKey ship, WorldPoint anchor) {
        Objects.requireNonNull(anchor, "anchor");
        ShipFrame frame = ships.directory().resolve(ship).value()
                .flatMap(handle -> ships.state().frameOf(handle).value())
                .orElseThrow(() -> new IllegalStateException("ship " + ship.value() + " has no readable pose"));
        DimensionKey here = frame.dimension();
        ResourceKey<Level> level = ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(here.namespace(), here.path()));
        return move(ship, level, here, (band, border, prepared, players) ->
                planner.planWithin(prepared.frame(), prepared.extent(), anchor, band, border, players));
    }

    @FunctionalInterface
    private interface Plan {
        SpaceRelocationPlanner.Result plan(SpaceRelocationPlanner.Band band, SpaceRelocationPlanner.Border border,
                Prepared prepared, int players);
    }

    private List<String> move(ShipKey ship, ResourceKey<Level> destinationLevel, DimensionKey destinationKey,
            Plan plan) {
        Objects.requireNonNull(ship, "ship");
        if (pending != null) {
            throw new IllegalStateException("ship " + pending.ship.value() + " is still on her way to "
                    + pending.destinationKey + "; see /voidcraftdev ship space status");
        }
        ShipHandle handle = ships.directory().resolve(ship).value().orElseThrow(
                () -> new IllegalStateException("ship " + ship.value() + " is not available"));
        ShipLifecycleState state = ships.directory().stateOf(ship).value().orElse(null);
        if (state != ShipLifecycleState.ACTIVE) {
            throw new IllegalStateException("ship " + ship.value() + " is " + state + ", not ACTIVE");
        }
        if (refusedShips.test(ship)) {
            throw new IllegalStateException("ship " + ship.value() + " belongs to a match; it is never moved by hand");
        }
        ShipFrame frame = ships.state().frameOf(handle).value().orElseThrow(
                () -> new IllegalStateException("ship " + ship.value() + " has no readable pose"));
        BlockRegion extent = ships.blocks().extentOf(handle).value().orElseThrow(
                () -> new IllegalStateException("ship " + ship.value() + " has no readable extent"));
        ServerLevel source = levelOf(frame.dimension()).orElseThrow(
                () -> new IllegalStateException(frame.dimension() + " is not loaded"));
        ServerLevel destination = server.getLevel(destinationLevel);
        if (destination == null) { throw new IllegalStateException(destinationKey + " is not loaded"); }

        List<ShipCrewCarrier.Aboard> everyone = ShipCrewCarrier.aboard(source, frame, extent);
        List<ShipCrewCarrier.Aboard> aboard = everyone.stream().filter(a -> !a.player().isPassenger()).toList();
        long seated = everyone.size() - aboard.size();
        SpaceRelocationPlanner.Result result = plan.plan(
                new SpaceRelocationPlanner.Band(destination.getMinBuildHeight(), destination.getMaxBuildHeight()),
                (x, z) -> destination.getWorldBorder().isWithinBounds(x, z), new Prepared(frame, extent),
                everyone.size());
        if (result instanceof SpaceRelocationPlanner.Refused refused) {
            throw new IllegalStateException("ship " + ship.value() + " not moved: " + refused.reason());
        }
        if (seated > 0) {
            throw new IllegalStateException("ship " + ship.value() + " not moved: " + seated + " player(s) aboard are"
                    + " seated; stand up first, a seat is not carried");
        }
        SpaceRelocationPlanner.Accepted accepted = (SpaceRelocationPlanner.Accepted) result;
        long chunks = chunkCount(accepted.box());
        if (chunks > MAX_TICKETS) {
            throw new IllegalStateException("ship " + ship.value() + " not moved: her hull covers " + chunks
                    + " chunks in " + destinationKey + ", more than the " + MAX_TICKETS + " this command holds loaded");
        }
        List<ChunkPos> tickets = chunksOf(accepted.box());
        int leftBehind = entitiesLeftBehind(source, frame, extent);

        List<Rider> riders = new ArrayList<>();
        for (ShipCrewCarrier.Aboard rider : aboard) {
            riders.add(new Rider(rider.player().getUUID(), rider.player().getGameProfile().getName(), rider.local()));
        }
        for (ChunkPos pos : tickets) { destination.getChunkSource().addRegionTicket(TICKET, pos, 1, pos); }
        ShipHandle fenced;
        try {
            aboard.forEach(rider -> ShipCrewCarrier.release(rider.player()));
            fenced = ships.beginDeveloperRelocation(handle, new Motion(accepted.target(), WorldVector.ZERO,
                    WorldVector.ZERO));
        } catch (RuntimeException refused) {
            for (ChunkPos pos : tickets) { destination.getChunkSource().removeRegionTicket(TICKET, pos, 1, pos); }
            throw new IllegalStateException("ship " + ship.value() + " not moved: " + refused.getMessage());
        }
        planner.accept(accepted);
        pending = new Pending(ship, fenced, frame, List.copyOf(riders), tickets, destination, destinationKey);
        WorldPoint at = accepted.target().worldAnchor();
        lastOutcome = "ship " + ship.value() + " on her way to " + destinationKey;
        LOGGER.info("sending ship={} from={} to={} anchor={} riders={} leftBehind={}", ship.value(),
                frame.dimension(), destinationKey, at, riders.size(), leftBehind);
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "sending ship %d from %s to %s at (%.1f, %.1f, %.1f), carrying %d"
                + " player(s)", ship.value(), frame.dimension(), destinationKey, at.x(), at.y(), at.z(),
                riders.size()));
        if (leftBehind > 0) {
            lines.add(leftBehind + " other entit" + (leftBehind == 1 ? "y" : "ies") + " aboard stay behind");
        }
        lines.add("players aboard are put back on her deck when she arrives; /voidcraftdev ship space status says"
                + " how it went");
        return lines;
    }

    /** @return the running server, for other developer tooling composed beside this one ({@code shield show}) */
    public MinecraftServer server() {
        return server;
    }

    /** @return the ship adapter, for other developer tooling composed beside this one ({@code shield show}) */
    public VsShipAdapter ships() {
        return ships;
    }

    /** What the last move came to, or the one in flight. */
    public List<String> status() {
        if (pending != null) {
            return List.of("ship " + pending.ship.value() + " on her way to " + pending.destinationKey + " for "
                    + pending.ticks + " ticks" + (pending.late ? " (late: she is resumed wherever she is)" : ""));
        }
        return List.of(lastOutcome);
    }

    /** Once a server tick, after the tick's simulation. */
    public void tick() {
        crew.settle(server);
        Pending p = pending;
        if (p == null) { return; }
        p.ticks++;
        if (!p.late && p.ticks > ARRIVAL_TICKS) {
            p.late = true;
            LOGGER.warn("ship={} has not reached {} after {} ticks; she is resumed wherever the engine holds her",
                    p.ship.value(), p.destinationKey, ARRIVAL_TICKS);
        }
        Optional<ShipFrame> settled;
        try {
            settled = ships.settleDeveloperRelocation(p.fenced, p.destinationKey, p.late);
        } catch (IllegalStateException lost) {
            finish(p, "ship " + p.ship.value() + " was lost on her way: " + lost.getMessage() + "; crew left where"
                    + " they are");
            return;
        }
        if (settled.isEmpty()) { return; }
        ShipFrame frame = settled.orElseThrow();
        if (!frame.dimension().equals(p.destinationKey)) {
            finish(p, "ship " + p.ship.value() + " did not reach " + p.destinationKey + "; she is ACTIVE again in "
                    + frame.dimension() + " and her crew are where they were");
            return;
        }
        if (p.destinationKey.equals(SpaceDimension.KEY) && p.source.dimension().equals(OVERWORLD)) {
            origins.put(p.ship, p.source.worldAnchor());
        } else if (p.destinationKey.equals(OVERWORLD)) {
            origins.remove(p.ship);
        }
        int placed = 0;
        List<String> missing = new ArrayList<>();
        for (Rider rider : p.riders) {
            ServerPlayer player = server.getPlayerList().getPlayer(rider.player());
            if (player == null) { missing.add(rider.name()); continue; }
            crew.place(player, p.destination, frame, rider.local());
            player.resetFallDistance();
            placed++;
        }
        WorldPoint at = frame.worldAnchor();
        finish(p, String.format(Locale.ROOT, "ship %d arrived in %s at (%.1f, %.1f, %.1f) after %d ticks; %d"
                + " player(s) put back aboard%s", p.ship.value(), p.destinationKey, at.x(), at.y(), at.z(), p.ticks,
                placed, missing.isEmpty() ? "" : "; offline, left where they were: " + String.join(", ", missing)));
    }

    /** Releases what a server stopping holds; a ship still fenced is not resumed (no journal: documented). */
    public void shutdown() {
        Pending p = pending;
        if (p != null) {
            LOGGER.warn("server stopping with ship={} still on her way to {}; she is not recovered", p.ship.value(),
                    p.destinationKey);
            releaseTickets(p);
            pending = null;
        }
    }

    private void finish(Pending p, String outcome) {
        releaseTickets(p);
        pending = null;
        lastOutcome = outcome;
        LOGGER.info(outcome);
    }

    private static void releaseTickets(Pending p) {
        for (ChunkPos pos : p.tickets) { p.destination.getChunkSource().removeRegionTicket(TICKET, pos, 1, pos); }
    }

    static long chunkCount(SpaceRelocationPlanner.Box box) {
        long width = (((long) Math.floor(box.maxX())) >> 4) - (((long) Math.floor(box.minX())) >> 4) + 1;
        long depth = (((long) Math.floor(box.maxZ())) >> 4) - (((long) Math.floor(box.minZ())) >> 4) + 1;
        return width * depth;
    }

    private static List<ChunkPos> chunksOf(SpaceRelocationPlanner.Box box) {
        int minX = ((int) Math.floor(box.minX())) >> 4, maxX = ((int) Math.floor(box.maxX())) >> 4;
        int minZ = ((int) Math.floor(box.minZ())) >> 4, maxZ = ((int) Math.floor(box.maxZ())) >> 4;
        List<ChunkPos> chunks = new ArrayList<>();
        for (int cx = minX; cx <= maxX; cx++) {
            for (int cz = minZ; cz <= maxZ; cz++) { chunks.add(new ChunkPos(cx, cz)); }
        }
        return chunks;
    }

    private static int entitiesLeftBehind(ServerLevel level, ShipFrame frame, BlockRegion extent) {
        SpaceRelocationPlanner.Box box = SpaceRelocationPlanner.box(frame, extent);
        AABB world = new AABB(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ()).inflate(2);
        int count = 0;
        for (Entity entity : level.getEntities((Entity) null, world, e -> !(e instanceof ServerPlayer))) {
            ModelPoint local = frame.toModel(new WorldPoint(entity.getX(), entity.getY(), entity.getZ()));
            if (ShipCrewCarrier.inside(extent, local)) { count++; }
        }
        return count;
    }

    private Optional<ServerLevel> levelOf(DimensionKey dimension) {
        return Optional.ofNullable(server.getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path()))));
    }
}
