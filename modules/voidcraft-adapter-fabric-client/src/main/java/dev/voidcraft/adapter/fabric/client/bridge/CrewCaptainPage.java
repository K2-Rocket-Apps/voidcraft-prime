package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.adapter.fabric.client.ownership.CrewCaptainController;
import dev.voidcraft.adapter.fabric.client.ownership.CrewClientNetworking;
import dev.voidcraft.adapter.fabric.client.ownership.CrewClientState;
import dev.voidcraft.adapter.fabric.ownership.CrewChannels;
import dev.voidcraft.client.bridge.ConsoleTypography;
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

    private static final int CREW_ACCENT = 0x7CE0A8;
    private static final int DANGER_ACCENT = 0xFF7180;
    private static final int MUTED = 0xFF91A9B9;
    private static final int ROW_HEIGHT = 20;

    private final List<Button> buttons = new ArrayList<>();
    private final CrewCaptainController controls = new CrewCaptainController();
    private SizedEditBox name;
    private String parsedRosterText;
    private List<RosterRow> rosterRows = List.of();
    private Rect rosterClip = new Rect(0, 0, 0, 0);
    private Rect controlsClip = new Rect(0, 0, 0, 0);
    private Rect policyBounds = new Rect(0, 0, 0, 0);
    private int scrollOffset;
    private int maxScroll;
    private int controlsScrollOffset;
    private int controlsMaxScroll;

    /** @return the name field, created once */
    EditBox field(Font font) {
        if (name == null) {
            name = new SizedEditBox(font, 0, 0, 140, 16, Component.translatable("voidcraft.systems.crew.name"));
            name.setMaxLength(CrewChannels.MAX_NAME);
            name.setHint(Component.translatable("voidcraft.systems.crew.name"));
            name.setBordered(false);
            name.setTextColor(0xFFEAF6FF);
            name.setTextColorUneditable(0xFF8FA6BC);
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
        int inset = 8;
        int left = view.x() + inset;
        int right = view.right() - inset;
        int width = Math.max(1, right - left);
        int headerY = view.y() + 5;
        HoloChrome.rule(graphics, left, headerY + 14, width, CREW_ACCENT);
        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING,
                Component.translatable("voidcraft.systems.crew"), left, headerY, HoloChrome.argb(0xFF, CREW_ACCENT));
        int count = memberCount();
        int pillWidth = Math.min(88, width);
        HoloChrome.pill(graphics, font, right - pillWidth, headerY, pillWidth,
                Component.literal(count + (count == 1 ? " MEMBER" : " MEMBERS")),
                HoloChrome.argb(0xFF, CREW_ACCENT));

        String reply = CrewClientState.reply();
        int bodyTop = headerY + 22;
        if (!reply.isEmpty()) {
            HoloChrome.pill(graphics, font, left, bodyTop, width, Component.literal(reply), 0xFF69C9EA);
            bodyTop += 16;
        }

        int policyY = bodyTop + 2;
        int cardY = policyY + 22;
        int cardBottom = Math.max(cardY + 1, view.bottom() - 7);
        int cardHeight = cardBottom - cardY;
        int gap = 8;
        int controlsWidth = Math.min(238, Math.max(136, width / 3));
        controlsWidth = Math.min(controlsWidth, Math.max(1, width - gap - 100));
        int rosterWidth = Math.max(1, width - controlsWidth - gap);
        Rect rosterCard = new Rect(left, cardY, rosterWidth, cardHeight);
        Rect controlsCard = new Rect(rosterCard.right() + gap, cardY, controlsWidth, cardHeight);

        int policyGap = 5;
        policyBounds = new Rect(left, policyY, width, 15);
        int policyWidth = Math.max(28, (width - 2 * policyGap) / 3);
        int cursor = left;
        cursor = place(cursor, policyY, policyWidth, right, 15,
                CrewClientState.crewHelm() ? "HELM  ON" : "HELM  OFF",
                () -> CrewClientNetworking.act(controls.policy("helm", !CrewClientState.crewHelm())), CREW_ACCENT);
        cursor = place(cursor, policyY, policyWidth, right, 15,
                CrewClientState.crewHull() ? "HULL  ON" : "HULL  OFF",
                () -> CrewClientNetworking.act(controls.policy("hull", !CrewClientState.crewHull())), CREW_ACCENT);
        place(cursor, policyY, policyWidth, right, 15,
                CrewClientState.captainGrantsOfficer() ? "OFFICER  ON" : "OFFICER  OFF",
                () -> CrewClientNetworking.act(controls.policy("officer", !CrewClientState.captainGrantsOfficer())),
                CREW_ACCENT);

        drawRoster(graphics, font, rosterCard);
        drawControls(graphics, font, controlsCard, mouseX, mouseY);
        drawPolicyButtons(graphics, font, mouseX, mouseY);
    }

    private void drawRoster(GuiGraphics graphics, Font font, Rect card) {
        HoloChrome.card(graphics, font, card.x(), card.y() + 4, card.width(), Math.max(1, card.height() - 4),
                Component.literal("SHIP MANIFEST"), CREW_ACCENT);
        int left = card.x() + 10;
        int right = card.right() - 10;
        int top = card.y() + 18;
        int bottom = card.bottom() - 9;
        rosterClip = new Rect(left, top, Math.max(1, right - left), Math.max(1, bottom - top));
        List<RosterRow> rows = rosterRows();
        int visible = Math.max(1, rosterClip.height() / ROW_HEIGHT);
        maxScroll = Math.max(0, rows.size() - visible);
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));
        if (rows.isEmpty()) {
            String empty = CrewClientState.roster().isBlank()
                    ? "Synchronizing the ship manifest..."
                    : "No roster details are available.";
            graphics.drawString(font, ConsoleChrome.fit(font, Component.literal(empty), rosterClip.width()),
                    rosterClip.x(), rosterClip.y() + 4, MUTED, false);
            return;
        }
        if (maxScroll > 0) {
            HoloChrome.pill(graphics, font, right - 56, card.y() + 2, 56,
                    Component.literal((scrollOffset + 1) + "–" + Math.min(rows.size(), scrollOffset + visible) + "/"
                            + rows.size()),
                    0xFF61B8D7);
        }
        graphics.enableScissor(rosterClip.x(), rosterClip.y(), rosterClip.right(), rosterClip.bottom());
        try {
            for (int index = 0; index < visible && scrollOffset + index < rows.size(); index++) {
                RosterRow row = rows.get(scrollOffset + index);
                int y = rosterClip.y() + index * ROW_HEIGHT;
                drawRosterRow(graphics, font, row, rosterClip, y);
            }
        } finally {
            graphics.disableScissor();
        }
        if (maxScroll > 0) {
            int trackX = card.right() - 5;
            int trackHeight = Math.max(1, rosterClip.height());
            graphics.fill(trackX, rosterClip.y(), trackX + 1, rosterClip.bottom(), 0x443B91A4);
            int thumbHeight = Math.max(12, trackHeight * visible / rows.size());
            int thumbTravel = Math.max(0, trackHeight - thumbHeight);
            int thumbY = rosterClip.y() + (maxScroll == 0 ? 0 : thumbTravel * scrollOffset / maxScroll);
            graphics.fill(trackX - 1, thumbY, trackX + 2, thumbY + thumbHeight, 0xFF65CBE6);
        }
    }

    private void drawRosterRow(GuiGraphics graphics, Font font, RosterRow row, Rect clip, int y) {
        if (row.kind == RowKind.SECTION) {
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, Component.literal(row.name.toUpperCase()),
                    clip.x(), y + 3, HoloChrome.argb(0xFF, CREW_ACCENT));
            HoloChrome.rule(graphics, clip.x(), y + 16, clip.width() - 4, CREW_ACCENT);
            return;
        }
        graphics.fill(clip.x(), y + ROW_HEIGHT - 1, clip.right() - 3, y + ROW_HEIGHT,
                HoloChrome.argb(0x20, CREW_ACCENT));
        if (row.kind == RowKind.EMPTY) {
            graphics.drawString(font, ConsoleChrome.fit(font, Component.literal(row.name), clip.width() - 6),
                    clip.x() + 2, y + 5, MUTED, false);
            return;
        }
        int nameWidth = Math.max(20, clip.width() * 48 / 100);
        int roleWidth = Math.max(20, clip.width() * 23 / 100);
        int statusWidth = Math.max(26, clip.width() - nameWidth - roleWidth - 8);
        int roleX = clip.x() + nameWidth;
        int statusX = Math.min(clip.right() - statusWidth, roleX + roleWidth + 2);
        int color = row.kind == RowKind.SHIP ? 0xFFFFD27A
                : row.kind == RowKind.INVITE ? 0xFF77D9FF : 0xFFEAF6FF;
        graphics.drawString(font, ConsoleChrome.fit(font, Component.literal(row.name), nameWidth - 5), clip.x() + 2,
                y + 5, color, row.kind == RowKind.SHIP);
        if (!row.role.isEmpty()) {
            graphics.drawString(font, ConsoleChrome.fit(font, Component.literal(row.role), roleWidth - 4), roleX,
                    y + 5, 0xFFB6C9D5, false);
        }
        if (!row.status.isEmpty()) {
            int stateColor = "ONLINE".equals(row.status) || "THIS SHIP".equals(row.status) ? CREW_ACCENT
                    : row.kind == RowKind.INVITE ? 0xFF69C9EA : MUTED;
            HoloChrome.pill(graphics, font, statusX, y + 3, statusWidth, Component.literal(row.status),
                    HoloChrome.argb(0xFF, stateColor));
        }
    }

    private void drawControls(GuiGraphics graphics, Font font, Rect card, int mouseX, int mouseY) {
        HoloChrome.card(graphics, font, card.x(), card.y() + 4, card.width(), Math.max(1, card.height() - 4),
                Component.literal("CREW ACCESS"), 0x56C7E8);
        int x = card.x() + 9;
        int right = card.right() - 8;
        int width = Math.max(1, right - x);
        controlsClip = new Rect(x - 3, card.y() + 13, Math.max(1, width + 6), Math.max(1, card.height() - 18));
        boolean compact = card.height() < 178;
        boolean dense = card.height() < 92;
        int y = card.y() + (dense ? 15 : compact ? 15 : 20) - controlsScrollOffset;
        if (!compact) {
            graphics.drawString(font, Component.literal("PLAYER"), x, y, MUTED, false);
            y += 10;
        }
        int fieldHeight = dense ? 12 : compact ? 13 : 16;
        graphics.fill(x, y, right, y + fieldHeight, 0xB006111B);
        HoloChrome.outline(graphics, x, y, width, fieldHeight, 2, 0xB061B8D7);
        if (name != null) {
            name.setX(x + 4);
            name.setY(y + 1);
            name.setWidth(Math.max(24, width - 8));
            name.resize(fieldHeight - 2);
        }
        y += fieldHeight + (dense ? 1 : compact ? 2 : 6);
        if (!compact) {
            graphics.drawString(font, Component.literal("ASSIGN ROLE"), x, y, MUTED, false);
            y += 10;
        }
        int actionHeight = dense ? 12 : compact ? 12 : 15;
        int roleWidth = Math.max(28, width - 42);
        int cursor = place(x, y, roleWidth, right, actionHeight, "ROLE  " + controls.selectedRole().toUpperCase(),
                controls::cycleRole, 0xFF61B8D7);
        place(cursor, y, 38, right, actionHeight, "SET", () -> setRole(typed()), CREW_ACCENT);
        y += actionHeight + (dense ? 1 : compact ? 2 : 5);
        if (!compact) {
            graphics.drawString(font, Component.literal("ACTIONS"), x, y, MUTED, false);
            y += 10;
        }
        int buttonGap = 4;
        int half = Math.max(28, (width - buttonGap) / 2);
        long now = System.currentTimeMillis();
        boolean transferConfirm = controls.transferConfirming(typed(), now);
        boolean removeConfirm = controls.removeConfirming(typed(), now);
        place(x, y, half, right, actionHeight, "INVITE", () -> invite(typed(), controls.selectedRole()), CREW_ACCENT);
        place(x + half + buttonGap, y, half, right, actionHeight, removeConfirm ? "CONFIRM" : "REMOVE",
                () -> removeClick(typed()), DANGER_ACCENT);
        y += actionHeight + (dense ? 1 : compact ? 2 : 3);
        place(x, y, half, right, actionHeight, transferConfirm ? "CANCEL" : "WITHDRAW", () -> withdraw(typed()),
                0xFF61B8D7);
        place(x + half + buttonGap, y, half, right, actionHeight, transferConfirm ? "CONFIRM" : "TRANSFER",
                () -> transfer(typed()), transferConfirm ? DANGER_ACCENT : 0xFFFFC266);
        y += actionHeight + (dense ? 1 : compact ? 2 : 3);
        place(x, y, width, right, actionHeight, "LEAVE SHIP", () -> CrewClientNetworking.act(controls.leave()),
                DANGER_ACCENT);
        int contentBottom = y + controlsScrollOffset + actionHeight;
        controlsMaxScroll = Math.max(0, contentBottom - controlsClip.bottom());
        controlsScrollOffset = Math.min(controlsScrollOffset, controlsMaxScroll);
        if (name != null) {
            boolean fieldVisible = name.getY() >= controlsClip.y()
                    && name.getY() + name.getHeight() <= controlsClip.bottom();
            name.visible = fieldVisible;
            if (!fieldVisible) {
                name.setFocused(false);
            }
        }
        graphics.enableScissor(controlsClip.x(), controlsClip.y(), controlsClip.right(), controlsClip.bottom());
        try {
            for (Button button : buttons) {
                if (controlsClip.contains(button.x + button.width / 2.0, button.y + button.height / 2.0)) {
                    HoloChrome.key(graphics, font, button.x, button.y, button.width, button.height,
                            Component.literal(button.label), true, button.contains(mouseX, mouseY), button.accentRgb);
                }
            }
        } finally {
            graphics.disableScissor();
        }
        if (controlsMaxScroll > 0) {
            int trackX = card.right() - 5;
            int trackHeight = controlsClip.height();
            int contentHeight = trackHeight + controlsMaxScroll;
            int thumbHeight = Math.max(10, trackHeight * trackHeight / contentHeight);
            int thumbTravel = Math.max(0, trackHeight - thumbHeight);
            int thumbY = controlsClip.y() + thumbTravel * controlsScrollOffset / controlsMaxScroll;
            graphics.fill(trackX, controlsClip.y(), trackX + 1, controlsClip.bottom(), 0x443B91A4);
            graphics.fill(trackX - 1, thumbY, trackX + 2, thumbY + thumbHeight, 0xFF65CBE6);
        }
    }

    private void drawPolicyButtons(GuiGraphics graphics, Font font, int mouseX, int mouseY) {
        graphics.enableScissor(policyBounds.x(), policyBounds.y(), policyBounds.right(), policyBounds.bottom());
        try {
            for (Button button : buttons) {
                if (policyBounds.contains(button.x + button.width / 2.0, button.y + button.height / 2.0)) {
                    HoloChrome.key(graphics, font, button.x, button.y, button.width, button.height,
                            Component.literal(button.label), true, button.contains(mouseX, mouseY), button.accentRgb);
                }
            }
        } finally {
            graphics.disableScissor();
        }
    }

    private List<RosterRow> rosterRows() {
        String text = CrewClientState.roster();
        if (!text.equals(parsedRosterText)) {
            parsedRosterText = text;
            rosterRows = parseRoster(text);
            scrollOffset = 0;
        }
        return rosterRows;
    }

    private static List<RosterRow> parseRoster(String roster) {
        List<RosterRow> rows = new ArrayList<>();
        if (roster == null || roster.isBlank()) {
            return rows;
        }
        boolean crewSection = false;
        boolean unassigned = false;
        for (String raw : roster.split("\\n")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("You are not a member")) {
                unassigned = true;
                rows.add(new RosterRow(RowKind.EMPTY, "NO SHIP ASSIGNMENT", "", ""));
                rows.add(new RosterRow(RowKind.EMPTY, line, "", ""));
            } else if (line.equals("Crew of this ship:")) {
                crewSection = true;
                rows.add(new RosterRow(RowKind.SECTION, "Assigned crew", "", ""));
            } else if (line.startsWith("Invited ")) {
                String[] parts = line.substring("Invited ".length()).split("\\s+", 2);
                rows.add(new RosterRow(RowKind.INVITE, parts[0], parts.length > 1 ? parts[1].toUpperCase() : "",
                        "PENDING"));
            } else if (line.matches("^\\d+\\. ship .*")) {
                String ship = line.replaceFirst("^\\d+\\. ", "");
                boolean selected = ship.endsWith("(this one)");
                String clean = ship.replace(" (this one)", "");
                String[] parts = clean.split("\\s+");
                String shipName = parts.length > 1 ? "SHIP " + parts[1] : "SHIP";
                String role = parts.length > 2 ? parts[2].toUpperCase() : "";
                rows.add(new RosterRow(RowKind.SHIP, shipName, role, selected ? "THIS SHIP" : "OWNED"));
            } else if (crewSection) {
                String[] parts = line.split("\\s+");
                if (parts.length >= 3) {
                    String status = parts[parts.length - 1].toUpperCase();
                    String role = parts[parts.length - 2].toUpperCase();
                    String member = String.join(" ", java.util.Arrays.copyOf(parts, parts.length - 2));
                    rows.add(new RosterRow(RowKind.MEMBER, member, role, status));
                } else {
                    rows.add(new RosterRow(RowKind.MEMBER, line, "", ""));
                }
            } else {
                rows.add(new RosterRow(RowKind.EMPTY, line, "", ""));
            }
        }
        int firstInvite = indexOf(rows, RowKind.INVITE);
        if (!unassigned && rows.stream().noneMatch(row -> row.kind == RowKind.MEMBER)) {
            int crewHeading = indexOf(rows, RowKind.SECTION, "Assigned crew");
            if (crewHeading < 0) {
                int at = firstInvite < 0 ? rows.size() : firstInvite;
                rows.add(at++, new RosterRow(RowKind.SECTION, "Assigned crew", "", ""));
                rows.add(at, new RosterRow(RowKind.EMPTY,
                        "No crew members yet. Invite someone to join this ship.", "", ""));
            } else {
                rows.add(crewHeading + 1, new RosterRow(RowKind.EMPTY,
                        "No crew members yet. Invite someone to join this ship.", "", ""));
            }
        }
        firstInvite = indexOf(rows, RowKind.INVITE);
        if (firstInvite >= 0) {
            rows.add(firstInvite, new RosterRow(RowKind.SECTION, "Pending invitations", "", ""));
        }
        return List.copyOf(rows);
    }

    private static int indexOf(List<RosterRow> rows, RowKind kind) {
        for (int index = 0; index < rows.size(); index++) {
            if (rows.get(index).kind == kind) {
                return index;
            }
        }
        return -1;
    }

    private static int indexOf(List<RosterRow> rows, RowKind kind, String name) {
        for (int index = 0; index < rows.size(); index++) {
            RosterRow row = rows.get(index);
            if (row.kind == kind && row.name.equals(name)) {
                return index;
            }
        }
        return -1;
    }

    private int memberCount() {
        return (int) rosterRows().stream().filter(row -> row.kind == RowKind.MEMBER).count();
    }

    boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (rosterClip.contains(mouseX, mouseY) && maxScroll > 0) {
            scrollOffset = Math.max(0, Math.min(maxScroll, scrollOffset - (int) Math.signum(delta) * 3));
            return true;
        }
        if (controlsClip.contains(mouseX, mouseY) && controlsMaxScroll > 0) {
            controlsScrollOffset = Math.max(0,
                    Math.min(controlsMaxScroll, controlsScrollOffset - (int) Math.signum(delta) * 12));
            return true;
        }
        return false;
    }

    boolean fieldFocused() {
        return name != null && name.visible && name.isFocused();
    }

    /**
     * @return whether a button took the click
     */
    boolean mouseClicked(double mouseX, double mouseY) {
        boolean insideControl = controlsClip.contains(mouseX, mouseY);
        boolean insidePolicy = policyBounds.contains(mouseX, mouseY);
        if (!insideControl && !insidePolicy) {
            return false;
        }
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
    private int place(int at, int y, int width, int right, int height, String label, Runnable press, int accentRgb) {
        int room = right - at;
        if (room < 26) {
            return at;
        }
        int used = Math.min(width, room);
        buttons.add(new Button(at, y, used, height, label, accentRgb, press));
        return at + used + 2;
    }

    private enum RowKind {
        SECTION,
        SHIP,
        MEMBER,
        INVITE,
        EMPTY
    }

    private record RosterRow(RowKind kind, String name, String role, String status) {
    }

    private record Button(int x, int y, int width, int height, String label, int accentRgb, Runnable press) {
        boolean contains(double px, double py) {
            return px >= x && px < x + width && py >= y && py < y + height;
        }
    }

    /**
     * Minecraft 1.20.1's {@link EditBox} has no public height setter ({@code AbstractWidget.setHeight} arrived later),
     * so the field this page lays out at three densities is resized through the protected field instead.
     */
    private static final class SizedEditBox extends EditBox {

        SizedEditBox(Font font, int x, int y, int width, int height, Component message) {
            super(font, x, y, width, height, message);
        }

        void resize(int newHeight) {
            this.height = newHeight;
        }
    }

    void controls(java.util.List<Focus> targets) {
        for (Button key : buttons) {
            Focus bounds = new Focus(key.x, key.y, key.width, key.height);
            if (controlsClip.contains(bounds.cx(), bounds.cy()) || policyBounds.contains(bounds.cx(), bounds.cy())) {
                targets.add(bounds);
            }
        }
    }
}
