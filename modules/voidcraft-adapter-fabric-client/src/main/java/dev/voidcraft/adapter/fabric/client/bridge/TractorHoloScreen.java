package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.gamepad.FocusSurface;
import dev.voidcraft.client.gamepad.Focus;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import dev.voidcraft.adapter.fabric.bridge.OperationsConsoleMenu;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertClientState;
import dev.voidcraft.adapter.fabric.client.alert.ShipAlertDrawing;
import dev.voidcraft.adapter.fabric.client.bridge.TractorHoloPage.Hit;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorLive;
import dev.voidcraft.client.alert.ShipAlertPresentation;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.client.tactical.holo.HoloLayout.Box;
import java.util.Optional;
import java.util.OptionalLong;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.entity.player.Inventory;
import org.lwjgl.glfw.GLFW;

/**
 * The Tractor console over the whole window: the page is {@link TractorHoloPage}'s, what a seat picks and orders is
 * {@link TractorConsoleDesk}'s, and the live picture is {@link TractorLive}'s. This class only joins them to the
 * window, the mouse and the keyboard.
 */
final class TractorHoloScreen extends AbstractContainerScreen<OperationsConsoleMenu> implements FocusSurface {

    private static final long BOOT_MS = 700;
    /** How long a newly told refusal glows. */
    private static final long REFUSED_MS = 700;

    private final TractorConsoleSource source;
    private final TractorConsoleDesk desk = new TractorConsoleDesk();
    private final ShipAlertPresentation alerts = new ShipAlertPresentation();
    private final long opened = Util.getMillis();
    private HoloLayout window;
    private TractorConsoleView view = TractorConsoleView.NO_SIGNAL;
    /** The newest refusal this page has shown, and when it was told. */
    private int refusal = -1;
    private long refused = opened - REFUSED_MS;

    TractorHoloScreen(OperationsConsoleMenu menu, Inventory inventory, TractorConsoleSource source) {
        super(menu, inventory, TractorConsoleWords.say("title"));
        this.source = source;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        this.imageWidth = width;
        this.imageHeight = height;
        super.init();
        long glass = minecraft.getWindow().getWindow();
        desk.alreadyDown(code -> InputConstants.isKeyDown(glass, code));
    }

    private double units() {
        return minecraft.getWindow().getGuiScale() / window.unit();
    }

    private int shown() {
        return TractorConsoleLayout.of(window).tilesShown();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (minecraft == null) {
            return;
        }
        Window glass = minecraft.getWindow();
        window = HoloLayout.of(glass.getWidth(), glass.getHeight(), glass.getGuiScale());
        TractorConsoleLayout at = TractorConsoleLayout.of(window);
        view = desk.arrange(source.view(desk.group(), desk.emitter()), at.tilesShown());
        if (view.refusal().isPresent() && view.refusalCount() != refusal) {
            refusal = view.refusalCount();
            refused = Util.getMillis();
        }
        graphics.fill(0, 0, width, height, 0xFF02070D);
        graphics.flush();
        if (desk.full() && picture(graphics, new Box(0, 0, window.width(), window.height()))) {
            return;
        }
        AccessibilityConfig config = AccessibilityHolder.get();
        HoloPen pen = new HoloPen(graphics, font, window.unit(), glass.getGuiScale());
        double x = mouseX * units();
        double y = mouseY * units();
        long now = Util.getMillis();
        graphics.pose().pushPose();
        float scale = (float) (1.0 / units());
        graphics.pose().scale(scale, scale, 1.0f);
        try {
            pen.alpha = config.motionReduced() ? 1.0 : Math.min(1.0, (now - opened) / (double) BOOT_MS);
            HoloInk ink = HoloInk.of(pen);
            double flash = Math.max(0.0, 1.0 - (now - refused) / (double) REFUSED_MS);
            TractorHoloPage.draw(ink, window, view, (now - opened) / 1000.0, flash * flash, config.motionReduced(),
                    x, y);
            ShipAlertPresentation.Row alert = newestAlert(config);
            if (alert != null) {
                TractorHoloPage.alert(ink, window, ShipAlertDrawing.rowText(alert), alert.colorArgb() & 0xFFFFFF);
            }
            pen.flushText();
        } finally {
            pen.reset();
            graphics.pose().popPose();
        }
        if (!desk.full()) {
            // Over the page's glass, inside its corner marks.
            Box screen = at.screen();
            picture(graphics, new Box(screen.x() + 1, screen.y() + 1, screen.w() - 2, screen.h() - 2));
        }
        Optional<Hit> under = TractorHoloPage.at(window, view, x, y);
        under.ifPresent(hit -> graphics.renderComponentTooltip(font, TractorConsoleWords.tip(hit, view), mouseX,
                mouseY));
    }

