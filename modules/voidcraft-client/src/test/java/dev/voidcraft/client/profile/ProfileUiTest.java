package dev.voidcraft.client.profile;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The client glue needs a running Minecraft client, so this checks what it is wired to. Its decisions are tested
 * where they live: {@link SubscriptionPlanTest}, {@link TickBoardTest} and {@link OverlaySettingsTest}.
 */
class ProfileUiTest {
    private static final Path ROOT = Path.of("modules/voidcraft-adapter-fabric-client/src/main/java/dev/"
            + "voidcraft/adapter/fabric/client");

    @Test
    void theHudIsRegisteredWithBothUnboundKeysItsCommandsAndTheVersionTwoChannels() throws Exception {
        assertTrue(Files.readString(ROOT.resolve("VoidcraftClientBootstrap.java")).contains("ProfileHud.register"));
        String hud = Files.readString(ROOT.resolve("profile/ProfileHud.java"));
        for (String feature : List.of("InputConstants.UNKNOWN.getValue()", "key(\"toggle\")", "key(\"edit\")",
                "ClientCommandRegistrationCallback", "\"vctps\"", "\"on\"", "\"off\"", "\"toggle\"", "\"edit\"",
                "\"status\"", "\"reset\"", "\"show\"", "\"hide\"", "\"details\"", "\"graph\"",
                "\"tps_v2\"", "\"tps_open_v2\"", "ProfileWire.encode", "ProfileWire.frame", "ProfileWire.open",
                "ClientPlayNetworking.canSend", "HudRenderCallback", "ClientPlayConnectionEvents.DISCONNECT",
                "hideGui", "renderDebug", "OverlaySettings.parse", "ATOMIC_MOVE", "getConfigDir",
                "OverlayPainter.draw(g, this)", "new OverlayEditor(this)", "new ProfileDashboard(this, tab)",
                "plan.refused", "board.limited(true)", "board.follow", "board.expect")) {
            assertTrue(hud.contains(feature), feature);
        }
        for (String gone : List.of("tps_v1", "ProfilePage", "WorkDetail", "ProfileDisplay", "ProfileHistory",
                "ProfileChart", "ProfileScreen")) {
            assertFalse(hud.contains(gone), gone);
        }
        for (String file : List.of("ProfileChart.java", "ProfileScreen.java")) {
            assertFalse(Files.exists(ROOT.resolve("profile").resolve(file)), file);
        }
    }

    @Test
    void theDrawingCodesEntryPointsExist() throws Exception {
        assertTrue(Files.readString(ROOT.resolve("profile/OverlayPainter.java"))
                .contains("static void draw(GuiGraphics g, ProfileHud owner)"));
        assertTrue(Files.readString(ROOT.resolve("profile/OverlayEditor.java"))
                .contains("OverlayEditor(ProfileHud owner)"));
        String dashboard = Files.readString(ROOT.resolve("profile/ProfileDashboard.java"));
        assertTrue(dashboard.contains("ProfileDashboard(ProfileHud owner, Tab tab)"));
        assertTrue(dashboard.contains("SYSTEMS") && dashboard.contains("SHIPS") && dashboard.contains("PHASES"));
    }
}
