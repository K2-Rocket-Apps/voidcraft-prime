package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.ownership.CrewClientNetworking;
import dev.voidcraft.adapter.fabric.client.ownership.CrewClientState;
import dev.voidcraft.adapter.fabric.ownership.CrewChannels;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import java.util.ArrayList;
import java.util.List;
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
        CrewClientNetworking.act(CrewChannels.INVITE, player, role, 0L);
    }

    /** @param player the name in the field */
    void remove(String player) {
        CrewClientNetworking.act(CrewChannels.REMOVE, player, "", 0L);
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
            // Stop above the policy switches (bottom - 58) so a long roster never paints over them.
            if (y > view.bottom() - 72) {
                break;
            }
            graphics.drawString(font, ShipSchematicView.fit(font, Component.literal(line), width), x, y, 0xFFD7E6F0,
                    false);
            y += 10;
        }
        int fieldY = view.bottom() - 40;
        if (name != null) {
            name.setX(x);
            name.setY(fieldY);
            name.setWidth(Math.min(160, width));
        }
        int by = view.bottom() - 20;
        add(x, by, 52, "Invite", () -> invite(typed(), "officer"));
        add(x + 56, by, 44, "Crew", () -> invite(typed(), "crew"));
        add(x + 104, by, 52, "Remove", () -> remove(typed()));
        add(x + 160, by, 40, "Leave", () -> CrewClientNetworking.act(CrewChannels.LEAVE, "", "", 0L));
        int switches = view.bottom() - 58;
        add(x, switches, 70, CrewClientState.crewHelm() ? "Helm on" : "Helm off",
                () -> policy("helm", !CrewClientState.crewHelm()));
        add(x + 74, switches, 70, CrewClientState.crewHull() ? "Hull on" : "Hull off",
                () -> policy("hull", !CrewClientState.crewHull()));
        add(x + 148, switches, 78, CrewClientState.captainGrantsOfficer() ? "Officer on" : "Officer off",
                () -> policy("officer", !CrewClientState.captainGrantsOfficer()));
        for (Button button : buttons) {
            if (button.x + button.width > view.right() - 4) {
                continue;
            }
            boolean hover = button.contains(mouseX, mouseY);
            graphics.fill(button.x, button.y, button.x + button.width, button.y + 14, hover ? 0x5538E1FF : 0x33203848);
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

    private void policy(String which, boolean on) {
        CrewClientNetworking.act(CrewChannels.POLICY, which, on ? "on" : "off", 0L);
    }

    private String typed() {
        return name == null ? "" : name.getValue().trim();
    }

    private void add(int x, int y, int width, String label, Runnable press) {
        buttons.add(new Button(x, y, width, label, press));
    }

    private record Button(int x, int y, int width, String label, Runnable press) {
        boolean contains(double px, double py) {
            return px >= x && px < x + width && py >= y && py < y + 14;
        }
    }
}
