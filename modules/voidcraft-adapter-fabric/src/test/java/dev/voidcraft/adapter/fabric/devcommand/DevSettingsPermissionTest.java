package dev.voidcraft.adapter.fabric.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

/** Ensures the new settings screen cannot be opened by an ordinary player. */
class DevSettingsPermissionTest {

    @Test
    void settingsCommandIsOpFourOnly() {
        CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();
        DevCommands.register(dispatcher);

        var denied = dispatcher.parse("voidcraftdev settings", source(3));
        assertTrue(denied.getContext().getNodes().isEmpty());
        assertFalse(denied.getReader().getRemaining().isEmpty());

        for (String command : new String[] {"voidcraftdev setting", "voidcraftdev settings"}) {
            var allowed = dispatcher.parse(command, source(4));
            assertEquals("", allowed.getReader().getRemaining());
            assertTrue(allowed.getExceptions().isEmpty());
            assertNotNull(allowed.getContext().getCommand());
        }
    }

    @Test
    void aDisconnectedClientRestoresTheDefaultPopup() {
        DevUiSettings.setClientPopupEnabled(false);
        DevUiSettings.resetClient();
        // A new client starts with the placement popup enabled until the server sync arrives.
        assertTrue(DevUiSettings.clientPlacementPopupEnabled());
    }

    private static CommandSourceStack source(int permissionLevel) {
        return new CommandSourceStack(
                CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, null, permissionLevel, "test",
                Component.literal("test"), null, null);
    }
}
