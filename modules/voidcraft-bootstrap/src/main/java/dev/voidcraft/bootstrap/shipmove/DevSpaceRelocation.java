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
import java.util.List;
import java.util.Locale;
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
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #745's {@code /voidcraftdev ship space}: sends a ship, and every player aboard her, to {@code voidcraft:space}
 * for testing. The ship is fenced and moved by {@link VsShipAdapter#beginDeveloperRelocation}, the planet transfer's
 * qualified native route; once the engine holds her in space and she is ACTIVE again, each player is put back at the
 * point of her deck they stood on, by the planet transfer's own placement ({@link ShipCrewCarrier}).
 *
 * <p>A developer fixture, not a gameplay path: there is no journal, so a crash mid-move is not recovered, and the
 * destination is not cleared of space content. One relocation at a time. Server thread only.
 */
public final class DevSpaceRelocation {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/dev-relocation");
    private static final TicketType<ChunkPos> TICKET = TicketType.create(
            "voidcraft_dev_relocation", Comparator.comparingLong(ChunkPos::toLong));
    /** Destination chunks ticketed while she is on her way; a hull needing more is refused. */
    static final int MAX_TICKETS = 1_024;
    /** Ticks she has to reach space before she is resumed wherever the engine holds her. */
    static final int ARRIVAL_TICKS = 200;

    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final Predicate<ShipKey> refusedShips;
    private final SpaceRelocationPlanner planner = new SpaceRelocationPlanner();
    private final ShipCrewCarrier crew = new ShipCrewCarrier();
    private Pending pending;
    private String lastOutcome = "no ship has been sent to space this run";

    private record Rider(UUID player, String name, ModelPoint local) { }

    private static final class Pending {
        final ShipKey ship;
        final ShipHandle fenced;
        final ShipFrame target;
        final List<Rider> riders;
        final List<ChunkPos> tickets;
        final ServerLevel space;
        int ticks;
        boolean late;

        Pending(ShipKey ship, ShipHandle fenced, ShipFrame target, List<Rider> riders, List<ChunkPos> tickets,
                ServerLevel space) {
            this.ship = ship; this.fenced = fenced; this.target = target; this.riders = riders;
            this.tickets = tickets; this.space = space;
        }
    }

    /**
     * @param refusedShips ships that may not be sent, such as a match's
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
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(requested, "requested");
        if (pending != null) {
            throw new IllegalStateException("ship " + pending.ship.value() + " is still on her way to space; see"
                    + " /voidcraftdev ship space status");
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
        ServerLevel space = server.getLevel(SpaceDimension.LEVEL);
        if (space == null) { throw new IllegalStateException(SpaceDimension.KEY + " is not loaded"); }

        List<ShipCrewCarrier.Aboard> everyone = ShipCrewCarrier.aboard(source, frame, extent);
        List<ShipCrewCarrier.Aboard> aboard = everyone.stream().filter(a -> !a.player().isPassenger()).toList();
        long seated = everyone.size() - aboard.size();
        SpaceRelocationPlanner.Result result = planner.plan(frame, extent, SpaceDimension.KEY, requested,
                new SpaceRelocationPlanner.Band(space.getMinBuildHeight(), space.getMaxBuildHeight()),
                (x, z) -> space.getWorldBorder().isWithinBounds(x, z), aboard.size() + (int) seated);
        if (result instanceof SpaceRelocationPlanner.Refused refused) {
            throw new IllegalStateException("ship " + ship.value() + " not sent: " + refused.reason());
        }
        if (seated > 0) {
            throw new IllegalStateException("ship " + ship.value() + " not sent: " + seated + " player(s) aboard are"
                    + " seated; stand up first, a seat is not carried");
        }
        SpaceRelocationPlanner.Accepted accepted = (SpaceRelocationPlanner.Accepted) result;
        long chunks = chunkCount(accepted.box());
        if (chunks > MAX_TICKETS) {
            throw new IllegalStateException("ship " + ship.value() + " not sent: her hull covers " + chunks
                    + " chunks in space, more than the " + MAX_TICKETS + " this command holds loaded");
        }
        List<ChunkPos> tickets = chunksOf(accepted.box());
        int leftBehind = entitiesLeftBehind(source, frame, extent);

        List<Rider> riders = new ArrayList<>();
        for (ShipCrewCarrier.Aboard rider : aboard) {
            riders.add(new Rider(rider.player().getUUID(), rider.player().getGameProfile().getName(), rider.local()));
        }
        for (ChunkPos pos : tickets) { space.getChunkSource().addRegionTicket(TICKET, pos, 1, pos); }
        ShipHandle fenced;
        try {
            aboard.forEach(rider -> ShipCrewCarrier.release(rider.player()));
            fenced = ships.beginDeveloperRelocation(handle, new Motion(accepted.target(), WorldVector.ZERO,
                    WorldVector.ZERO));
        } catch (RuntimeException refused) {
            for (ChunkPos pos : tickets) { space.getChunkSource().removeRegionTicket(TICKET, pos, 1, pos); }
            throw new IllegalStateException("ship " + ship.value() + " not sent: " + refused.getMessage());
        }
        planner.accept(accepted);
        pending = new Pending(ship, fenced, accepted.target(), List.copyOf(riders), tickets, space);
        WorldPoint at = accepted.target().worldAnchor();
        lastOutcome = "ship " + ship.value() + " on her way to " + SpaceDimension.KEY;
        LOGGER.info("sending ship={} from={} to={} anchor={} riders={} leftBehind={}", ship.value(),
                frame.dimension(), SpaceDimension.KEY, at, riders.size(), leftBehind);
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "sending ship %d from %s to %s at (%.1f, %.1f, %.1f), carrying %d"
                + " player(s)", ship.value(), frame.dimension(), SpaceDimension.KEY, at.x(), at.y(), at.z(),
                riders.size()));
        if (leftBehind > 0) {
            lines.add(leftBehind + " other entit" + (leftBehind == 1 ? "y" : "ies") + " aboard stay behind");
        }
        lines.add("players aboard are put back on her deck when she arrives; /voidcraftdev ship space status says"
                + " how it went");
        return lines;
    }

    /** What the last send came to, or the one in flight. */
    public List<String> status() {
        if (pending != null) {
            return List.of("ship " + pending.ship.value() + " on her way to " + SpaceDimension.KEY + " for "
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
                    p.ship.value(), SpaceDimension.KEY, ARRIVAL_TICKS);
        }
        Optional<ShipFrame> settled;
        try {
            settled = ships.settleDeveloperRelocation(p.fenced, SpaceDimension.KEY, p.late);
        } catch (IllegalStateException lost) {
            finish(p, "ship " + p.ship.value() + " was lost on her way: " + lost.getMessage() + "; crew left where"
                    + " they are");
            return;
        }
        if (settled.isEmpty()) { return; }
        ShipFrame frame = settled.orElseThrow();
        if (!frame.dimension().equals(SpaceDimension.KEY)) {
            finish(p, "ship " + p.ship.value() + " did not reach " + SpaceDimension.KEY + "; she is ACTIVE again in "
                    + frame.dimension() + " and her crew are where they were");
            return;
        }
        int placed = 0;
        List<String> missing = new ArrayList<>();
        for (Rider rider : p.riders) {
            ServerPlayer player = server.getPlayerList().getPlayer(rider.player());
            if (player == null) { missing.add(rider.name()); continue; }
            crew.place(player, p.space, frame, rider.local());
            player.resetFallDistance();
            placed++;
        }
        WorldPoint at = frame.worldAnchor();
        finish(p, String.format(Locale.ROOT, "ship %d arrived in %s at (%.1f, %.1f, %.1f) after %d ticks; %d"
                + " player(s) put back aboard%s", p.ship.value(), SpaceDimension.KEY, at.x(), at.y(), at.z(), p.ticks,
                placed, missing.isEmpty() ? "" : "; offline, left where they were: " + String.join(", ", missing)));
    }

    /** Releases what a server stopping holds; a ship still fenced is not resumed (no journal: documented). */
    public void shutdown() {
        Pending p = pending;
        if (p != null) {
            LOGGER.warn("server stopping with ship={} still on her way to {}; she is not recovered", p.ship.value(),
                    SpaceDimension.KEY);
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
        for (ChunkPos pos : p.tickets) { p.space.getChunkSource().removeRegionTicket(TICKET, pos, 1, pos); }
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
