package dev.voidcraft.adapter.fabric.client.farhull;

import dev.voidcraft.adapter.fabric.farhull.FarHullNetworking;
import dev.voidcraft.adapter.vs.client.defense.VsShipHide;
import dev.voidcraft.adapter.vs.client.farhull.VsClientNearHulls;
import dev.voidcraft.client.farhull.FarHullBlockStore;
import dev.voidcraft.client.farhull.FarHullLevels;
import dev.voidcraft.client.farhull.FarHullOwnership;
import dev.voidcraft.client.farhull.FarHullOwnership.Owner;
import dev.voidcraft.client.farhull.FarHullPose;
import dev.voidcraft.client.farhull.FarHullStore;
import dev.voidcraft.client.farhull.ShipLodSettings;
import dev.voidcraft.contract.farhull.FarHullBlocksWire;
import dev.voidcraft.contract.farhull.FarHullWire;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.LongPredicate;
import java.util.function.LongToDoubleFunction;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #999's client side: listens for the server's far hulls, keeps them ({@link FarHullStore}), decides once a tick
 * who draws each ({@link FarHullOwnership}), asks for the shape levels she will be drawn at, and tells the server this
 * player's visual distance. Everything here runs on the client thread.
 *
 * <p>The store is emptied, and the server asked to start the stream afresh, whenever the level changes (a dimension
 * change, a respawn, a reconnect) or the setting does.
 */
public final class FarHullClient {
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/far-hull");
    private static final FarHullStore STORE = new FarHullStore();
    /** ADR-0187: the ships a break-in shows from the corridor, apart from {@link #STORE}, which the far pass draws. */
    private static final FarHullStore BREACH = new FarHullStore();
    /**
     * ADR-0182 Amendment 2: the outside blocks of the ships in {@link #BREACH}, by the same id and incarnation, and
     * dropped with them.
     */
    private static final FarHullBlockStore BLOCKS = new FarHullBlockStore();
    /** {@link #BLOCKS} as block states, made again only when a hull's version moves. */
    private static final Map<Long, BreachHullBlocks> RESOLVED = new HashMap<>();
    private static final FarHullOwnership OWNERS = new FarHullOwnership();
    private static final Set<Long> DRAWN_FAR = new HashSet<>();
    private static volatile Set<Long> drawnFarView = Set.of();
    private static ClientLevel level;
    private static int helloRange = -1;
    private static long malformed;
    private static long requestsSent;
    private static boolean registered;

    private FarHullClient() {
    }

    /** @return the client's seconds, the clock every far-hull time is on */
    public static double now() {
        return System.nanoTime() / 1e9;
    }

    /** @return the far hulls this client holds */
    static FarHullStore store() {
        return STORE;
    }

    /** @return the ships a break-in shows this client from the corridor ({@link BreachHulls}) */
    static FarHullStore breachStore() {
        return BREACH;
    }

    /** Takes a break-in's motions, whatever the far-hull setting: these are no distant ships. */
    static void takeBreach(FarHullWire.Motion motion, double now) {
        BREACH.accept(motion, now);
    }

    /** Gives a piece to the store whose hull it is a level of; the two never hold the same incarnation and revision. */
    static void takePiece(FarHullWire.Piece piece) {
        boolean breach = BREACH.hull(piece.id()).filter(h -> h.incarnation() == piece.incarnation()
                && h.revision() == piece.revision()).isPresent();
        if (breach) {
            BREACH.accept(piece);
        } else {
            STORE.accept(piece);
        }
    }

    /**
     * Takes a piece of a break-in hull's blocks, only while the break-in store holds her at the same incarnation:
     * anything else is of a ship this client is not shown, or of one of her that is gone.
     */
    static void takeBlocks(FarHullBlocksWire.Piece piece) {
        if (BREACH.hull(piece.id()).filter(h -> h.incarnation() == piece.incarnation()).isPresent()) {
            BLOCKS.accept(piece);
        }
    }

    /** Lets go of every hull's blocks the break-in store no longer holds at their incarnation. */
    static void retainBlocks() {
        BLOCKS.retain(id -> BREACH.hull(id).map(h -> OptionalInt.of(h.incarnation())).orElse(OptionalInt.empty()));
        RESOLVED.keySet().retainAll(BLOCKS.ids());
    }

