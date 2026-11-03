package dev.voidcraft.adapter.fabric.client.defense;

import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
import dev.voidcraft.adapter.fabric.defense.HullFieldNetworking;
import dev.voidcraft.contract.hullfield.HullFieldWire;
import dev.voidcraft.model.hullfield.HullFieldReport;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.screens.MenuScreens;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The client half of the Defense Console (ADR-0148): the last report the server sent this player's seat. It decides
 * nothing: every charge, field and phase on the screen is the server's.
 */
public final class DefenseClient {

    /** The console screen does not know its ship's key; the report carries none, so it is given this stand-in. */
    static final ShipKey SEAT_SHIP = new ShipKey(Long.MAX_VALUE);

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/hull-field");
    private static final long WARN_GAP_NANOS = 10_000_000_000L;
    private static final AtomicLong LAST_WARNED = new AtomicLong(System.nanoTime() - WARN_GAP_NANOS);

    private static volatile Optional<HullFieldReport> report = Optional.empty();
    private static volatile long received;

    private DefenseClient() {
    }

    /** Registers the breach field's render layer, the screen and the report receiver; once. */
    public static void registerAll() {
        // The breach field's honeycomb is translucent: the stars and the room behind it show through.
        net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap.INSTANCE.putBlock(
                dev.voidcraft.adapter.fabric.defense.DefenseRegistrations.BREACH_FIELD_BLOCK,
                net.minecraft.client.renderer.RenderType.translucent());
        MenuScreens.register(BridgeRegistrations.defenseConsoleMenuType(), DefenseConsoleScreen::new);
        ClientPlayNetworking.registerGlobalReceiver(HullFieldNetworking.VIEW, (client, handler, buf, sender) -> {
            HullFieldReport decoded;
            try {
                decoded = HullFieldWire.decodeReport(buf.readByteArray(HullFieldWire.REPORT_BYTES), SEAT_SHIP);
            } catch (RuntimeException malformed) {
                long now = System.nanoTime();
                long last = LAST_WARNED.get();
                if (now - last >= WARN_GAP_NANOS && LAST_WARNED.compareAndSet(last, now)) {
                    LOG.warn("dropped a malformed defense view: {}", malformed.getMessage());
                }
                return;
            }
            client.execute(() -> {
                report = Optional.of(decoded);
                received++;
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(DefenseClient::reset));
    }

    /** @return the last report the server sent this seat, empty before the first */
    public static Optional<HullFieldReport> report() {
        return report;
    }

    /** @return how many reports have arrived */
    public static long received() {
        return received;
    }

    /** Forgets the last report: a console just opened must not show another ship's fields. */
    public static void reset() {
        report = Optional.empty();
        received = 0;
    }
}
