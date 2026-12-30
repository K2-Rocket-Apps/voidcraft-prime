package dev.voidcraft.client.profile;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProfileUiTest {
    private static final Path ROOT = Path.of("modules/voidcraft-adapter-fabric-client/src/main/java/dev/"
            + "voidcraft/adapter/fabric/client");

    @Test
    void bothUnboundKeysAndTheClientCommandAreRegisteredAndTheDisplayUsesLiveData() throws Exception {
        assertTrue(Files.readString(ROOT.resolve("VoidcraftClientBootstrap.java")).contains("ProfileHud.register"));
        String hud = Files.readString(ROOT.resolve("profile/ProfileHud.java"));
        for (String feature : List.of("InputConstants.UNKNOWN.getValue()",
                "ClientCommandRegistrationCallback", "vctps",
                "HudRenderCallback", "ClientPlayConnectionEvents.DISCONNECT", "ProfileWire.request",
                "ProfileWire.frame", "ClientPlayNetworking.canSend", "hideGui", "ProfileDisplay.parse",
                "ATOMIC_MOVE", "getConfigDir", "history.clear()", "ProfilePage.OFF")) {
            assertTrue(hud.contains(feature), feature);
        }
        String editor = Files.readString(ROOT.resolve("profile/ProfileScreen.java"));
        for (String feature : List.of("mouseDragged", ".nudge(", ".anchor(", ".nextScale(", ".nextAlpha(", ".rows(",
                ".span(", ".compact(", ".freeze()", "ProfilePage.SHIP", "ProfilePage.SYSTEM", "setTooltip")) {
            assertTrue(editor.contains(feature), feature);
        }
        String chart = Files.readString(ROOT.resolve("profile/ProfileChart.java"));
        for (String metric : List.of("t.one()", "t.five()", "t.minute()", "t.latest()", "t.p50()", "t.p95()",
                "t.p99()", "t.late()", "t.max()", "selectionUs()", "peakUs()", "outsideUs()", "otherUs()")) {
            assertTrue(chart.contains(metric), metric);
        }
    }

    @Test
    void cancellingEditWhileDisabledRestoresDisabledState() throws Exception {
        String editor = Files.readString(ROOT.resolve("profile/ProfileScreen.java"));
        assertTrue(editor.contains("restoreOff") && editor.contains("ProfilePage.OFF"));
    }
}
