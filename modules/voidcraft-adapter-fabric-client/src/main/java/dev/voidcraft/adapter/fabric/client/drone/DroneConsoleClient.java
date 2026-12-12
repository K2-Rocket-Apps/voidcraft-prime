package dev.voidcraft.adapter.fabric.client.drone;

import dev.voidcraft.adapter.fabric.drone.DroneConsoleAction;
import dev.voidcraft.adapter.fabric.drone.DroneConsoleNetwork;
import dev.voidcraft.adapter.fabric.drone.DroneConsoleSeat;
import dev.voidcraft.adapter.fabric.drone.DroneConsoleWire;
import dev.voidcraft.model.drone.DroneConsoleReport;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.FriendlyByteBuf;

/** Reports belong to a menu incarnation. A delayed packet cannot populate a different console. */
public final class DroneConsoleClient {
    private DroneConsoleClient() {}

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(DroneConsoleNetwork.VIEW, (client, handler, buf, sender) -> {
            int id = buf.readVarInt();
            Optional<DroneConsoleReport> report = buf.readOptional(DroneConsoleWire::read);
            String feedback = buf.readUtf(96);
            client.execute(() -> {
                if (client.player != null && client.player.containerMenu.containerId == id
                        && client.player.containerMenu instanceof DroneConsoleSeat menu) {
                    menu.drones().report = report;
                    menu.drones().feedback = feedback;
                    menu.drones().initialized = true;
                }
            });
        });
    }

    static void order(int menu, DroneConsoleReport report, DroneConsoleAction action, int slot, long argument) {
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeInt(menu);
        buf.writeLong(report.ship().value());
        buf.writeByte(action.ordinal());
        buf.writeByte(slot);
        buf.writeLong(argument);
        ClientPlayNetworking.send(DroneConsoleNetwork.ORDER, buf);
    }

    static void detail(int menu, DroneConsoleReport report, int slot) {
        if (!ClientPlayNetworking.canSend(DroneConsoleNetwork.DETAIL)) {
            return;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeInt(menu).writeLong(report.ship().value()).writeByte(slot);
        ClientPlayNetworking.send(DroneConsoleNetwork.DETAIL, buf);
    }
}
