package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
import dev.voidcraft.adapter.fabric.transporter.TransporterNetworking;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.screens.MenuScreens;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The Transporter Operations console's screen and the view it draws (ADR-0152), on the client. */
public final class TransporterClient {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/transporter");
    private static final long WARN_GAP_NANOS = 10_000_000_000L;
    private static final AtomicLong LAST_WARNED = new AtomicLong(System.nanoTime() - WARN_GAP_NANOS);

    private static volatile Optional<TransporterConsoleView> view = Optional.empty();
    private static volatile long received;

    private TransporterClient() {
    }

    /** Registers the screen and the view receiver; once. */
    public static void registerAll() {
        MenuScreens.register(BridgeRegistrations.transporterConsoleMenuType(), TransporterConsoleScreen::new);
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
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(TransporterClient::reset));
    }

    /** @return the last view the server sent this seat, empty before the first */
    public static Optional<TransporterConsoleView> view() {
        return view;
    }

    /** @return how many views have arrived */
    public static long received() {
        return received;
    }

    /** Forgets the last view: a console just opened must not show another installation. */
    public static void reset() {
        view = Optional.empty();
        received = 0;
    }
}
