package dev.voidcraft.adapter.fabric.client.automation;

import dev.voidcraft.adapter.fabric.automation.AutomationNetworking;
import dev.voidcraft.adapter.fabric.bridge.BridgeRegistrations;
import dev.voidcraft.contract.automation.AutomationCodec;
import dev.voidcraft.contract.automation.AutomationConsoleView;
import dev.voidcraft.model.automation.AutomationEdit;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.network.FriendlyByteBuf;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The client half of the Automation Console (ADR-0147): the last view the server sent this player's seat, and the
 * edits it sends back. It decides nothing: every rule, state and refusal on the screen is the server's.
 */
public final class AutomationClient {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/automation");
    private static final long WARN_GAP_NANOS = 10_000_000_000L;
    private static final AtomicLong LAST_WARNED = new AtomicLong(System.nanoTime() - WARN_GAP_NANOS);

    private static volatile AutomationConsoleView view = AutomationConsoleView.EMPTY;
    private static volatile long received;

    private AutomationClient() {
    }

    /** Registers the screen and the view receiver; once. */
    public static void registerAll() {
        MenuScreens.register(BridgeRegistrations.automationConsoleMenuType(), AutomationConsoleScreen::new);
        ClientPlayNetworking.registerGlobalReceiver(AutomationNetworking.VIEW, (client, handler, buf, sender) -> {
            AutomationConsoleView decoded;
            try {
                decoded = AutomationCodec.decodeView(buf.readByteArray(AutomationCodec.MAX_VIEW_BYTES));
            } catch (RuntimeException malformed) {
                long now = System.nanoTime();
                long last = LAST_WARNED.get();
                if (now - last >= WARN_GAP_NANOS && LAST_WARNED.compareAndSet(last, now)) {
                    LOG.warn("dropped a malformed automation view: {}", malformed.getMessage());
                }
                return;
            }
            client.execute(() -> {
                view = decoded;
                received++;
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            view = AutomationConsoleView.EMPTY;
            received = 0;
        }));
    }

    /** @return the last view the server sent */
    public static AutomationConsoleView view() {
        return view;
    }

    /** @return how many views have arrived, so a screen can tell a new one from the one it drew */
    public static long received() {
        return received;
    }

    /** Forgets the last view: a console just opened should not show another ship's rules. */
    public static void reset() {
        view = AutomationConsoleView.EMPTY;
    }

    /**
     * Sends one edit, on the client thread.
     *
     * @param edit the edit
     * @return whether the server takes automation edits
     */
    public static boolean send(AutomationEdit edit) {
        if (!ClientPlayNetworking.canSend(AutomationNetworking.EDIT)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(AutomationCodec.encodeEdit(edit));
        ClientPlayNetworking.send(AutomationNetworking.EDIT, buf);
        return true;
    }
}
