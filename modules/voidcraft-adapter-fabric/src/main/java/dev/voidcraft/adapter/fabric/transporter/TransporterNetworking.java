package dev.voidcraft.adapter.fabric.transporter;

import dev.voidcraft.adapter.fabric.profile.ProfileCallbacks;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.TransporterConsoleMenu;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransporterCameraReport;
import dev.voidcraft.model.transporter.TransporterProjectionView;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends each player seated at a Transporter Operations console the view of its installation (ADR-0152) on
 * {@code voidcraft:transporter_view}: every 4 ticks while it changes, every 100 when it does not, and never to a player
 * whose open menu is not a transporter console.
 */
public final class TransporterNetworking {

    /** The console's view. */
    public static final ResourceLocation VIEW = new ResourceLocation("voidcraft", "transporter_view");

    /** A transport's authoritative moments, for its presentation (ADR-0152 Amendment 5). */
    public static final ResourceLocation CYCLE = new ResourceLocation("voidcraft", "transporter_cycle");

    /** The operator's hologram camera, client to server (ADR-0152 Amendment 6). */
    public static final ResourceLocation CAMERA = new ResourceLocation("voidcraft", "transporter_camera");

    /** What each observer near a held console draws over it (ADR-0152 Amendment 6). */
    public static final ResourceLocation PROJECTION = new ResourceLocation("voidcraft", "transporter_projection");

    /**
     * An involuntary transport's warning to its target (ADR-0156 D5): the ticks until the commit, or 0 when the warning
     * ends. Sent to the target alone, and carrying nothing about who beams them or from where.
     */
    public static final ResourceLocation WARNING = new ResourceLocation("voidcraft", "transporter_warning");

    /**
     * A ship's transporter status for her bridge seats at Tactical, the Captain's console and Engineering (plan
     * sections 12.3 and 13.5): her open windows, the window requests waiting on Tactical, her policy and her
     * installations' loads. Server to those seats only.
     */
    public static final ResourceLocation STATUS = new ResourceLocation("voidcraft", "transporter_status");

    /** How often the bridge seats' status is sent, ticks. */
    public static final int STATUS_EVERY_TICKS = 10;

    private static final Map<UUID, Long> STATUS_SENT = new ConcurrentHashMap<>();

    /**
     * The communicator overlay's status (plan section 9.4), server to the holder only: whether it is paired, the home
     * ship's key, range, free pads, a refusal's fault, the consents, the charges, and whether a recall is under way.
     */
    public static final ResourceLocation COMMUNICATOR_STATUS = new ResourceLocation("voidcraft",
            "communicator_status");

    /**
     * The transport inhibitor field over the room a player stands in (plan section 5.8, ADR-0152 Amendment 18), server
     * to that player only, when it changes: an {@code InhibitorMode} ordinal, or -1 for none. It names no room and no
     * inhibitor, only what the player's own eyes would see on the walls around them.
     */
    public static final ResourceLocation INHIBITOR_FIELD = new ResourceLocation("voidcraft", "inhibitor_field");

    /**
     * A hostile contact's appearance shell for the operator at a Transporter console (ADR-0154 D3), server to that
     * operator only: its encoded form in chunks of at most 16 KiB, one a tick to a player and at most
     * {@value #APPEARANCE_CHUNKS_PER_TICK} a tick across the server (ADR-0003's uplink budget), sent once per (ship,
     * revision, tier) and again only when one of those changes. An empty message tells the client to drop every shell
     * it holds: the operator is no longer entitled to one.
     */
    public static final ResourceLocation HULL_APPEARANCE = new ResourceLocation("voidcraft", "hull_appearance");

    /** The most appearance chunks the server sends in one tick. */
    public static final int APPEARANCE_CHUNKS_PER_TICK = 8;

    private static final Map<UUID, Appearance> APPEARANCE = new ConcurrentHashMap<>();
    private static int appearanceTick;
    private static int appearanceSent;

    /** One operator's shell: which one, and the chunks of it still to send. */
    private record Appearance(long target, long revision, boolean deep,
            java.util.ArrayDeque<dev.voidcraft.model.transporter.HullAppearanceShell.Chunk> pending) {
    }

