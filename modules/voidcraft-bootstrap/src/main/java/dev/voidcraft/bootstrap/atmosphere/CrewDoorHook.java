package dev.voidcraft.bootstrap.atmosphere;

import dev.voidcraft.adapter.fabric.atmosphere.AtmosphereDoorBlock;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.domain.atmosphere.CrewDoorSystem;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Composition-root bridge from players to {@link CrewDoorSystem} (Issue #279, ADR-0049 D8).
 *
 * <p>What this owns is what needs a server: which players are online and which ship each is aboard
 * ({@link VsShipAdapter#shipCarrying}), where their feet are in that ship's own frame (the server's record of
 * their eye, through her live frame), which ship owns a door block a player used
 * ({@code ShipLocatorPort.shipOwningPlacedBlock}), and telling a player why a door did not open, on their
 * action bar. Every rule is the domain's.
 *
 * <p><b>When.</b> A right-click arrives between ticks, while the server works through its packets; it is
 * queued here, one per player, and served in the next simulation tick's P3, beside the station drain,
 * because the door intake it reaches is a P3 intake. Walk-ups are observed in the same place. Both run on
 * Voidcraft ticks, like every other door command: under ADR-0059's slow motion a door is as slow as the
 * ship it is in.
 *
 * <p><b>Cost.</b> One aboard lookup and one frame read per online player per tick, and one
 * {@link CrewDoorSystem#observe} per active ship, which for a ship nobody is aboard and nobody has just left
 * is one map lookup.
 */
public final class CrewDoorHook {

    /** Uses queued at once, across every player: a hand is one a tick per player, so this is ample. */
    static final int MAX_PENDING_USES = 256;

    private record PendingUse(ServerPlayer player, DimensionKey dimension, BlockCell placement, boolean sneaking) {
    }

    private final VsShipAdapter ships;
    private final CrewDoorSystem doors;
    private final Map<UUID, PendingUse> pending = new LinkedHashMap<>();
    private java.util.function.BiPredicate<UUID, ShipKey> doorsAllowed = (player, ship) -> true;

    /**
     * @param ships the Valkyrien Skies adapter, for the aboard lookup, frames and block ownership
     * @param doors the crew door rule
     */
    public CrewDoorHook(VsShipAdapter ships, CrewDoorSystem doors) {
        this.ships = Objects.requireNonNull(ships, "ships");
        this.doors = Objects.requireNonNull(doors, "doors");
    }

    /**
     * @param allowed false when an owned ship refuses this player its doors; unset, every door works as before
     */
    public void useOwnership(java.util.function.BiPredicate<UUID, ShipKey> allowed) {
        this.doorsAllowed = Objects.requireNonNull(allowed, "allowed");
    }

    /**
     * A player's hand on a door block, on the server thread between ticks: queued for the next P3. A second
     * one from the same player before then replaces the first.
     *
     * @param player who
     * @param level the level storing the block
     * @param pos where the level stores it
     * @param sneaking whether they asked for automatic
     */
    public void queueUse(ServerPlayer player, ServerLevel level, BlockPos pos, boolean sneaking) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(pos, "pos");
        if (pending.size() >= MAX_PENDING_USES && !pending.containsKey(player.getUUID())) {
            return;
        }
        ResourceLocation location = level.dimension().location();
        pending.put(player.getUUID(), new PendingUse(player,
                new DimensionKey(location.getNamespace(), location.getPath()),
                new BlockCell(pos.getX(), pos.getY(), pos.getZ()), sneaking));
    }

    /**
     * P3: serves the queued hands, then observes the crew aboard every active ship.
     *
     * @param server the server
     * @param tick the simulation tick
     */
    public void tick(MinecraftServer server, TickStamp tick) {
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(tick, "tick");
        if (!pending.isEmpty()) {
            List<PendingUse> uses = new ArrayList<>(pending.values());
            pending.clear();
            for (PendingUse use : uses) {
                serve(use, tick);
            }
        }
        Map<ShipKey, List<CrewDoorSystem.Crew>> aboard = new HashMap<>();
        Map<UUID, ServerPlayer> byId = new HashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.isSpectator() || player.isRemoved()) {
                continue;
            }
            Optional<ShipKey> ship = ships.shipCarrying(player);
            if (ship.isEmpty() || !doorsAllowed.test(player.getUUID(), ship.get())) {
                continue;
            }
            ShipResult<ShipHandle> handle = ships.directory().resolve(ship.get());
            if (!handle.isAvailable()) {
                continue;
            }
            feetOf(player, handle.orElseThrow()).ifPresent(feet -> {
                aboard.computeIfAbsent(ship.get(), key -> new ArrayList<>(2))
                        .add(new CrewDoorSystem.Crew(player.getUUID(), feet));
                byId.put(player.getUUID(), player);
            });
        }
        for (ShipHandle ship : ships.directory().activeShips()) {
            List<CrewDoorSystem.Crew> crew = aboard.getOrDefault(ship.ship(), List.of());
            for (CrewDoorSystem.Notice notice : doors.observe(ship, crew, tick)) {
                ServerPlayer player = byId.get(notice.player());
                if (player != null) {
                    tell(player, notice);
                }
            }
        }
    }

    private void serve(PendingUse use, TickStamp tick) {
        ServerPlayer player = use.player();
        if (player.isRemoved() || player.isSpectator()) {
            return;
        }
        Optional<ShipBlockSite> site = ships.locator().shipOwningPlacedBlock(use.dimension(), use.placement());
        if (site.isEmpty()) {
            tell(player, new CrewDoorSystem.Notice(player.getUUID(), CrewDoorSystem.NoticeKind.UNAVAILABLE, 0.0));
            return;
        }
        if (!doorsAllowed.test(player.getUUID(), site.orElseThrow().ship().ship())) {
            AtmosphereDoorBlock.tell(player, "voidcraft.door.not_permitted", "");
            return;
        }
        Optional<ModelPoint> feet = feetOf(player, site.orElseThrow().ship());
        CrewDoorSystem.Notice notice = feet.isEmpty()
                ? new CrewDoorSystem.Notice(player.getUUID(), CrewDoorSystem.NoticeKind.UNAVAILABLE, 0.0)
                : doors.use(site.orElseThrow().ship(), player.getUUID(), feet.orElseThrow(),
                        site.orElseThrow().cell(), use.sneaking(), tick);
        tell(player, notice);
    }

    /** Where a player's feet are in a ship's own frame: the server's record of their eye, through her frame. */
    private Optional<ModelPoint> feetOf(ServerPlayer player, ShipHandle ship) {
        ShipResult<ShipFrame> frame = ships.state().frameOf(ship);
        if (!frame.isAvailable()) {
            return Optional.empty();
        }
        ShipFrame live = frame.orElseThrow();
        ModelPoint eye = live.toModel(new WorldPoint(player.getX(), player.getEyeY(), player.getZ()));
        return Optional.of(new ModelPoint(eye.x(), eye.y() - player.getEyeHeight() / live.scale(), eye.z()));
    }

    private static void tell(ServerPlayer player, CrewDoorSystem.Notice notice) {
        AtmosphereDoorBlock.tell(player, translationKey(notice.kind()),
                String.format(Locale.ROOT, "%.0f", notice.kilopascals()));
    }

    /**
     * @param kind what a crew member is told
     * @return its line's translation key; the one argument every line may use is the notice's kPa
     */
    static String translationKey(CrewDoorSystem.NoticeKind kind) {
        return "voidcraft.door." + kind.name().toLowerCase(Locale.ROOT);
    }

    /**
     * Forgets a player who left.
     *
     * @param player the player
     */
    public void disconnect(ServerPlayer player) {
        pending.remove(player.getUUID());
    }
}
