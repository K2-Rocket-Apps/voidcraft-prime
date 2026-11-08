package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.ownership.CrewCaptainController;
import dev.voidcraft.adapter.fabric.client.ownership.CrewClientNetworking;
import dev.voidcraft.adapter.fabric.client.ownership.CrewClientState;
import dev.voidcraft.adapter.fabric.ownership.CrewChannels;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

/**
 * The Captain console's crew page. Every press is {@link CrewClientNetworking#act}; this page decides nothing about
 * who may do it.
 */
final class CrewCaptainPage {

    private final List<Button> buttons = new ArrayList<>();
    private final CrewCaptainController controls = new CrewCaptainController();
    private EditBox name;

    /** @return the name field, created once */
    EditBox field(Font font) {
        if (name == null) {
            name = new EditBox(font, 0, 0, 140, 16, Component.translatable("voidcraft.systems.crew.name"));
            name.setMaxLength(CrewChannels.MAX_NAME);
            name.setHint(Component.translatable("voidcraft.systems.crew.name"));
        }
        return name;
    }

    /** Asks the server for the ship it chooses for this player. */
    void request() {
        CrewClientNetworking.query(CrewChannels.DESK);
    }

    /**
     * The invite press. The harness uses the same method the button does.
     *
     * @param player the name in the field
     * @param role the rank
     */
    void invite(String player, String role) {
        controls.invite(player, role).ifPresent(CrewClientNetworking::act);
    }

    /** Harness / programmatic remove. The on-screen Remove key uses {@link #removeClick}. */
    void remove(String player) {
        controls.removeNow(player).ifPresent(CrewClientNetworking::act);
    }

    /** @param player the name in the field */
    void removeClick(String player) {
        controls.remove(player, System.currentTimeMillis()).ifPresent(CrewClientNetworking::act);
    }

    /** Withdraw invite, or clear an armed Transfer confirm. */
    void withdraw(String player) {
        controls.withdrawOrClearTransfer(player, System.currentTimeMillis()).ifPresent(CrewClientNetworking::act);
    }

    /** @param player the name in the field */
    void setRole(String player) {
        controls.setRole(player).ifPresent(CrewClientNetworking::act);
    }

    /**
     * Arms or confirms a transfer offer for the typed member.
     *
     * @param player the name in the field
     */
    void transfer(String player) {
        Optional<CrewCaptainController.Action> action = controls.transfer(player, System.currentTimeMillis());
        action.ifPresent(CrewClientNetworking::act);
    }

    /** @return the controller the page draws and the harness can drive */
    CrewCaptainController controls() {
        return controls;
    }

    void render(GuiGraphics graphics, Font font, Rect view, int mouseX, int mouseY) {
        buttons.clear();
        int x = view.x() + 8;
        int y = view.y() + 6;
        int width = Math.max(40, view.width() - 16);
        graphics.drawString(font, Component.translatable("voidcraft.systems.crew"), x, y, 0xFFE7F6FF, false);
        y += 14;
        String reply = CrewClientState.reply();
        if (!reply.isEmpty()) {
            graphics.drawString(font, ShipSchematicView.fit(font, Component.literal(reply), width), x, y, 0xFF9FD6FF,
                    false);
            y += 12;
        }
        for (String line : CrewClientState.roster().split("\n")) {
            // Stop above the policy switches and the action rows.
            if (y > view.bottom() - 78) {
                break;
            }
            graphics.drawString(font, ShipSchematicView.fit(font, Component.literal(line), width), x, y, 0xFFD7E6F0,
                    false);
            y += 10;
        }
        int fieldY = view.bottom() - 36;
        if (name != null) {
            name.setX(x);
            name.setY(fieldY);
            name.setWidth(Math.min(140, Math.max(72, width - 8)));
        }
        long now = System.currentTimeMillis();
        boolean transferConfirm = controls.transferConfirming(typed(), now);
        boolean removeConfirm = controls.removeConfirming(typed(), now);
        int right = view.right() - 4;
        int switches = view.bottom() - 70;
        int manage = view.bottom() - 52;
        int by = view.bottom() - 18;
        int cursor = x;
        cursor = place(cursor, switches, 54, right, CrewClientState.crewHelm() ? "Helm on" : "Helm off",
                () -> CrewClientNetworking.act(controls.policy("helm", !CrewClientState.crewHelm())));
        cursor = place(cursor, switches, 54, right, CrewClientState.crewHull() ? "Hull on" : "Hull off",
                () -> CrewClientNetworking.act(controls.policy("hull", !CrewClientState.crewHull())));
        place(cursor, switches, 60, right, CrewClientState.captainGrantsOfficer() ? "Officer on" : "Officer off",
                () -> CrewClientNetworking.act(controls.policy("officer", !CrewClientState.captainGrantsOfficer())));
        cursor = x;
        cursor = place(cursor, manage, 50, right, "Role:" + controls.selectedRole(), controls::cycleRole);
        cursor = place(cursor, manage, 28, right, "Set", () -> setRole(typed()));
        cursor = place(cursor, manage, 52, right, transferConfirm ? "Abort" : "Withdraw", () -> withdraw(typed()));
        place(cursor, manage, transferConfirm ? 44 : 48, right, transferConfirm ? "Sure?" : "Transfer",
                () -> transfer(typed()));
        cursor = x;
        cursor = place(cursor, by, 44, right, "Invite", () -> invite(typed(), controls.selectedRole()));
        cursor = place(cursor, by, removeConfirm ? 44 : 44, right, removeConfirm ? "Sure?" : "Remove",
                () -> removeClick(typed()));
        place(cursor, by, 36, right, "Leave", () -> CrewClientNetworking.act(controls.leave()));
        for (Button button : buttons) {
            boolean hover = button.contains(mouseX, mouseY);
            int fill = "Sure?".equals(button.label) ? 0x5548A0FF : (hover ? 0x5538E1FF : 0x33203848);
            graphics.fill(button.x, button.y, button.x + button.width, button.y + 14, fill);
            graphics.drawString(font, ShipSchematicView.fit(font, Component.literal(button.label), button.width - 4),
                    button.x + 3, button.y + 3, 0xFFE7F6FF, false);
        }
    }

    /**
     * @return whether a button took the click
     */
    boolean mouseClicked(double mouseX, double mouseY) {
        for (Button button : buttons) {
            if (button.contains(mouseX, mouseY)) {
                button.press.run();
                return true;
            }
        }
        return false;
    }

    private String typed() {
        return name == null ? "" : name.getValue().trim();
    }

    /**
     * Places a button, shrinking it to the remaining row width so controls stay visible instead of vanishing.
     *
     * @return the x after this button
     */
    private int place(int at, int y, int width, int right, String label, Runnable press) {
        int room = right - at;
        if (room < 28) {
            return at;
        }
        int used = Math.min(width, room);
        buttons.add(new Button(at, y, used, label, press));
        return at + used + 2;
    }

    private record Button(int x, int y, int width, String label, Runnable press) {
        boolean contains(double px, double py) {
            return px >= x && px < x + width && py >= y && py < y + 14;
        }
    }
}
