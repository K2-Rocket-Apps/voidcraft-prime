package dev.voidcraft.adapter.fabric.client.scenario;

import dev.voidcraft.adapter.fabric.devcommand.DevUiSettings;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/** Keeps the client and server's placement interception setting in agreement. */
public final class DevSettingsNetworking {

    private DevSettingsNetworking() {
    }

    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(DevUiSettings.SYNC, (client, handler, buf, sender) -> {
            boolean enabled = buf.readBoolean();
            client.execute(() -> DevUiSettings.setClientPopupEnabled(enabled));
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
                client.execute(DevUiSettings::resetClient));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                client.execute(DevUiSettings::resetClient));
    }
}