    private ShipAlertPresentation.Row newestAlert(AccessibilityConfig config) {
        return minecraft.player == null ? null : ClientShips.engine().shipCarrying(minecraft.player)
                .flatMap(ship -> ShipAlertClientState.display(ship, 1))
                .map(shown -> alerts.frame(shown, config, ShipAlertClientState.tick()).rows())
                .filter(rows -> !rows.isEmpty()).map(rows -> rows.get(0)).orElse(null);
    }

    /** The beam as the films' cameras see it. @return whether there is a picture */
    private boolean picture(GuiGraphics graphics, Box box) {
        OptionalLong ship = source.ship();
        OptionalLong target = source.target(view);
        if (!view.watching() || ship.isEmpty() || target.isEmpty()) {
            TractorLive.leave();
            return false;
        }
        double gui = 1.0 / units();
        int x = (int) Math.round(box.x() * gui);
        int y = (int) Math.round(box.y() * gui);
        int wide = (int) Math.round(box.right() * gui) - x;
        int high = (int) Math.round(box.bottom() * gui) - y;
        if (!TractorLive.ask(ship.getAsLong(), target.getAsLong(), wide, high)) {
            return false;
        }
        TractorLive.draw(graphics, x, y, wide, high);
        graphics.flush();
        return true;
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        // Everything is drawn by render: this console has no slots and no panel texture.
    }

    private void take(Hit hit) {
        desk.take(hit, view, shown()).ifPresent(order -> source.order(order, view));
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (window != null && button == GLFW.GLFW_MOUSE_BUTTON_LEFT && !desk.back()) {
            TractorHoloPage.at(window, view, mouseX * units(), mouseY * units()).ifPresent(this::take);
        }
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (window == null) {
            return super.keyPressed(keyCode, scanCode, modifiers);
        }
        boolean first = desk.pressed(keyCode);
        if (keyCode == GLFW.GLFW_KEY_ESCAPE && desk.back()) {
            return true;
        }
        Optional<Hit> hit = desk.key(keyCode, Screen.hasShiftDown(), view, shown());
        if (hit.isPresent()) {
            if (first || TractorConsoleDesk.repeats(hit.get())) {
                take(hit.get());
            }
            return true;
        }
        return first || keyCode == GLFW.GLFW_KEY_ESCAPE ? super.keyPressed(keyCode, scanCode, modifiers) : true;
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        desk.released(keyCode);
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    @Override
    protected void updateNarratedWidget(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, title);
        output.add(NarratedElementType.HINT, TractorConsoleWords.narration(view));
    }

    @Override
    public void removed() {
        TractorLive.leave();
        super.removed();
    }

    @Override
    public void controls(java.util.List<Focus> targets) {
        if (window == null || view == null) {
            return;
        }
        var at = TractorConsoleLayout.of(window);
        for (var key : view.live()) {
            targets.add(guiBox(at.key(key)));
        }
        if (!view.signal()) {
            return;
        }
        for (var level : TractorConsoleView.Level.values()) {
            targets.add(guiBox(at.level(level)));
        }
        if (view.tiles().size() > at.tilesShown()) {
            targets.add(guiBox(at.pager()));
        }
        for (int i = 0; i < at.tilesShown() && i + TractorHoloPage.firstTile(at, view) < view.tiles().size(); i++) {
            targets.add(guiBox(at.tile(i)));
        }
        for (int i = 0; i < at.rowsShown() && i + TractorHoloPage.firstRow(at, view) < view.groups().size(); i++) {
            targets.add(guiBox(at.row(i)));
        }
        for (var blip : view.blips()) {
            double[] p = TractorMap.place(TractorMap.field(at.map()), view, blip);
            targets.add(guiBox(new Box((int) p[0] - 4, (int) p[1] - 4, 8, 8)));
        }
    }

    private Focus guiBox(Box box) {
        double k = 1.0 / units();
        return new Focus((int) Math.round(box.x() * k), (int) Math.round(box.y() * k),
                (int) Math.round(box.w() * k), (int) Math.round(box.h() * k));
    }
}
