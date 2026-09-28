package dev.voidcraft.adapter.fabric.client.bridge;

import java.util.Objects;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;

/**
 * A chat line typed over the Helm console, which returns to the console instead of closing it
 * (Issue #283).
 *
 * <p>A console's lease lasts exactly as long as its menu is open: closing the screen releases the
 * seat (ADR-0019 D9). Vanilla chat cannot be opened over a container screen, and opening it in the
 * container's place would close the menu and with it the lease the {@code /helm} command is checked
 * against. This replaces the Helm screen on the client only — no close packet is sent, so the
 * server keeps the menu, the seat and the lease — and puts the Helm screen back when the line is
 * sent or dismissed.
 */
final class HelmCommandScreen extends ChatScreen {

    private final Screen console;

    /**
     * @param console the Helm screen to return to
     * @param initial the line's starting text
     */
    HelmCommandScreen(Screen console, String initial) {
        super(initial);
        this.console = Objects.requireNonNull(console, "console");
    }

    @Override
    public boolean handleChatInput(String message, boolean addToHistory) {
        super.handleChatInput(message, addToHistory);
        if (minecraft != null) {
            minecraft.setScreen(console);
        }
        // Handled here: ChatScreen closes itself to nothing when this answers true.
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(console);
        }
    }
}
