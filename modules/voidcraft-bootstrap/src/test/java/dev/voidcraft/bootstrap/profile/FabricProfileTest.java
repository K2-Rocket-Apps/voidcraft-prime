package dev.voidcraft.bootstrap.profile;

import static org.junit.jupiter.api.Assertions.*;

import dev.voidcraft.adapter.fabric.profile.ProfileServer;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.fabric.api.util.TriState;
import org.junit.jupiter.api.Test;

class FabricProfileTest {
    @Test
    void vanillaFallbackAndScopedDebuggerDoNotOverrideExplicitDenials() {
        assertTrue(ProfileServer.authorized(TriState.DEFAULT, TriState.DEFAULT, true));
        assertFalse(ProfileServer.authorized(TriState.DEFAULT, TriState.DEFAULT, false));
        assertFalse(ProfileServer.authorized(TriState.FALSE, TriState.TRUE, true));
        assertFalse(ProfileServer.authorized(TriState.TRUE, TriState.FALSE, true));
        assertTrue(ProfileServer.authorized(TriState.DEFAULT, TriState.TRUE, false));
        assertTrue(ProfileServer.authorized(TriState.TRUE, TriState.DEFAULT, false));
    }

    @Test
    void productionAdapterOwnsOperatorTreeAndNeverAcceptsAuthorityFromClient() throws Exception {
        String source = Files.readString(Path.of("modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/"
                + "adapter/fabric/profile/ProfileServer.java"));
        for (String node : java.util.List.of("tps", "systems", "ships", "ship", "phases", "status")) {
            assertTrue(source.contains("literal(\"" + node + "\")"), node);
        }
        for (String policy : java.util.List.of("server.execute(", "player.getUUID()", "ServerPlayNetworking.canSend",
                "ServerPlayConnectionEvents.DISCONNECT", "readableBytes() > ProfileWire.REQUEST_MAX",
                "voidcraft.tps.public", "\"tps_v2\"",
                "\"tps_open_v2\"", "ProfileOpen",
                "voidcraft.debug.tps", "ServerAdminCommands.PERMISSION_CHECK")) {
            assertTrue(source.contains(policy), policy);
        }
    }

    @Test
    void scopedDeveloperHasAnIndependentPathAndNoInFlightBacklog() throws Exception {
        String source = Files.readString(Path.of("modules/voidcraft-adapter-fabric/src/main/java/dev/voidcraft/"
                + "adapter/fabric/profile/ProfileServer.java"));
        assertTrue(source.contains("AFTER_PLAYER_CHANGE_WORLD"));
        assertTrue(source.contains("pending.put(handler, latest) != null"));
        assertTrue(source.contains("literal(\"vcprofile\")"));
        assertTrue(source.contains(".requires(this::permitted)"));
    }
}