    /**
     * ADR-0182 Amendment 2, for the picture: one ship a break-in shows this client, as the game's own block states,
     * keyed by engine id as {@link BreachHulls} is. Draw her far hull until {@link BreachHullBlocks#complete()}.
     *
     * @param id her engine id
     * @return her blocks as far as they have come, or empty when none have (an older server, a ship over the caps,
     *     a ship in a stealth field, or not yet)
     */
    public static Optional<BreachHullBlocks> breachBlocks(long id) {
        Optional<FarHullBlockStore.Shown> shown = BLOCKS.shown(id);
        if (shown.isEmpty()) {
            RESOLVED.remove(id);
            return Optional.empty();
        }
        BreachHullBlocks held = RESOLVED.get(id);
        if (held == null || held.version() != shown.get().version()) {
            held = BreachHullBlocks.of(shown.get());
            RESOLVED.put(id, held);
        }
        return Optional.of(held);
    }

    /** @return who draws a hull, as decided this tick */
    static Owner owner(long id) {
        return OWNERS.last(id);
    }

    /** Registers the receivers and the tick; once, at client start. */
    public static synchronized void registerAll() {
        if (registered) {
            return;
        }
        registered = true;
        ShipLodSettingsStore.load(FabricLoader.getInstance().getConfigDir());
        // A far hull the far pass draws in a warp keeps the engine's partial copy of her away too (FarHullWarps).
        VsShipHide.installDrawnFar(id -> drawnFarView.contains(id) || FarHullWarp.warps().hidesEngineCopy(id));
        ClientPlayNetworking.registerGlobalReceiver(FarHullNetworking.MOTION, (client, handler, buf, sender) -> {
            FarHullWire.Motion motion;
            try {
                motion = FarHullWire.decodeMotion(buf.readByteArray(FarHullWire.MOTION_BYTES));
            } catch (RuntimeException bad) {
                malformed++;
                LOG.debug("dropped a malformed far hull motion: {}", bad.getMessage());
                return;
            }
            client.execute(() -> {
                if (helloRange > 0) {
                    STORE.accept(motion, now()).forEach(OWNERS::forget);
                }
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(FarHullNetworking.SHAPE, (client, handler, buf, sender) -> {
            FarHullWire.Piece piece;
            try {
                piece = FarHullWire.decodePiece(buf.readByteArray(FarHullWire.SHAPE_BYTES));
            } catch (RuntimeException bad) {
                malformed++;
                LOG.debug("dropped a malformed far hull piece: {}", bad.getMessage());
                return;
            }
            client.execute(() -> takePiece(piece));
        });
        ClientPlayNetworking.registerGlobalReceiver(FarHullNetworking.BREACH, (client, handler, buf, sender) -> {
            FarHullWire.Motion motion;
            try {
                motion = FarHullWire.decodeMotion(buf.readByteArray(FarHullWire.MOTION_BYTES));
            } catch (RuntimeException bad) {
                malformed++;
                LOG.debug("dropped a malformed break-in far hull motion: {}", bad.getMessage());
                return;
            }
            client.execute(() -> takeBreach(motion, now()));
        });
        ClientPlayNetworking.registerGlobalReceiver(FarHullNetworking.BLOCKS, (client, handler, buf, sender) -> {
            FarHullBlocksWire.Piece piece;
            try {
                piece = FarHullBlocksWire.decodePiece(buf.readByteArray(FarHullBlocksWire.MESSAGE_BYTES));
                if (buf.isReadable()) {
                    throw new IllegalArgumentException("trailing bytes");
                }
            } catch (RuntimeException bad) {
                malformed++;
                LOG.debug("dropped a malformed break-in hull's blocks piece: {}", bad.getMessage());
                return;
            }
            client.execute(() -> takeBlocks(piece));
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(FarHullClient::reset));
        ClientTickEvents.END_CLIENT_TICK.register(FarHullClient::tick);
        FarHullPass.register();
    }

    /** Forgets everything; the server is asked to start again at the next tick that can. */
    static void reset() {
        STORE.clear();
        BREACH.clear();
        BLOCKS.clear();
        RESOLVED.clear();
        OWNERS.clear();
        DRAWN_FAR.clear();
        drawnFarView = Set.of();
        helloRange = -1;
        FarHullWarp.warps().clear();
        FarHullPass.forgetMeshes();
    }

    private static void tick(Minecraft client) {
        if (client.level != level) {
            reset();
            level = client.level;
        }
        if (level == null || client.player == null) {
            return;
        }
        // A break-in's hulls go whatever the setting, and are let go when the server stops telling them.
        BREACH.expire(now());
        retainBlocks();
        ShipLodSettings settings = ShipLodSettingsStore.get();
        int range = settings.metres();
        if (range != helloRange && ClientPlayNetworking.canSend(FarHullNetworking.HELLO)) {
            if (helloRange > 0 || range == 0) {
                STORE.clear();
                OWNERS.clear();
            }
            send(FarHullNetworking.HELLO, FarHullWire.encodeHello(range));
            helloRange = range;
        }
        if (helloRange <= 0) {
            FarHullWarp.warps().clear(); // the setting is off: nothing is held
            if (!DRAWN_FAR.isEmpty()) {
                DRAWN_FAR.clear();
                drawnFarView = Set.of();
                VsShipHide.refresh();
            }
            return;
        }
        long nanos = System.nanoTime();
        double now = nanos / 1e9;
        STORE.expire(now).forEach(OWNERS::forget);
        // A far hull in a warp: who draws her (the engine, given her motion once it holds her whole), what has ended.
        FarHullWarps warps = FarHullWarp.warps();
        boolean handedBack = warps.tick(nanos);
        ClientLevel here = level;
        // Her far copy at rest stands aside while a warp motion draws her (the engine's or the far pass's), and while
        // her arrival is awaited.
        Set<Long> far = decide(OWNERS, STORE.hulls(), id -> VsClientNearHulls.loaded(here, id),
                id -> VsClientNearHulls.coverage(here, id),
                id -> dev.voidcraft.adapter.vs.client.warp.VsWarpRenderMotion.moving(id)
                        || warps.keepsFarCopyAway(id, nanos), FarHullPass.drawing(), now);
        for (long id : DRAWN_FAR) {
            if (!far.contains(id)) {
                handedBack = true;
            }
        }
        if (!far.equals(DRAWN_FAR)) {
            DRAWN_FAR.clear();
            DRAWN_FAR.addAll(far);
            drawnFarView = Set.copyOf(far);
        }
        if (handedBack) {
            // The engine's ship lists stay empty until its next frustum update: ask for one so she is drawn at once.
            VsShipHide.refresh();
        }
        if (ClientPlayNetworking.canSend(FarHullNetworking.REQUEST)) {
            Vec3 eye = client.gameRenderer.getMainCamera().getPosition();
            double pixels = FarHullLevels.pixelsPerRadian(Math.toRadians(client.options.fov().get()),
                    client.getWindow().getHeight());
            List<FarHullWire.Request> requests = STORE.requests(now, hull -> wanted(hull, eye, pixels, now));
            if (!requests.isEmpty()) {
                send(FarHullNetworking.REQUEST, FarHullWire.encodeRequest(requests));
                requestsSent += requests.size();
            }
        }
    }

    /**
     * Decides who draws each hull this tick.
     *
     * @param owners the decisions, kept for the hand-over's hold
     * @param hulls every far hull held
     * @param loaded whether the engine holds a ship (by engine id) on this client
     * @param coverage the share of her chunk columns this client has, asked only of a loaded ship
     * @param warping whether a ship's warp render motion is running (by engine id): the motion draws her, or hides her
     * @param passDraws whether the far pass draws this frame (not under a shader pack, not after a failure)
     * @param now the client's seconds
     * @return the ships the far pass draws whose engine copy it stands in for, so the engine's must be hidden
     */
    static Set<Long> decide(FarHullOwnership owners, Collection<FarHullStore.Hull> hulls, LongPredicate loaded,
            LongToDoubleFunction coverage, LongPredicate warping, boolean passDraws, double now) {
        Set<Long> far = new HashSet<>();
        for (FarHullStore.Hull hull : hulls) {
            boolean near = loaded.test(hull.id());
            double share = near ? coverage.applyAsDouble(hull.id()) : 0;
            // The far pass stands in for the engine's copy only while it draws: under a shader pack or after a
            // failure it draws nothing, and hiding the engine's partial copy then left her drawn by nobody.
            // Nor while her warp motion runs: it holds her where she was after her jump, or hides her, and a far
            // copy at her last pose would be drawn beside it.
            boolean drawable = passDraws && hull.ready(now) && !warping.test(hull.id());
            Owner owner = owners.decide(hull.id(), near, share, drawable, now);
            if (owner == Owner.FAR && near) {
                far.add(hull.id());
            }
        }
        return far;
    }

    /** The level she would be drawn at from the main camera, from her expected cell sizes. */
    private static int wanted(FarHullStore.Hull hull, Vec3 eye, double pixels, double now) {
        FarHullPose pose = hull.motion().at(now);
        double distance = Math.sqrt(square(pose.worldAnchor().x() - eye.x) + square(pose.worldAnchor().y() - eye.y)
                + square(pose.worldAnchor().z() - eye.z));
        int level = FarHullLevels.choose(FarHullLevels.expected(hull.radius()), distance, pixels, -1);
        return level < 0 ? 2 : level;
    }

    private static double square(double value) {
        return value * value;
    }

    private static void send(net.minecraft.resources.ResourceLocation channel, byte[] bytes) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer(bytes.length + 5));
        buf.writeByteArray(bytes);
        ClientPlayNetworking.send(channel, buf);
    }

    /** @return the graphics page's one line: whether far ships are drawn, and if not the one reason why */
    public static net.minecraft.network.chat.Component status() {
        String key = "screen.voidcraft.menu.graphics.ships.status.";
        Minecraft client = Minecraft.getInstance();
        if (!ShipLodSettingsStore.get().enabled()) {
            return net.minecraft.network.chat.Component.translatable(key + "off");
        }
        if (dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.effective().shaderFallback()) {
            return net.minecraft.network.chat.Component.translatable(key + "shader");
        }
        if (FarHullPass.failed()) {
            return net.minecraft.network.chat.Component.translatable(key + "failed");
        }
        if (client.level == null || client.getConnection() == null) {
            return net.minecraft.network.chat.Component.translatable(key + "world");
        }
        if (!ClientPlayNetworking.canSend(FarHullNetworking.HELLO)) {
            return net.minecraft.network.chat.Component.translatable(key + "server");
        }
        int far = 0;
        for (FarHullStore.Hull hull : STORE.hulls()) {
            if (OWNERS.last(hull.id()) == Owner.FAR) {
                far++;
            }
        }
        return net.minecraft.network.chat.Component.translatable(key + "on", STORE.hulls().size(), far);
    }

    /** @return {@code /voidcraftfar}'s lines: the setting, the store, and each hull with her owner, level and age */
    public static List<String> describe() {
        List<String> lines = new ArrayList<>();
        double now = now();
        lines.add("far hulls #999: setting=" + ShipLodSettingsStore.get().label() + " told=" + (helloRange < 0
                ? "not yet" : helloRange + "m") + " " + STORE.describe() + " requests=" + requestsSent + " malformed="
                + malformed + " drawnFar=" + DRAWN_FAR.size() + " breach=" + BREACH.hulls().size() + " blocks: "
                + BLOCKS.describe() + " "
                + FarHullPass.describe());
        for (FarHullStore.Hull hull : STORE.hulls()) {
            StringBuilder held = new StringBuilder();
            for (int l = 0; l < 3; l++) {
                held.append(hull.held(l) != null ? "L" + l : hull.drawable(l) != null ? "l" + l : "--").append(' ');
            }
            String where = "";
            if (hull.motion().known()) {
                FarHullPose pose = hull.motion().at(now);
                where = String.format(Locale.ROOT, " at (%.0f, %.0f, %.0f)", pose.worldAnchor().x(),
                        pose.worldAnchor().y(), pose.worldAnchor().z());
            }
            lines.add(String.format(Locale.ROOT, "  id=%d inc=%d rev=%d r=%.0fm %s drawn=L%d %s%dB age=%.1fs%s",
                    hull.id(), hull.incarnation(), hull.revision(), hull.radius(), OWNERS.last(hull.id()),
                    hull.drawnLevel(), held, hull.bytes(), hull.motion().age(now), where));
        }
        return lines;
    }
}