    /** How far from a console its projection is sent, metres. */
    public static final double PROJECTION_METRES = 24.0;

    /** How often a seated player's view is refreshed. */
    public static final int VIEW_EVERY_TICKS = 4;
    /** How often an unchanged view is sent again anyway. */
    public static final int UNCHANGED_EVERY_TICKS = 100;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/transporter");
    private static final Map<UUID, Sent> SENT = new ConcurrentHashMap<>();
    private static final Map<UUID, Camera> CAMERAS = new ConcurrentHashMap<>();
    private static final Map<UUID, Long> PROJECTED = new ConcurrentHashMap<>();

    private TransporterNetworking() {
    }

    /** Registers the publisher; once. */
    public static void registerAll() {
        ProfileCallbacks.end(TickWork.TRANSPORTER, TransporterNetworking::publishViews);
        ProfileCallbacks.end(TickWork.TRANSPORTER, TransporterNetworking::publishStatus);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            SENT.remove(handler.getPlayer().getUUID());
            APPEARANCE.remove(handler.getPlayer().getUUID());
            CAMERAS.remove(handler.getPlayer().getUUID());
            PROJECTED.remove(handler.getPlayer().getUUID());
            STATUS_SENT.remove(handler.getPlayer().getUUID());
        });
        ServerPlayNetworking.registerGlobalReceiver(CAMERA, (server, player, handler, buf, sender) -> {
            TransporterCameraReport report;
            try {
                report = TransporterCameraReport.decode(buf.readByteArray(TransporterCameraReport.MAX_BYTES));
            } catch (RuntimeException malformed) {
                return;
            }
            server.execute(() -> {
                // Only the player at a transporter console moves its camera. The latest report is always kept, so the
                // last one before the operator lets go is never lost; it is used only when projections are published.
                if (player.containerMenu instanceof TransporterConsoleMenu) {
                    CAMERAS.put(player.getUUID(), new Camera(report, server.getTickCount()));
                }
            });
        });
    }

    /**
     * Tells an involuntary transport's target how long until the commit, or that the warning is over.
     *
     * @param player the target
     * @param ticks ticks until the commit, 0 to clear the banner
     */
    public static void sendWarning(ServerPlayer player, int ticks) {
        if (!ServerPlayNetworking.canSend(player, WARNING)) {
            return;
        }
        net.minecraft.network.FriendlyByteBuf buf = net.fabricmc.fabric.api.networking.v1.PacketByteBufs.create();
        buf.writeVarInt(Math.max(0, Math.min(Short.MAX_VALUE, ticks)));
        ServerPlayNetworking.send(player, WARNING, buf);
    }

    /** Queues the operator's shell when it is new to them: another ship, a rescan or another tier. */
    private static void queueAppearance(ServerPlayer player, TransporterConsoles.Source source, ShipKey ship,
            BlockCell console, long tick) {
        Optional<dev.voidcraft.model.transporter.HullAppearanceShell> shell;
        try {
            shell = source.appearance(ship, console, tick);
        } catch (RuntimeException failure) {
            LOG.warn("the appearance shell for {} could not be built: {}", player.getGameProfile().getName(),
                    failure.toString());
            return;
        }
        Appearance held = APPEARANCE.get(player.getUUID());
        if (shell.isEmpty()) {
            // Nothing the operator is entitled to now (the contact lost, the tier fallen, another target): what was
            // still queued is not sent, and the client is told once, by an empty message, to drop what it holds.
            if ((held == null || held.target() != 0) && ServerPlayNetworking.canSend(player, HULL_APPEARANCE)) {
                APPEARANCE.put(player.getUUID(), new Appearance(0, -1, false, new java.util.ArrayDeque<>()));
                FriendlyByteBuf buf = PacketByteBufs.create();
                buf.writeByteArray(new byte[0]);
                ServerPlayNetworking.send(player, HULL_APPEARANCE, buf);
            }
            return;
        }
        dev.voidcraft.model.transporter.HullAppearanceShell built = shell.get();
        if (held != null && held.target() == built.target() && held.revision() == built.revision()
                && held.deep() == built.deep()) {
            return;
        }
        try {
            APPEARANCE.put(player.getUUID(), new Appearance(built.target(), built.revision(), built.deep(),
                    new java.util.ArrayDeque<>(built.chunks())));
        } catch (IllegalArgumentException tooLarge) {
            LOG.warn("an appearance shell too large for the wire was not sent: {}", tooLarge.getMessage());
        }
    }

    /** Sends the operator one chunk of their shell, within the server's budget for the tick. */
    private static void pumpAppearance(ServerPlayer player, int tick) {
        Appearance held = APPEARANCE.get(player.getUUID());
        if (held == null || held.pending().isEmpty()) {
            return;
        }
        if (tick != appearanceTick) {
            appearanceTick = tick;
            appearanceSent = 0;
        }
        if (appearanceSent >= APPEARANCE_CHUNKS_PER_TICK || !ServerPlayNetworking.canSend(player, HULL_APPEARANCE)) {
            return;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(held.pending().poll().encode());
        ServerPlayNetworking.send(player, HULL_APPEARANCE, buf);
        appearanceSent++;
    }

    /**
     * Tells a player the field over the room they stand in.
     *
     * @param player the player
     * @param mode an {@code InhibitorMode} ordinal, or -1 for none
     */
    public static void sendInhibitorField(ServerPlayer player, int mode) {
        if (!ServerPlayNetworking.canSend(player, INHIBITOR_FIELD)) {
            return;
        }
        net.minecraft.network.FriendlyByteBuf buf = net.fabricmc.fabric.api.networking.v1.PacketByteBufs.create();
        buf.writeVarInt(mode);
        ServerPlayNetworking.send(player, INHIBITOR_FIELD, buf);
    }

    /**
     * Tells a holder what their communicator's overlay shows.
     *
     * @param player the holder
     * @param status its status, empty when the communicator in hand is not paired to them
     */
    public static void sendCommunicatorStatus(ServerPlayer player,
            java.util.Optional<TransporterCommunicators.Status> status) {
        if (!ServerPlayNetworking.canSend(player, COMMUNICATOR_STATUS)) {
            return;
        }
        net.minecraft.network.FriendlyByteBuf buf = net.fabricmc.fabric.api.networking.v1.PacketByteBufs.create();
        writeStatus(buf, status);
        ServerPlayNetworking.send(player, COMMUNICATOR_STATUS, buf);
    }

    /**
     * @param buf the buffer
     * @param status a status, or empty
     */
    public static void writeStatus(net.minecraft.network.FriendlyByteBuf buf,
            java.util.Optional<TransporterCommunicators.Status> status) {
        buf.writeBoolean(status.isPresent());
        if (status.isEmpty()) {
            return;
        }
        TransporterCommunicators.Status value = status.get();
        buf.writeLong(value.home());
        buf.writeVarInt(Math.max(-1, value.rangeMetres()) + 1);
        buf.writeVarInt(Math.max(0, Math.min(255, value.padsFree())));
        buf.writeVarInt(value.verdict().map(Enum::ordinal).orElse(-1) + 1);
        buf.writeBoolean(value.standingConsent());
        buf.writeBoolean(value.emergencyConsent());
        buf.writeVarInt(Math.max(0, Math.min(CommunicatorItem.CELL, value.charges())));
        buf.writeBoolean(value.recalling());
    }

    /**
     * @param buf a buffer from {@link #writeStatus}
     * @return the status, or empty
     * @throws IllegalArgumentException when the bytes are not a status
     */
    public static java.util.Optional<TransporterCommunicators.Status> readStatus(
            net.minecraft.network.FriendlyByteBuf buf) {
        if (!buf.readBoolean()) {
            return java.util.Optional.empty();
        }
        long home = buf.readLong();
        int range = buf.readVarInt() - 1;
        int pads = buf.readVarInt();
        int verdict = buf.readVarInt() - 1;
        dev.voidcraft.model.transporter.TransportFaultCode[] faults =
                dev.voidcraft.model.transporter.TransportFaultCode.values();
        if (verdict < -1 || verdict >= faults.length || range < -1 || pads > 255) {
            throw new IllegalArgumentException("not a communicator status");
        }
        boolean standing = buf.readBoolean();
        boolean emergency = buf.readBoolean();
        int charges = buf.readVarInt();
        if (charges > CommunicatorItem.CELL) {
            throw new IllegalArgumentException("not a communicator status");
        }
        return java.util.Optional.of(new TransporterCommunicators.Status(home, range, pads,
                verdict < 0 ? java.util.Optional.empty() : java.util.Optional.of(faults[verdict]), standing, emergency,
                charges, buf.readBoolean()));
    }

    /**
     * Sends a transport cycle event to every player in its dimension within reach of one of its anchors.
     *
     * @param server the server
     * @param dimension the anchors' dimension
     * @param anchors world points
     * @param radiusMetres how near a player must be
     * @param event the event; each player is sent only the ends of it near them
     */
    public static void sendCycle(MinecraftServer server, DimensionKey dimension, List<WorldPoint> anchors,
            double radiusMetres, dev.voidcraft.model.transporter.TransportCycleEvent event) {
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path())));
        if (level == null || anchors.isEmpty()) {
            return;
        }
        double reach = radiusMetres * radiusMetres;
        for (ServerPlayer player : level.players()) {
            boolean near = false;
            for (WorldPoint anchor : anchors) {
                if (player.distanceToSqr(anchor.x(), anchor.y(), anchor.z()) <= reach) {
                    near = true;
                    break;
                }
            }
            if (!near || !ServerPlayNetworking.canSend(player, CYCLE)) {
                continue;
            }
            var seen = event.seenFrom(point -> player.distanceToSqr(point.x(), point.y(), point.z()) <= reach);
            if (seen.isPresent()) {
                FriendlyByteBuf buf = PacketByteBufs.create();
                buf.writeByteArray(seen.get().encode());
                ServerPlayNetworking.send(player, CYCLE, buf);
            }
        }
    }

    /** Tactical, the Captain's console and Engineering are told their ship's transporter status. */
    private static void publishStatus(MinecraftServer server) {
        long tick = server.getTickCount();
        Optional<TransporterConsoles.Source> source = TransporterConsoles.source();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Optional<BridgeStationBlockEntity> console =
                    player.containerMenu instanceof dev.voidcraft.adapter.fabric.bridge.ConsoleMenu menu
                            ? menu.console() : Optional.empty();
            boolean seat = console.map(found -> {
                var role = found.role();
                return role.equals(dev.voidcraft.model.station.StationRoles.TACTICAL)
                        || role.equals(dev.voidcraft.model.station.StationRoles.CAPTAIN)
                        || role.equals(dev.voidcraft.model.station.StationRoles.ENGINEERING);
            }).orElse(false);
            if (!seat || source.isEmpty()) {
                STATUS_SENT.remove(player.getUUID());
                continue;
            }
            Long sent = STATUS_SENT.get(player.getUUID());
            if (sent != null && tick - sent < STATUS_EVERY_TICKS) {
                continue;
            }
            STATUS_SENT.put(player.getUUID(), tick);
            Optional<ShipKey> ship = console.orElseThrow().boundShip();
            if (ship.isEmpty() || !ServerPlayNetworking.canSend(player, STATUS)) {
                continue;
            }
            byte[] bytes;
            try {
                bytes = source.orElseThrow().shipStatus(ship.orElseThrow(),
                        dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge.simulationTick(tick).tick()).encode();
            } catch (RuntimeException failure) {
                LOG.warn("the transporter status for {} could not be built: {}", player.getGameProfile().getName(),
                        failure.toString());
                continue;
            }
            FriendlyByteBuf buf = PacketByteBufs.create();
            buf.writeByteArray(bytes);
            ServerPlayNetworking.send(player, STATUS, buf);
        }
    }

    private static void publishViews(MinecraftServer server) {
        long tick = server.getTickCount();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Optional<BridgeStationBlockEntity> console = player.containerMenu instanceof TransporterConsoleMenu menu
                    ? menu.console() : Optional.empty();
            if (console.isEmpty()) {
                SENT.remove(player.getUUID());
                PROJECTED.remove(player.getUUID());
                APPEARANCE.remove(player.getUUID());
                continue;
            }
            pumpAppearance(player, (int) tick);
            Sent sent = SENT.get(player.getUUID());
            if (sent != null && tick - sent.tick() < VIEW_EVERY_TICKS) {
                continue;
            }
            Optional<ShipKey> ship = console.orElseThrow().boundShip();
            Optional<TransporterConsoles.Source> source = TransporterConsoles.source();
            if (ship.isEmpty() || source.isEmpty()) {
                continue;
            }
            var pos = console.orElseThrow().getBlockPos();
            byte[] bytes;
            try {
                // The view is stamped in Voidcraft's simulation tick, the clock its windows and countdowns keep
                // (ADR-0059), not the server's, which runs ahead of it in slow motion.
                bytes = source.orElseThrow().view(ship.orElseThrow(), new BlockCell(pos.getX(), pos.getY(),
                        pos.getZ()), dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge.simulationTick(tick)
                                .tick()).encode();
            } catch (RuntimeException failure) {
                LOG.warn("the transporter view for {} could not be built: {}", player.getGameProfile().getName(),
                        failure.toString());
                SENT.put(player.getUUID(), new Sent(0, tick));
                continue;
            }
            queueAppearance(player, source.orElseThrow(), ship.orElseThrow(),
                    new BlockCell(pos.getX(), pos.getY(), pos.getZ()), tick);
            Long projected = PROJECTED.get(player.getUUID());
            if (projected == null || tick - projected >= VIEW_EVERY_TICKS) {
                PROJECTED.put(player.getUUID(), tick);
                publishProjection(player, ship.orElseThrow(), new BlockCell(pos.getX(), pos.getY(), pos.getZ()),
                        source.orElseThrow(), tick);
            }
            int hash = Arrays.hashCode(bytes);
            if (sent != null && sent.hash() == hash && tick - sent.tick() < UNCHANGED_EVERY_TICKS) {
                continue;
            }
            if (ServerPlayNetworking.canSend(player, VIEW)) {
                FriendlyByteBuf buf = PacketByteBufs.create();
                buf.writeByteArray(bytes);
                ServerPlayNetworking.send(player, VIEW, buf);
            }
            SENT.put(player.getUUID(), new Sent(hash, tick));
        }
    }

    /** The operator's picture, to every player near the console, each as entitled (plan section 6.7). */
    private static void publishProjection(ServerPlayer operator, ShipKey ship, BlockCell console,
            TransporterConsoles.Source source, long tick) {
        Camera camera = CAMERAS.get(operator.getUUID());
        Optional<TransporterProjectionView> full;
        Optional<TransporterConsoles.ConsolePlace> place;
        try {
            full = source.projection(ship, console, camera == null ? TransporterCameraReport.DEFAULT
                    : camera.report(), tick);
            place = source.consoleWorld(ship, console);
        } catch (RuntimeException failure) {
            LOG.warn("the transporter projection for {} could not be built: {}",
                    operator.getGameProfile().getName(), failure.toString());
            return;
        }
        if (full.isEmpty() || place.isEmpty()) {
            return;
        }
        DimensionKey dimension = place.orElseThrow().dimension();
        ServerLevel level = server(operator).getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path())));
        WorldPoint at = place.orElseThrow().at();
        double reach = PROJECTION_METRES * PROJECTION_METRES;
        // The operator must still be at the console, in its dimension: a menu survives a teleport.
        if (level == null || operator.level() != level
                || operator.distanceToSqr(at.x(), at.y(), at.z()) > reach) {
            return;
        }
        for (ServerPlayer observer : level.players()) {
            if (observer.distanceToSqr(at.x(), at.y(), at.z()) > reach
                    || !ServerPlayNetworking.canSend(observer, PROJECTION)) {
                continue;
            }
            TransporterProjectionView sent = observer == operator ? full.orElseThrow()
                    : source.forObserver(ship, observer.getUUID(), operator.getUUID(), full.orElseThrow());
            FriendlyByteBuf buf = PacketByteBufs.create();
            buf.writeByteArray(sent.encode());
            ServerPlayNetworking.send(observer, PROJECTION, buf);
        }
    }

    private static MinecraftServer server(ServerPlayer player) {
        return player.server;
    }

    private record Camera(TransporterCameraReport report, long tick) {
    }

    private record Sent(int hash, long tick) {
    }
}
