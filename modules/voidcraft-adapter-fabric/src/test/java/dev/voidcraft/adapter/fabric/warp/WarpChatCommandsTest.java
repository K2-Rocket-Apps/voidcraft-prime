package dev.voidcraft.adapter.fabric.warp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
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

    private static boolean complete(CommandDispatcher<CommandSourceStack> dispatcher, String line) {
        var parse = dispatcher.parse(line, null);
        return parse.getExceptions().isEmpty() && !parse.getReader().canRead()
                && parse.getContext().getCommand() != null;
    }
}
