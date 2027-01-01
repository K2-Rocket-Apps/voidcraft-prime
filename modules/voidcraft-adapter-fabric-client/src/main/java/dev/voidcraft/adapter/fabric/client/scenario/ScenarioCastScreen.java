package dev.voidcraft.adapter.fabric.client.scenario;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.devcommand.ScenarioCastMenu;
import dev.voidcraft.adapter.fabric.devcommand.ScenarioCastSession;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Inventory;

/**
 * The cast picker (ADR-0138), as a hangar: on the left the parts the scenario casts, each with the ship that plays it;
 * on the right a picture of the chosen part's ship and what is said of her, and under it every ship that can play that
 * part, the one it was written for first; and Launch and Cancel. A choice is sent to the server as it is made, and the
 * server's own record of the cast is what is shown and what Launch starts.
 *
 * <p>The pictures are {@code textures/gui/ship/<id>.png}, drawn from each hull's own blocks by
 * {@code scripts/render-ship-pictures.py}. A ship without one is shown by her initial.
 */
public final class ScenarioCastScreen extends AbstractContainerScreen<ScenarioCastMenu> {

    private static final int MOST_WIDE = 440;
    private static final int MOST_HIGH = 252;
    private static final int HEADER = 34;
    private static final int FOOTER = 28;
    private static final int PART = 27;
    private static final int TILE = 47;
    private static final int GAP = 4;
    private static final int PICTURE_WIDE = 160;
    private static final int PICTURE_HIGH = 90;
    private static final int TEXT = 0xFFE8F1F8;
    private static final int DIM = 0xFF9FB3C2;
    /** The colour of the choice; everything else is the consoles' own light. */
    private static final int CHOSEN = 0xFFB02E;

    private final Map<String, Optional<ResourceLocation>> pictures = new HashMap<>();
    private final List<ShipTile> tiles = new ArrayList<>();
    /** What each part is set to: the server's word, or the choice just made here until the server's word changes. */
    private final int[] chosen;
    private final int[] lastSynced;
    private int part;
    private int firstRow;
    private int columns = 1;
    private int rowsShown = 1;

    public ScenarioCastScreen(ScenarioCastMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
        this.chosen = new int[menu.roles().size()];
        this.lastSynced = new int[menu.roles().size()];
    }

    private int partsWide() {
        return imageWidth * 32 / 100;
    }

    private int shipsLeft() {
        return leftPos + 8 + partsWide() + 6;
    }

    private int shipsWide() {
        return imageWidth - 22 - partsWide();
    }

    private int heroHigh() {
        return Mth.clamp((imageHeight - HEADER - FOOTER) * 45 / 100, 50, PICTURE_HIGH);
    }

