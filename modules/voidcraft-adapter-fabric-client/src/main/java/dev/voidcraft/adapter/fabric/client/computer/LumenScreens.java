package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.adapter.fabric.client.bridge.ConsoleScreens;
import dev.voidcraft.client.lumen.LumenController;
import dev.voidcraft.client.lumen.settings.LumenSettings;
import dev.voidcraft.client.lumen.ui.ChatItems;
import dev.voidcraft.client.lumen.ui.ComputerActivity;
import dev.voidcraft.contract.computer.ComputerView;
import dev.voidcraft.contract.computer.LumenConsole;
import dev.voidcraft.model.computer.ComputerAvailability;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Opening Lumen's screens, and what their headers say. */
public final class LumenScreens {

    /**
     * Whose computer this is and what it is running, for the Computer Station's header (Issue #526): the ship's name
     * as the server sends it ({@link ComputerView#shipName()}), and the consoles whose controls the computer holds now,
     * from the catalog's console list. Both come from the server; nothing here is guessed.
     *
     * @param shipName the ship's name, when the server named one
     * @param running the consoles the computer holds the controls of, as the player reads their names
     */
    public record StationIdentity(Optional<String> shipName, List<String> running) {

        public StationIdentity {
            Objects.requireNonNull(shipName, "shipName");
            running = List.copyOf(running);
        }
    }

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

    /** @return the ship whose computer the player is talking to, and the consoles it is running */
    static StationIdentity identity() {
        ComputerView view = LumenClient.get().view();
        List<String> running = new ArrayList<>();
        for (LumenConsole console : LumenClient.get().catalog().consoles()) {
            if (console.state().equals("COMPUTER")) {
                running.add(ComputerControlPanel.title(console.console()));
            }
        }
        return new StationIdentity(view.aboard() && !view.shipName().isBlank() ? Optional.of(view.shipName())
                : Optional.empty(), running);
    }

    /** @return what the computer calls itself, as the player named it */
    static String computerName() {
        return LumenClient.get().settings().persona().name();
    }

    /** @return whether the player has turned Lumen's AI off, so only the typed console answers */
    static boolean aiOff() {
        return LumenClient.get().settings().mode() == LumenSettings.Mode.CONSOLE_ONLY;
    }

    /** @return whether push-to-talk is recording now */
    public static boolean pushToTalkRecording() {
        return PushToTalk.get().listening();
    }

    /**
     * @param items the conversation as it reads now
     * @return what the computer is doing
     */
    static ComputerActivity activity(List<ChatItems.Item> items) {
        PushToTalk talk = PushToTalk.get();
        boolean busy = LumenClient.get().controller().map(LumenController::busy).orElse(false);
        boolean speaking = LumenClient.get().voice().flatMap(voice -> voice.subtitle()).isPresent();
        return ComputerActivity.of(talk.listening(), talk.busy() && !talk.listening(), busy,
                ChatItems.executing(items), speaking);
    }

    /**
     * The header's status line in parts: the computer's state and cores, where its answers come from, and the station
     * the player speaks from.
     *
     * @return the parts, in order
     */
    static List<String> statusParts() {
        LumenClient client = LumenClient.get();
        List<String> parts = new ArrayList<>();
        if (!client.available()) {
            parts.add(Component.translatable("screen.voidcraft.lumen.status.no_server").getString());
            return parts;
        }
        ComputerView view = client.view();
        if (view.availability() == ComputerAvailability.MATCH) {
            parts.add(Component.translatable("screen.voidcraft.lumen.status.availability.match").getString());
        } else if (!view.aboard()) {
            parts.add(Component.translatable("screen.voidcraft.lumen.status.not_aboard").getString());
        } else {
            parts.add(Component.translatable("screen.voidcraft.lumen.status.availability."
                    + view.availability().name().toLowerCase(Locale.ROOT)).getString());
            parts.add(Component.translatable("screen.voidcraft.lumen.status.cores", view.inService(), view.cores())
                    .getString());
        }
        LumenSettings settings = client.settings();
        parts.add(switch (settings.mode()) {
            case CONSOLE_ONLY -> Component.translatable("screen.voidcraft.lumen.status.typed").getString();
            case LOCAL -> Component.translatable("screen.voidcraft.lumen.status.local", settings.local().model())
                    .getString();
            case CLOUD -> Component.translatable("screen.voidcraft.lumen.status.cloud",
                    settings.cloud().provider().name().charAt(0)
                            + settings.cloud().provider().name().substring(1).toLowerCase(Locale.ROOT),
                    settings.cloud().model()).getString();
        });
        String role = client.catalog().seatRole();
        if (!role.isEmpty()) {
            parts.add(Component.translatable("screen.voidcraft.lumen.status.seat",
                    role.substring(role.indexOf(':') + 1).replace('_', ' ')).getString());
        }
        return parts;
    }

    /** @return the ship, the computer's state, the model in use and the speaker's console, in one line */
    static String statusLine() {
        LumenClient client = LumenClient.get();
        if (!client.available()) {
            return "LUMEN - this server does not run the ship computer";
        }
        ComputerView view = client.view();
        StringBuilder line = new StringBuilder("LUMEN - ");
        if (view.availability() == ComputerAvailability.MATCH) {
            line.append("off in Fleet Battle");
        } else if (!view.aboard()) {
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
