package dev.voidcraft.adapter.fabric.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import dev.voidcraft.adapter.fabric.bridge.WarpOrderSubmission;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import java.util.Optional;
import net.minecraft.commands.CommandSourceStack;
import org.junit.jupiter.api.Test;

/**
 * ADR-0185: {@code /warp factor <1-9>} is the factor the panel's keys send, bounded where it is typed; ADR-0187 adds
 * the chase's orders.
 */
class WarpChatCommandsTest {

    @Test
    void factorArgumentIsBounded() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        WarpChatCommands.register(dispatcher);
        for (int factor = 1; factor <= 9; factor++) {
            assertTrue(complete(dispatcher, "warp factor " + factor), "factor " + factor);
        }
        assertFalse(complete(dispatcher, "warp factor 0"));
        assertFalse(complete(dispatcher, "warp factor 10"));
        assertFalse(complete(dispatcher, "warp factor"));
        assertTrue(complete(dispatcher, "warp riptide"));
    }

    /** ADR-0187: {@code /warp slipstream <handle> <behind|above|below>} and {@code /warp slipstream cancel}. */
    @Test
    void slipstreamTakesAHandleAndASideOrCancel() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        WarpChatCommands.register(dispatcher);
        for (String side : new String[] {"behind", "above", "below"}) {
            assertTrue(complete(dispatcher, "warp slipstream 3 " + side), side);
        }
        assertTrue(complete(dispatcher, "warp slipstream 3"), "no side is behind");
        assertTrue(complete(dispatcher, "warp slipstream cancel"));
        assertFalse(complete(dispatcher, "warp slipstream 0 behind"));
        assertFalse(complete(dispatcher, "warp slipstream 3 aft"));
        assertFalse(complete(dispatcher, "warp slipstream"));
    }

    /**
     * 2027-01-01: a Helm whose seat was gone said "This console gives no warp orders" ten times. The Helm gives warp
     * orders; a player without a seat there is told so, and what to do, in words of its own.
     */
    @Test
    void aHelmWithNoSeatSaysSoAndNotThatItGivesNoWarpOrders() throws java.io.IOException {
        for (StationRole role : List.of(StationRoles.HELM, StationRoles.ENGINEERING, StationRoles.CAPTAIN)) {
            assertTrue(WarpOrderSubmission.kindFor(role, new CommandPayload.WarpPayload(Warp.Intent.ENGAGE))
                    .isPresent(), role::toString);
        }
        assertEquals(Optional.of(StationCommandKinds.WARP_HELM), WarpOrderSubmission.kindFor(StationRoles.HELM,
                new CommandPayload.WarpPayload(Warp.Intent.ENGAGE)));
        assertEquals(Optional.of(StationCommandKinds.NAV_SLIPSTREAM), WarpOrderSubmission.kindFor(
                StationRoles.CAPTAIN, new CommandPayload.SlipstreamPayload(3,
                        CommandPayload.SlipstreamPayload.BEHIND)));
        assertTrue(WarpOrderSubmission.kindFor(StationRoles.TACTICAL, new CommandPayload.WarpPayload(
                Warp.Intent.ENGAGE)).isEmpty());
        assertTrue(WarpOrderSubmission.kindFor(StationRoles.ENGINEERING, new CommandPayload.InterceptPayload(3))
                .isEmpty(), "INTERCEPT is the Helm's and the Captain's");

        assertEquals("message.voidcraft.warp.not_this_console",
                WarpChatCommands.unsentKey(WarpOrderSubmission.Unsent.NO_WARP_ORDERS));
        String seatless = WarpChatCommands.unsentKey(WarpOrderSubmission.Unsent.NOT_AT_CONTROLS);
        assertNotEquals("message.voidcraft.warp.not_this_console", seatless);
        String lang = lang();
        assertTrue(lang.contains("\"" + seatless + "\": \"You are not at these controls any more. Right-click the"
                + " console again.\""), seatless);
        assertTrue(lang.contains("\"" + WarpChatCommands.unsentKey(WarpOrderSubmission.Unsent.NOT_BOUND) + "\""));
    }

    private static String lang() throws java.io.IOException {
        try (var in = WarpChatCommandsTest.class.getResourceAsStream("/assets/voidcraft/lang/en_us.json")) {
            if (in != null) {
                return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            }
        }
        return java.nio.file.Files.readString(java.nio.file.Path.of(
                "modules/voidcraft-client/src/main/resources/assets/voidcraft/lang/en_us.json"));
    }

    private static boolean complete(CommandDispatcher<CommandSourceStack> dispatcher, String line) {
        var parse = dispatcher.parse(line, null);
        return parse.getExceptions().isEmpty() && !parse.getReader().canRead()
                && parse.getContext().getCommand() != null;
    }
}
