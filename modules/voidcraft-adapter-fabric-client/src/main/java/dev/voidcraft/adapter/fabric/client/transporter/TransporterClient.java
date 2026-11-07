package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
import dev.voidcraft.adapter.fabric.transporter.TransporterNetworking;
import dev.voidcraft.model.transporter.TransporterCameraReport;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import dev.voidcraft.model.transporter.TransporterProjectionView;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The Transporter Operations console's screen and the view it draws (ADR-0152), on the client. */
public final class TransporterClient {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/transporter");
    private static final long WARN_GAP_NANOS = 10_000_000_000L;
    private static final AtomicLong LAST_WARNED = new AtomicLong(System.nanoTime() - WARN_GAP_NANOS);

    private static volatile Optional<TransporterConsoleView> view = Optional.empty();
    private static volatile long received;
    /** How long a projection is drawn after the last one the server sent for its console. */
    private static final long PROJECTION_NANOS = 1_000_000_000L;
    /** Client thread only. */
    private static final Map<ProjectionKey, Told> PROJECTIONS = new HashMap<>();
    private static TransporterCameraReport lastCamera;
    private static long lastCameraNanos;

    private TransporterClient() {
    }

    /** Registers the screen and the view receiver; once. */
    public static void registerAll() {
        MenuScreens.register(BridgeRegistrations.transporterConsoleMenuType(), TransporterConsoleScreen::new);
        // Plan section 14.4: the passenger's dissolve shader, guarded so a refusal only falls back to the fade.
        DissolveShaders.register();
        // Plan section 6.4, Amendment 20: the Physical hologram's sprite-wrapping shader, guarded the same way.
        dev.voidcraft.adapter.fabric.client.bridge.PhysicalShaders.register();
        // Amendment 17: the core's column and coil, the pad's petals, the emitter's vanes and the buffer's motes.
        TransporterEquipmentRenderer.registerAll();
        // Amendment 18: the inhibitor's ripple on the walls of the room the server says holds this player.
        InhibitorRippleClient.registerAll();
        // ADR-0154 D3: hostile contacts' appearance shells for the console's hologram.
        HullAppearanceClient.registerAll();
        // The brig field's honeycomb is translucent: the prisoner shows through the cage (plan section 5.12).
        net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap.INSTANCE.putBlock(
                dev.voidcraft.adapter.fabric.transporter.TransporterRegistrations.BRIG_FIELD_BLOCK,
                net.minecraft.client.renderer.RenderType.translucent());
        ClientPlayNetworking.registerGlobalReceiver(TransporterNetworking.VIEW, (client, handler, buf, sender) -> {
            TransporterConsoleView decoded;
            try {
                decoded = TransporterConsoleView.decode(buf.readByteArray(TransporterConsoleView.MAX_BYTES));
            } catch (RuntimeException malformed) {
                long now = System.nanoTime();
                long last = LAST_WARNED.get();
                if (now - last >= WARN_GAP_NANOS && LAST_WARNED.compareAndSet(last, now)) {
                    LOG.warn("dropped a malformed transporter view: {}", malformed.getMessage());
                }
                return;
            }
            client.execute(() -> {
                view = Optional.of(decoded);
                received++;
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(TransporterNetworking.PROJECTION,
                (client, handler, buf, sender) -> {
                    TransporterProjectionView decoded;
                    try {
                        decoded = TransporterProjectionView.decode(
                                buf.readByteArray(TransporterProjectionView.MAX_BYTES));
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> {
                        if (PROJECTIONS.size() > 64) {
                            PROJECTIONS.clear();
                        }
                        PROJECTIONS.put(new ProjectionKey(decoded.consoleShip(), decoded.x(), decoded.y(),
                                decoded.z()), new Told(decoded, System.nanoTime()));
                    });
                });
        ClientPlayNetworking.registerGlobalReceiver(TransporterNetworking.WARNING, (client, handler, buf, sender) -> {
            int ticks = buf.readVarInt();
            client.execute(() -> TransporterWarningHud.warn(ticks));
        });
        TransporterWarningHud.registerAll();
        TransporterStatusClient.registerAll();
        // Plan section 9.4: the communicator's overlay, its status line from the server, and its recall key (unbound
        // until the player chooses a key, so it takes none from anything else).
        ClientPlayNetworking.registerGlobalReceiver(TransporterNetworking.COMMUNICATOR_STATUS,
                (client, handler, buf, sender) -> {
                    Optional<dev.voidcraft.adapter.fabric.transporter.TransporterCommunicators.Status> told;
                    try {
                        told = TransporterNetworking.readStatus(buf);
                    } catch (RuntimeException malformed) {
                        return;
                    }
                    client.execute(() -> CommunicatorScreen.told(told));
                });
        dev.voidcraft.adapter.fabric.transporter.CommunicatorItem.installOverlay(hand -> {
            net.minecraft.client.Minecraft client = net.minecraft.client.Minecraft.getInstance();
            client.setScreen(new CommunicatorScreen());
        });
        net.minecraft.client.KeyMapping recallKey = net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper
                .registerKeyBinding(new net.minecraft.client.KeyMapping("key.voidcraft.communicator_recall",
                        com.mojang.blaze3d.platform.InputConstants.Type.KEYSYM,
                        org.lwjgl.glfw.GLFW.GLFW_KEY_UNKNOWN, "key.categories.voidcraft"));
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (recallKey.consumeClick()) {
                if (client.player != null && client.screen == null) {
                    client.player.connection.sendCommand("transporter communicator recall");
                }
            }
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            TransporterWarningHud.warn(0);
            CommunicatorScreen.reset();
            reset();
            PROJECTIONS.clear();
            dev.voidcraft.adapter.fabric.client.bridge.TransporterHologramCache.release();
            dev.voidcraft.adapter.fabric.client.bridge.TransporterHologramCache.releasePhysical();
            HullAppearanceClient.reset();
            dev.voidcraft.adapter.fabric.client.bridge.TransporterProjectionRenderer.release();
        }));
        dev.voidcraft.adapter.fabric.client.bridge.TransporterProjectionRenderer.registerAll();
    }

    /** @return the last view the server sent this seat, empty before the first */
    public static Optional<TransporterConsoleView> view() {
        return view;
    }

    /** @return how many views have arrived */
    public static long received() {
        return received;
    }

    /**
     * @param consoleShip the console's ship
     * @param pos the console's cell
     * @return what the server last told this client to draw over that console, while it is fresh
     */
    public static Optional<TransporterProjectionView> projectionAt(long consoleShip, BlockPos pos) {
        Told told = PROJECTIONS.get(new ProjectionKey(consoleShip, pos.getX(), pos.getY(), pos.getZ()));
        if (told == null || System.nanoTime() - told.nanos() > PROJECTION_NANOS) {
            return Optional.empty();
        }
        return Optional.of(told.view());
    }

    /**
     * Tells the server the operator's camera, when it changed and at most ten times a second.
     *
     * @param report the camera now
     */
    public static void reportCamera(TransporterCameraReport report) {
        long now = System.nanoTime();
        if (report.equals(lastCamera) || now - lastCameraNanos < 100_000_000L
                || !ClientPlayNetworking.canSend(TransporterNetworking.CAMERA)) {
            return;
        }
        lastCamera = report;
        lastCameraNanos = now;
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(report.encode());
        ClientPlayNetworking.send(TransporterNetworking.CAMERA, buf);
    }

    private record ProjectionKey(long ship, int x, int y, int z) {
    }

    private record Told(TransporterProjectionView view, long nanos) {
    }

    /** Forgets the last view: a console just opened must not show another installation. */
    public static void reset() {
        view = Optional.empty();
        received = 0;
    }
}