    @Override
    protected void init() {
        this.imageWidth = Math.min(MOST_WIDE, width - 8);
        int parts = HEADER + menu.roles().size() * PART + FOOTER;
        this.imageHeight = Math.min(Math.max(MOST_HIGH, parts), height - 6);
        super.init();
        for (int i = 0; i < chosen.length; i++) {
            lastSynced[i] = menu.selected(i);
            chosen[i] = lastSynced[i];
        }
        part = Mth.clamp(part, 0, Math.max(0, chosen.length - 1));
        for (int i = 0; i < chosen.length; i++) {
            addRenderableWidget(new PartTab(i, leftPos + 8, topPos + HEADER + i * PART, partsWide(), PART - 3));
        }
        int footer = topPos + imageHeight - 23;
        addRenderableWidget(HoloButton.holo(Component.translatable("gui.cancel"),
                pressed -> press(ScenarioCastSession.CANCEL_BUTTON)).bounds(leftPos + 8, footer, 80, 18).build());
        addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.scenario_cast.launch"),
                pressed -> press(ScenarioCastSession.LAUNCH_BUTTON)).bounds(leftPos + imageWidth - 8 - 110, footer, 110,
                18).accent(CHOSEN).build());
        showPart(part);
    }

    /** Lays out the ships that can play a part, with the one that does in view. */
    private void showPart(int next) {
        part = next;
        tiles.forEach(this::removeWidget);
        tiles.clear();
        if (menu.roles().isEmpty()) {
            return;
        }
        int options = menu.roles().get(part).options().size();
        int high = imageHeight - HEADER - FOOTER - heroHigh() - 6;
        columns = Math.max(1, (shipsWide() - 5 + GAP) / (66 + GAP));
        rowsShown = Math.max(1, (high + GAP) / (TILE + GAP));
        int wide = (shipsWide() - 5 - (columns - 1) * GAP) / columns;
        for (int i = 0; i < options; i++) {
            tiles.add(addRenderableWidget(new ShipTile(i, wide)));
        }
        firstRow = 0;
        reveal(chosen[part]);
    }

    private int rows() {
        return (tiles.size() + columns - 1) / columns;
    }

    private void reveal(int option) {
        int row = option / columns;
        scrollTo(row < firstRow ? row : row >= firstRow + rowsShown ? row - rowsShown + 1 : firstRow);
    }

    private void scrollTo(int row) {
        firstRow = Mth.clamp(row, 0, Math.max(0, rows() - rowsShown));
        int top = topPos + HEADER + heroHigh() + 6;
        for (int i = 0; i < tiles.size(); i++) {
            int at = i / columns - firstRow;
            ShipTile tile = tiles.get(i);
            tile.setX(shipsLeft() + i % columns * (tile.getWidth() + GAP));
            tile.setY(top + at * (TILE + GAP));
            tile.shown = at >= 0 && at < rowsShown;
        }
    }

    private void choose(int option) {
        chosen[part] = option;
        press(ScenarioCastSession.selectButton(part, option));
    }

    private void press(int id) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, id);
        }
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        for (int i = 0; i < chosen.length; i++) {
            int synced = menu.selected(i);
            if (synced != lastSynced[i]) {
                lastSynced[i] = synced;
                chosen[i] = synced;
            }
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (rows() > rowsShown && amount != 0.0) {
            scrollTo(firstRow - (int) Math.signum(amount));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, amount);
    }

    private ScenarioCastMenu.Option ship(int role) {
        List<ScenarioCastMenu.Option> options = menu.roles().get(role).options();
        return options.get(Mth.clamp(chosen[role], 0, options.size() - 1));
    }

    private Optional<ResourceLocation> picture(String id) {
        return pictures.computeIfAbsent(id, key -> Optional.ofNullable(ResourceLocation.tryBuild("voidcraft",
                "textures/gui/ship/" + key + ".png")).filter(at -> Minecraft.getInstance().getResourceManager()
                        .getResource(at).isPresent()));
    }

    /** Draws a ship in a box, whole and in proportion, or her initial when there is no picture of her. */
    private void drawShip(GuiGraphics graphics, ScenarioCastMenu.Option ship, int x, int y, int wide, int high,
            float light) {
        Optional<ResourceLocation> picture = picture(ship.id());
        if (picture.isEmpty()) {
            graphics.drawCenteredString(font, ship.name().isEmpty() ? "?" : ship.name().substring(0, 1), x + wide / 2,
                    y + high / 2 - 4, HoloChrome.argb((int) (255 * light), HoloChrome.CYAN));
            return;
        }
        int w = Math.min(wide, high * PICTURE_WIDE / PICTURE_HIGH);
        int h = w * PICTURE_HIGH / PICTURE_WIDE;
        RenderSystem.enableBlend();
        graphics.setColor(light, light, light, 1.0f);
        graphics.blit(picture.get(), x + (wide - w) / 2, y + (high - h) / 2, w, h, 0.0f, 0.0f, PICTURE_WIDE,
                PICTURE_HIGH, PICTURE_WIDE, PICTURE_HIGH);
        graphics.setColor(1.0f, 1.0f, 1.0f, 1.0f);
    }

    /** One line of text at four fifths of its size, cut to fit. */
    private void small(GuiGraphics graphics, Component text, int x, int y, int wide, int argb) {
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0.0f);
        graphics.pose().scale(0.8f, 0.8f, 1.0f);
        graphics.drawString(font, ConsoleChrome.fit(font, text, wide * 5 / 4), 0, 0, argb, false);
        graphics.pose().popPose();
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        HoloChrome.panel(graphics, leftPos, topPos, imageWidth, imageHeight,
                HoloChrome.argb(0xFF, HoloChrome.CYAN), true);
        HoloChrome.glowText(graphics, font, Component.literal(font.plainSubstrByWidth(menu.title()
                .toUpperCase(Locale.ROOT), imageWidth - 20)), leftPos + 10, topPos + 8, TEXT);
        small(graphics, Component.translatable("screen.voidcraft.scenario_cast.hint"), leftPos + 10, topPos + 24,
                imageWidth - 20, DIM);
        if (menu.roles().isEmpty()) {
            return;
        }
        hero(graphics, shipsLeft(), topPos + HEADER, shipsWide(), heroHigh());
        if (rows() > rowsShown) {
            int x = shipsLeft() + shipsWide() - 2;
            int top = topPos + HEADER + heroHigh() + 6;
            int high = rowsShown * (TILE + GAP) - GAP;
            int thumb = Math.max(8, high * rowsShown / rows());
            int at = (high - thumb) * firstRow / (rows() - rowsShown);
            graphics.fill(x, top, x + 2, top + high, HoloChrome.argb(0x30, HoloChrome.CYAN));
            graphics.fill(x, top + at, x + 2, top + at + thumb, HoloChrome.argb(0xE0, HoloChrome.CYAN));
        }
    }

    /** The ship that plays the chosen part: her picture over a plot of light, her name and what is said of her. */
    private void hero(GuiGraphics graphics, int x, int y, int wide, int high) {
        ScenarioCastMenu.Option ship = ship(part);
        HoloChrome.card(graphics, font, x, y, wide, high, null, CHOSEN);
        int across = Math.min(wide * 52 / 100, high * PICTURE_WIDE / PICTURE_HIGH);
        int deck = y + high * 3 / 4;
        for (int i = 0; i < 4; i++) {
            int inset = 6 + i * across / 12;
            graphics.fill(x + inset, deck + i * 3 - 6, x + across - inset, deck + i * 3 - 5,
                    HoloChrome.argb(0x38 - i * 0x0A, HoloChrome.CYAN));
        }
        drawShip(graphics, ship, x + 3, y + 3, across - 4, high - 6, 1.0f);
        int left = x + across + 4;
        int room = wide - across - 10;
        small(graphics, Component.literal(menu.roles().get(part).label().toUpperCase(Locale.ROOT)), left, y + 6, room,
                HoloChrome.argb(0xFF, HoloChrome.CYAN));
        graphics.drawString(font, ConsoleChrome.fit(font, Component.literal(ship.name()), room), left, y + 15,
                HoloChrome.argb(0xFF, HoloChrome.hot(CHOSEN, 0.25)), false);
        List<FormattedCharSequence> lines = font.split(Component.literal(ship.description()), room * 5 / 4);
        graphics.pose().pushPose();
        graphics.pose().translate(left, y + 27, 0.0f);
        graphics.pose().scale(0.8f, 0.8f, 1.0f);
        int fits = (high - 31) * 5 / 4 / 9;
        for (int line = 0; line < Math.min(fits, lines.size()); line++) {
            graphics.drawString(font, lines.get(line), 0, line * 9, DIM, false);
        }
        graphics.pose().popPose();
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // Drawn in renderBg.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    /** One part of the scenario and the ship that plays it. */
    private final class PartTab extends AbstractButton {
        private final int role;

        private PartTab(int role, int x, int y, int wide, int high) {
            super(x, y, wide, high, Component.literal(menu.roles().get(role).label()));
            this.role = role;
        }

        @Override
        public void onPress() {
            showPart(role);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            boolean on = role == part;
            int accent = on ? CHOSEN : HoloChrome.CYAN;
            HoloChrome.key(graphics, font, getX(), getY(), getWidth(), getHeight(), Component.empty(), true,
                    on || isHoveredOrFocused(), accent);
            int across = getHeight() * PICTURE_WIDE / PICTURE_HIGH;
            int room = getWidth() - across - 12;
            ScenarioCastMenu.Option ship = ship(role);
            small(graphics, Component.literal(menu.roles().get(role).label().toUpperCase(Locale.ROOT)), getX() + 7,
                    getY() + 4, room, HoloChrome.argb(0xFF, HoloChrome.hot(accent, 0.3)));
            small(graphics, Component.literal(ship.name()), getX() + 7, getY() + 13, room, TEXT);
            drawShip(graphics, ship, getX() + getWidth() - across - 3, getY() + 1, across, getHeight() - 2,
                    on ? 1.0f : 0.75f);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }

    /** One ship that can play the chosen part. */
    private final class ShipTile extends AbstractButton {
        private final int option;
        private boolean shown;

        private ShipTile(int option, int wide) {
            super(0, 0, wide, TILE, name(option));
            this.option = option;
        }

        @Override
        public void onPress() {
            choose(option);
        }

        @Override
        public void setFocused(boolean focused) {
            super.setFocused(focused);
            if (focused && !shown) {
                reveal(option);
            }
        }

        @Override
        protected boolean clicked(double mouseX, double mouseY) {
            return shown && super.clicked(mouseX, mouseY);
        }

        @Override
        public boolean isMouseOver(double mouseX, double mouseY) {
            return shown && super.isMouseOver(mouseX, mouseY);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            if (!shown) {
                return;
            }
            boolean on = option == chosen[part];
            boolean lit = on || isHoveredOrFocused();
            ScenarioCastMenu.Option ship = menu.roles().get(part).options().get(option);
            HoloChrome.card(graphics, font, getX(), getY(), getWidth(), getHeight(), null, on ? CHOSEN
                    : HoloChrome.CYAN);
            if (lit) {
                graphics.fill(getX() + 1, getY() + 4, getX() + getWidth() - 1, getY() + getHeight() - 4,
                        HoloChrome.argb(0x24, on ? CHOSEN : HoloChrome.CYAN));
                HoloChrome.outline(graphics, getX(), getY(), getWidth(), getHeight(), 4,
                        HoloChrome.argb(0xFF, on ? CHOSEN : HoloChrome.CYAN));
            }
            drawShip(graphics, ship, getX() + 3, getY() + 2, getWidth() - 6, getHeight() - 14, lit ? 1.0f : 0.8f);
            small(graphics, Component.literal(ship.name()), getX() + 5, getY() + getHeight() - 10, getWidth() - 9,
                    on ? HoloChrome.argb(0xFF, HoloChrome.hot(CHOSEN, 0.3)) : TEXT);
            if (option == 0) {
                // The ship the part was written for.
                graphics.fill(getX() + getWidth() - 8, getY() + 5, getX() + getWidth() - 5, getY() + 8,
                        HoloChrome.argb(0xFF, HoloChrome.hot(HoloChrome.CYAN, 0.5)));
            }
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }

    private Component name(int option) {
        ScenarioCastMenu.Option ship = menu.roles().get(part).options().get(option);
        return option == 0 ? Component.translatable("screen.voidcraft.scenario_cast.default", ship.name())
                : Component.literal(ship.name());
    }
}
