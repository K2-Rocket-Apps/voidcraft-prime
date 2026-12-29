package dev.voidcraft.adapter.fabric.client.power;

import dev.voidcraft.adapter.fabric.bridge.EngineeringConsoleMenu;
import dev.voidcraft.adapter.fabric.power.PowerPanelCodec;
import dev.voidcraft.adapter.fabric.power.PowerPanelNetwork;
import dev.voidcraft.adapter.fabric.power.PowerPanelOrder;
import dev.voidcraft.contract.power.PowerPanelReport;
import dev.voidcraft.model.space.BlockCell;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.Minecraft;
import net.minecraft.network.FriendlyByteBuf;

/**
 * The client's side of the Engineering power panel: the latest report for the open Engineering console, and the two
 * orders its keys send. It decides nothing; the server answers every order, and the next report shows the result.
 * An order is sent once, from a live report of the console the player still has open ({@link PowerPanelOrders}).
 */
public final class PowerPanelClient {
    /** A report older than this is stale: the seat may have lost its ship. */
    public static final long STALE_MILLIS = 1_500;

    private static final PowerPanelOrders ORDERS = new PowerPanelOrders();
    private static int menu = -1;
    private static PowerPanelReport report;
    private static long receivedMillis;

    private PowerPanelClient() {}

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(PowerPanelNetwork.VIEW, (client, handler, buf, sender) -> {
            var decoded = PowerPanelCodec.read(buf);
            client.execute(() -> decoded.ifPresent(PowerPanelClient::accept));
        });
    }

    private static void accept(PowerPanelCodec.Decoded decoded) {
        Minecraft client = Minecraft.getInstance();
        if (client.player != null && client.player.containerMenu instanceof EngineeringConsoleMenu open
                && open.containerId == decoded.menu()) {
            if (menu != decoded.menu() || report != null && !report.ship().equals(decoded.report().ship())) {
                ORDERS.clear();
            }
            menu = decoded.menu();
            report = decoded.report();
            receivedMillis = System.currentTimeMillis();
            ORDERS.answered(report);
        }
    }

    /**
     * @param open the Engineering console menu being drawn
     * @return the latest report for exactly that menu, empty before the first one arrives
     */
    public static Optional<PowerPanelReport> latest(EngineeringConsoleMenu open) {
        return open.containerId == menu ? Optional.ofNullable(report) : Optional.empty();
    }

    /**
     * @param open the Engineering console menu being drawn
     * @return whether there is no live report for it: none yet, older than {@link #STALE_MILLIS}, or the player's
     *     open menu is no longer this one
     */
    public static boolean stale(EngineeringConsoleMenu open) {
        Minecraft client = Minecraft.getInstance();
        boolean stillOpen = client.player != null && client.player.containerMenu == open;
        return !stillOpen || latest(open).isEmpty() || System.currentTimeMillis() - receivedMillis > STALE_MILLIS;
    }

    /**
     * @param number a breaker's number
     * @return whether an order for it is waiting for the report to answer it
     */
    public static boolean waiting(int number) {
        return ORDERS.waiting(number, System.currentTimeMillis());
    }

    /** @return whether the lock order is waiting for the report to answer it */
    public static boolean lockWaiting() {
        return ORDERS.lockWaiting(System.currentTimeMillis());
    }

    /**
     * Asks to throw one breaker, the opposite way to the report. Sends nothing from a stale report, for a breaker the
     * report no longer holds at that number and cell, or while an order for it waits for its answer.
     *
     * @param open the Engineering console menu
     * @param number the breaker's number from the report
     * @param cell its cell from the report
     * @return whether the order was sent
     */
    public static boolean throwBreaker(EngineeringConsoleMenu open, int number, BlockCell cell) {
        Optional<PowerPanelReport> shown = latest(open);
        return ORDERS.breaker(shown, stale(open), number, cell, System.currentTimeMillis())
                .map(breaker -> send(new PowerPanelOrder(open.containerId, shown.orElseThrow().ship().value(),
                        PowerPanelOrder.Action.SET_BREAKER, number, cell, !breaker.closed())))
                .orElse(false);
    }

    /**
     * Asks to turn the life support lock off until power returns. Sends nothing from a stale report, when the lock is
     * not on, or while the last order waits for its answer.
     *
     * @param open the Engineering console menu
     * @return whether the order was sent
     */
    public static boolean lockOff(EngineeringConsoleMenu open) {
        Optional<PowerPanelReport> shown = latest(open);
        if (!ORDERS.lock(shown, stale(open), System.currentTimeMillis())) {
            return false;
        }
        return send(new PowerPanelOrder(open.containerId, shown.orElseThrow().ship().value(),
                PowerPanelOrder.Action.LOCK_OFF, 0, PowerPanelOrder.NO_CELL, false));
    }

    private static boolean send(PowerPanelOrder order) {
        if (!ClientPlayNetworking.canSend(PowerPanelNetwork.ORDER)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        order.write(buf);
        ClientPlayNetworking.send(PowerPanelNetwork.ORDER, buf);
        return true;
    }
}
