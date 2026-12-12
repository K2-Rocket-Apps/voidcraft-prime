package dev.voidcraft.bootstrap.presentation;

import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.domain.collision.DentPresenter;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.model.damage.DamageIntegrityEntry;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Issue #677 (D1): shows each player the dented and crushed cells of the ships near them as vanilla's block-crack
 * overlay, from {@link DentPresenter}'s bounded walk over the server's integrity. A client is told nothing it could
 * not see by standing there: only players within {@link #RANGE_METRES} of a cell's world position are sent it, and
 * the overlay is cosmetic (the client never decides integrity). A late joiner is sent the current dents at the next
 * refresh; nothing is replayed.
 */
public final class DentProjection {
    /** How far from a dented cell a player is told of it. */
    public static final double RANGE_METRES = 96;

    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final DentPresenter presenter;
    private final Map<ShipKey, ShipHandle> handles = new HashMap<>();
    private final BiPredicate<ShipKey, UUID> hidden;

    /**
     * @param server the server
     * @param ships the ship adapter
     * @param damage the authoritative integrity
     * @param hidden whether a ship is hidden from a player: a stealthed ship's dents are not sent to outsiders
     */
    public DentProjection(MinecraftServer server, VsShipAdapter ships, DamageState damage,
            BiPredicate<ShipKey, UUID> hidden) {
        this.server = Objects.requireNonNull(server, "server");
        this.hidden = Objects.requireNonNull(hidden, "hidden");
        this.ships = Objects.requireNonNull(ships, "ships");
        Objects.requireNonNull(damage, "damage");
        this.presenter = new DentPresenter(new DentPresenter.Source() {
            @Override
            public Set<ShipKey> ships() {
                return handles.keySet();
            }

            @Override
            public List<DamageIntegrityEntry> page(ShipKey ship, Optional<BlockCell> after, int limit) {
                return damage.snapshotIntegrityAfter(ship, after, limit).entries();
            }
        }, MechanicalMaterialCatalog::stagesOf);
    }

    /** One tick: at most {@link DentPresenter#CELLS_PER_TICK} overlays sent. */
    public void tick() {
        handles.clear();
        for (ShipHandle handle : ships.directory().activeShips()) {
            handles.put(handle.ship(), handle);
        }
        for (DentPresenter.Mark mark : presenter.tick(server.getTickCount())) {
            ShipHandle handle = handles.get(mark.ship());
            if (handle == null) {
                continue;
            }
            var frameResult = ships.state().frameOf(handle);
            if (!frameResult.isAvailable()) {
                continue;
            }
            ShipFrame frame = frameResult.orElseThrow();
            ServerLevel level = level(frame.dimension());
            if (level == null) {
                continue;
            }
            BlockCell cell = mark.cell();
            WorldPoint world = frame.toWorld(new ModelPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5));
            var packet = new ClientboundBlockDestructionPacket(breakerId(mark.ship(), cell),
                    new BlockPos(cell.x(), cell.y(), cell.z()), mark.progress());
            double range = RANGE_METRES * RANGE_METRES;
            for (ServerPlayer player : level.players()) {
                double dx = player.getX() - world.x();
                double dy = player.getY() - world.y();
                double dz = player.getZ() - world.z();
                if (dx * dx + dy * dy + dz * dz <= range && !hidden.test(mark.ship(), player.getUUID())) {
                    player.connection.send(packet);
                }
            }
        }
    }

    /** @return the presenter's counters, for {@code collision stats} */
    public String describe() {
        return presenter.describe();
    }

    /**
     * A negative id per cell, so an overlay never replaces a player's own mining crack (entity ids are positive). Two
     * cells that share an id replace each other's overlay, which is cosmetic.
     */
    static int breakerId(ShipKey ship, BlockCell cell) {
        long h = ship.value() * 0x9E3779B97F4A7C15L;
        h ^= cell.x() * 0xC2B2AE3D27D4EB4FL;
        h ^= cell.y() * 0x165667B19E3779F9L;
        h ^= cell.z() * 0x27D4EB2F165667C5L;
        h ^= h >>> 29;
        return -1 - (int) (h & 0x3FFFFFFF);
    }

    private ServerLevel level(DimensionKey dimension) {
        for (ServerLevel candidate : server.getAllLevels()) {
            var location = candidate.dimension().location();
            if (dimension.namespace().equals(location.getNamespace())
                    && dimension.path().equals(location.getPath())) {
                return candidate;
            }
        }
        return null;
    }
}
