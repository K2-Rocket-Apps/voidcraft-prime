package dev.voidcraft.adapter.fabric.client.assembly;

import dev.voidcraft.adapter.fabric.assembly.AssemblyMenu;
import dev.voidcraft.adapter.fabric.assembly.AssemblyNetwork;
import dev.voidcraft.adapter.fabric.assembly.AssemblyRegistrations;
import dev.voidcraft.model.assembly.AssemblySummary;
import dev.voidcraft.model.assembly.AssemblySummaryCodec;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.network.FriendlyByteBuf;

/** Client transport for the currently attended assembly menu. */
public final class AssemblyClient {
    private AssemblyClient() {}
    public static void register() {
        MenuScreens.register(AssemblyRegistrations.menuType, AssemblyScreen::new);
        ClientPlayNetworking.registerGlobalReceiver(AssemblyNetwork.SUMMARY, (client, handler, buf, sender) -> {
            final int id;
            final AssemblySummary summary;
            final String feedback;
            try {
                id = buf.readVarInt(); summary = AssemblySummaryCodec.decode(buf.readByteArray(16384));
                feedback = buf.readUtf(256);
            } catch (RuntimeException malformed) { return; }
            client.execute(() -> {
                if (client.player != null && client.player.containerMenu instanceof AssemblyMenu menu
                        && menu.containerId == id) menu.update(summary, feedback);
            });
        });
    }
    static void request(int id, int action, String name) {
        if (Minecraft.getInstance().getConnection() == null) return;
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeVarInt(id); buf.writeByte(action); buf.writeUtf(name, 64);
        ClientPlayNetworking.send(AssemblyNetwork.REQUEST, buf);
    }
}
