package dev.voidcraft.adapter.fabric.client;

import dev.voidcraft.adapter.fabric.login.LoginVersionNetworking;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.client.networking.v1.ClientLoginNetworking;

/** Replies to the server's login-only version query. */
public final class LoginVersionClientNetworking {
    private LoginVersionClientNetworking() {}

    public static void register() {
        ClientLoginNetworking.registerGlobalReceiver(LoginVersionNetworking.CHANNEL,
                (client, handler, buffer, listener) -> {
                    try {
                        LoginVersionNetworking.read(buffer);
                        return CompletableFuture.completedFuture(
                                LoginVersionNetworking.packet(LoginVersionNetworking.current()));
                    } catch (RuntimeException invalid) {
                        return CompletableFuture.completedFuture(null);
                    }
                });
    }
}
