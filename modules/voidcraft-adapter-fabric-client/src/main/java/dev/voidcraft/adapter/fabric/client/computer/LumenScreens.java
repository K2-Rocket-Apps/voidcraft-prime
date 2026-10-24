package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.adapter.fabric.client.bridge.ConsoleScreens;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.contract.computer.ComputerView;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** Opening Lumen's screens, and the one status line they share. */
public final class LumenScreens {

    private LumenScreens() {
    }

    /** Opens the conversation over whatever is open: over a console it keeps the console's seat. */
    public static void openOverlay() {
        Minecraft minecraft = Minecraft.getInstance();
        Screen current = minecraft.screen;
        if (current instanceof LumenOverlayScreen || current instanceof ComputerStationScreen) {
            return;
        }
        if (current != null && !ConsoleScreens.isConsole(current)) {
            return;
        }
        minecraft.setScreen(new LumenOverlayScreen(current));
    }

    /**
     * Opens Lumen's settings, coming back to a screen when they close.
     *
     * @param parent where to come back to
     */
    public static void openSettings(Screen parent) {
        Minecraft.getInstance().setScreen(new LumenSettingsScreen(parent));
    }

    /** @return the ship, the computer's state, the model in use and the speaker's console, in one line */
    static String statusLine() {
        LumenClient client = LumenClient.get();
        if (!client.available()) {
            return "LUMEN - this server does not run the ship computer";
        }
        ComputerView view = client.view();
        StringBuilder line = new StringBuilder("LUMEN - ");
        if (!view.aboard()) {
            line.append("not aboard a ship");
        } else {
            line.append(view.shipName().isEmpty() ? "" : view.shipName() + " - ")
                    .append(view.availability().name().toLowerCase(Locale.ROOT).replace('_', ' '))
                    .append(" - ").append(view.inService()).append('/').append(view.cores()).append(" cores");
        }
        client.controller().ifPresent(lumen -> {
            LumenSettings settings = lumen.settings();
            line.append(" - ").append(switch (settings.mode()) {
                case CONSOLE_ONLY -> "typed console";
                case LOCAL -> "local " + settings.local().model();
                case CLOUD -> settings.cloud().provider().name().toLowerCase(Locale.ROOT) + " "
                        + settings.cloud().model();
            });
        });
        if (!client.catalog().seatRole().isEmpty()) {
            String role = client.catalog().seatRole();
            line.append(" - at ").append(role.substring(role.indexOf(':') + 1).replace('_', ' '));
        }
        return line.toString();
    }
}
