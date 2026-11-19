package dev.voidcraft.adapter.fabric.login;

import dev.voidcraft.adapter.fabric.VoidcraftBuildIdentity;
import dev.voidcraft.contract.login.LoginVersion;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerLoginConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerLoginNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;

/** Checks wire compatibility before a connection may enter the game. */
public final class LoginVersionNetworking {
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "login_version");
    public static final String DOWNLOAD = "https://dev.voidcraft-prime.com/download";
    private static final LoginQueryGuards<ServerLoginPacketListenerImpl> GUARDS = new LoginQueryGuards<>();

    private LoginVersionNetworking() {}

    public static LoginVersion current() {
        return new LoginVersion(LoginVersion.CURRENT_PROTOCOL, VoidcraftBuildIdentity.current());
    }

    public static FriendlyByteBuf packet(LoginVersion version) {
        FriendlyByteBuf buffer = PacketByteBufs.create();
        buffer.writeByteArray(version.encode());
        return buffer;
    }

    public static LoginVersion read(FriendlyByteBuf buffer) {
        LoginVersion version = LoginVersion.decode(buffer.readByteArray(8 + LoginVersion.MAX_BUILD_BYTES));
        if (buffer.isReadable()) {
            throw new IllegalArgumentException("Trailing login version data");
        }
        return version;
    }

    static Component mismatchMessage(LoginVersion serverVersion, LoginVersion clientVersion) {
        String client = clientVersion == null ? "unknown" :
                clientVersion.protocol() + " (" + clientVersion.build() + ")";
        String required = serverVersion.protocol() + " (" + serverVersion.build() + ")";
        boolean serverOlder = clientVersion != null && clientVersion.protocol() > serverVersion.protocol();
        String key = serverOlder ? "voidcraft.login.server_older" : "voidcraft.login.version_mismatch";
        String fallback = serverOlder
                ? "Voidcraft version mismatch. Server: %s; client: %s. The server needs updating. Downloads: %s"
                : "Voidcraft version mismatch. Server: %s; client: %s. Update your client: %s";
        return Component.translatableWithFallback(key, fallback, required, client, DOWNLOAD);
    }

    public static void register() {
        ServerLoginConnectionEvents.QUERY_START.register((handler, server, sender, synchronizer) -> {
            synchronizer.waitFor(GUARDS.begin(handler));
            sender.sendPacket(CHANNEL, packet(current()));
        });
        ServerLoginConnectionEvents.DISCONNECT.register((handler, server) -> GUARDS.cancel(handler));
        ServerLoginNetworking.registerGlobalReceiver(CHANNEL,
                (server, handler, understood, buffer, synchronizer, sender) -> {
                    LoginVersion serverVersion = current();
                    LoginVersion clientVersion;
                    try {
                        clientVersion = understood ? read(buffer) : null;
                    } catch (RuntimeException invalid) {
                        clientVersion = null;
                    }
                    LoginVersion response = clientVersion;
                    server.execute(() -> GUARDS.finish(handler, () -> {
                        if (response == null || !serverVersion.compatibleWith(response)) {
                            handler.disconnect(mismatchMessage(serverVersion, response));
                        }
                    }));
                });
    }
}
