package dev.voidcraft.adapter.fabric.client.profile;

import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.client.profile.OverlayPart;
import dev.voidcraft.client.profile.OverlaySettings;
import dev.voidcraft.client.profile.OverlayUnits;
import java.util.Locale;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.UnaryOperator;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import org.lwjgl.glfw.GLFW;

/**
 * Where the overlay is arranged: the real overlay, live, over the real game. Drag it anywhere, pull a corner or scroll
 * to size it, and pick what it shows on the card beside it. Every change shows at once; Done keeps them, Escape puts
 * everything back.
 */
final class OverlayEditor extends Screen {

    private static final int CARD = 212;
    private static final int CARD_HEIGHT = 228;
    private static final int ROW = 15;
    private static final int[] SECONDS = {5, 10, 30, 60};

    final ProfileHud owner;
    private final OverlaySettings before;
    private boolean kept;
    private boolean failed;
    private boolean moving;
    /** Which corner is being pulled: 1 for a right one plus 2 for a lower one, or -1. */
    private int corner = -1;
    private double grabX;
    private double grabY;
    private int cardX;
    private int cardY;
    private TickWidgets.Slide size;

    OverlayEditor(ProfileHud owner) {
        super(TickInk.tr("editor.title"));
        this.owner = owner;
        before = owner.settings();
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void removed() {
        if (!kept) {
            owner.preview(before);
        }
        owner.hold(false);
    }

    private void change(UnaryOperator<OverlaySettings> edit) {
        owner.preview(edit.apply(owner.settings()));
        failed = false;
    }

    @Override
    protected void init() {
        // Here and not when built: a screen this one replaces lets go of the feed in between.
        owner.hold(true);
        OverlayPainter.View view = OverlayPainter.view(owner);
        double middle = (view.box().x() + view.box().width() / 2.0) * view.factor();
        cardX = middle < width / 2.0 ? width - CARD - 10 : 10;
        cardY = Math.max(2, (height - CARD_HEIGHT) / 2);
        int left = cardX + 10;
        int inner = CARD - 20;
        int y = cardY + 32;
        for (OverlayPart part : OverlayPart.values()) {
            boolean counted = part == OverlayPart.SYSTEMS || part == OverlayPart.SHIPS || part == OverlayPart.GRAPH;
            addRenderableWidget(new TickWidgets.Toggle(left, y, counted ? inner - 62 : inner, ROW - 1,
                    TickInk.tr("part." + part.name().toLowerCase(Locale.ROOT)),
                    () -> owner.settings().shows(part), () -> change(s -> s.toggle(part))));
            switch (part) {
                case GRAPH -> stepper(left + inner, y, this::secondsStep,
                        step -> change(s -> s.graphSeconds(SECONDS[Math.floorMod(step, SECONDS.length)])));
                case SYSTEMS -> stepper(left + inner, y, () -> owner.settings().systemRows(),
                        rows -> change(s -> s.systemRows(rows)));
                case SHIPS -> stepper(left + inner, y, () -> owner.settings().shipRows(),
                        rows -> change(s -> s.shipRows(rows)));
                default -> { }
            }
            y += ROW;
        }
        y += 14;
        int half = (inner - 10) / 2;
        size = addRenderableWidget(new TickWidgets.Slide(left, y, half, 17, sizeAt(owner.settings().scale()),
                at -> TickInk.tr("editor.size", Math.round(100 * scaleAt(at))),
                at -> change(s -> s.scale(scaleAt(at)))));
        addRenderableWidget(new TickWidgets.Slide(left + half + 10, y, half, 17, owner.settings().opacity() / 100.0,
                at -> TickInk.tr("editor.opacity", Math.round(100 * at)),
                at -> change(s -> s.opacity((int) Math.round(100 * at)))));
        y += 22;
        int third = (inner - 44) / 3;
        for (OverlayUnits units : OverlayUnits.values()) {
            addRenderableWidget(new TickWidgets.Key(left + 44 + units.ordinal() * third, y, third - 2, 13,
                    () -> TickInk.tr("editor.values." + units.name().toLowerCase(Locale.ROOT)),
                    () -> owner.settings().units() == units, () -> change(s -> s.units(units))));
        }
        y += 16;
        addRenderableWidget(new TickWidgets.Toggle(left, y, inner, ROW - 1, TickInk.tr("editor.families"),
                () -> owner.settings().families(), () -> change(s -> s.families(!s.families()))));
        y += ROW;
        addRenderableWidget(new TickWidgets.Toggle(left, y, inner, ROW - 1, TickInk.tr("editor.ship_detail"),
                () -> owner.settings().shipDetail(), () -> change(s -> s.shipDetail(!s.shipDetail()))));
        y = cardY + CARD_HEIGHT - 22;
        int key = (inner - 8) / 3;
        addRenderableWidget(new TickWidgets.Key(left, y, key, 15, TickInk.tr("editor.reset"), () -> {
            change(s -> OverlaySettings.DEFAULT);
            rebuildWidgets();
        }));
        addRenderableWidget(new TickWidgets.Key(left + key + 4, y, key, 15, TickInk.tr("editor.cancel"),
                this::onClose));
        addRenderableWidget(new TickWidgets.Key(left + 2 * (key + 4), y, key, 15, () -> TickInk.tr("editor.done"),
                () -> true, this::keep));
    }

    private int secondsStep() {
        for (int i = 0; i < SECONDS.length; i++) {
            if (SECONDS[i] == owner.settings().graphSeconds()) {
                return i;
            }
        }
        return 1;
    }

    private void stepper(int right, int y, IntSupplier value, IntConsumer set) {
        addRenderableWidget(new TickWidgets.Key(right - 56, y + 1, 13, 12, TickInk.literal("-"),
                () -> set.accept(value.getAsInt() - 1)));
        addRenderableWidget(new TickWidgets.Key(right - 13, y + 1, 13, 12, TickInk.literal("+"),
                () -> set.accept(value.getAsInt() + 1)));
    }

    /** Sizes go in steps of 5%, from half to double. */
    private static double scaleAt(double position) {
        return Math.round((0.5 + 1.5 * position) * 20.0) / 20.0;
    }

    private static double sizeAt(double scale) {
        return (scale - 0.5) / 1.5;
    }

    private void keep() {
        if (owner.save(owner.settings().on(true))) {
            kept = true;
            onClose();
        } else {
            failed = true;
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partial) {
        g.fill(0, 0, width, height, 0x38040A10);
        OverlayPainter.View view = OverlayPainter.view(owner);
        if (moving || corner >= 0) {
            guides(g, view);
        }
        OverlayPainter.draw(g, owner);
        frame(g, view, moving || corner >= 0 || view.holds(mouseX, mouseY) && !onCard(mouseX, mouseY));
        HoloChrome.batch(g, () -> card(g));
        super.render(g, mouseX, mouseY, partial);
    }

    private void card(GuiGraphics g) {
        TickShapes.glass(g, cardX, cardY, CARD, CARD_HEIGHT, 7.0, 0xF2, 0x70);
        int left = cardX + 10;
        int right = cardX + CARD - 10;
        TickInk.text(g, getTitle(), left, cardY + 8, CARD - 20, TickInk.TEXT, false);
        TickInk.text(g, TickInk.tr("editor.show"), left, cardY + 22, CARD - 20, TickInk.DIM, false);
        int y = cardY + 32;
        for (OverlayPart part : OverlayPart.values()) {
            String count = switch (part) {
                case GRAPH -> TickInk.tr("editor.seconds", owner.settings().graphSeconds()).getString();
                case SYSTEMS -> Integer.toString(owner.settings().systemRows());
                case SHIPS -> Integer.toString(owner.settings().shipRows());
                default -> "";
            };
            TickInk.text(g, count, right - 28 - TickInk.font().width(count) / 2, y + 3, TickInk.TEXT, false);
            y += ROW;
        }
        TickInk.text(g, TickInk.tr("editor.look"), left, y + 3, CARD - 20, TickInk.DIM, false);
        TickInk.text(g, TickInk.tr("editor.values"), left, y + 14 + 22 + 3, 42, TickInk.SOFT, false);
        var hint = TickInk.tr(failed ? "failed" : "editor.hint");
        int below = cardY + CARD_HEIGHT + 4;
        if (failed || below + 30 < height) {
            var lines = font.split(hint, CARD - 20);
            int line = failed ? cardY + 8 : below + 5;
            if (!failed) {
                TickShapes.glass(g, cardX, below, CARD, 8 + 10 * lines.size(), 5.0, 0xD8, 0x48);
            }
            for (var wrapped : lines) {
                g.drawString(font, wrapped, left, line, failed ? TickInk.CRITICAL : TickInk.SOFT, false);
                line += 10;
            }
        }
    }

    /** The overlay's outline and the four corners it is sized by. */
    private void frame(GuiGraphics g, OverlayPainter.View view, boolean lit) {
        g.pose().pushPose();
        g.pose().scale(view.factor(), view.factor(), 1.0f);
        var box = view.box();
        int ink = TickInk.argb(lit ? 0xFF : 0x80, 0x7CC8F5);
        HoloChrome.batch(g, () -> {
            HoloChrome.outline(g, box.x() - 1, box.y() - 1, box.width() + 2, box.height() + 2, 0,
                    TickInk.argb(lit ? 0x90 : 0x40, 0x7CC8F5));
            for (int i = 0; i < 4; i++) {
                int x = (i & 1) == 0 ? box.x() - 2 : box.x() + box.width() - 3;
                int y = (i & 2) == 0 ? box.y() - 2 : box.y() + box.height() - 3;
                g.fill(x, y, x + 5, y + 5, ink);
            }
        });
        g.pose().popPose();
    }

    /** A line through every edge or middle that the overlay is lined up with. */
    private void guides(GuiGraphics g, OverlayPainter.View view) {
        var box = view.box();
        int ink = 0xC07CC8F5;
        g.pose().pushPose();
        g.pose().scale(view.factor(), view.factor(), 1.0f);
        if (box.x() <= 0) {
            g.fill(0, 0, 1, view.screenHeight(), ink);
        }
        if (box.x() + box.width() >= view.screenWidth()) {
            g.fill(view.screenWidth() - 1, 0, view.screenWidth(), view.screenHeight(), ink);
        }
        if (box.y() <= 0) {
            g.fill(0, 0, view.screenWidth(), 1, ink);
        }
        if (box.y() + box.height() >= view.screenHeight()) {
            g.fill(0, view.screenHeight() - 1, view.screenWidth(), view.screenHeight(), ink);
        }
        if (Math.abs(2 * box.x() + box.width() - view.screenWidth()) <= 1) {
            g.fill(view.screenWidth() / 2, 0, view.screenWidth() / 2 + 1, view.screenHeight(), ink);
        }
        if (Math.abs(2 * box.y() + box.height() - view.screenHeight()) <= 1) {
            g.fill(0, view.screenHeight() / 2, view.screenWidth(), view.screenHeight() / 2 + 1, ink);
        }
        g.pose().popPose();
    }

    private boolean onCard(double x, double y) {
        return x >= cardX && x < cardX + CARD && y >= cardY && y < cardY + CARD_HEIGHT;
    }

    private static int cornerAt(OverlayPainter.View view, double x, double y) {
        double px = x / view.factor();
        double py = y / view.factor();
        var box = view.box();
        for (int i = 0; i < 4; i++) {
            double cx = (i & 1) == 0 ? box.x() : box.x() + box.width();
            double cy = (i & 2) == 0 ? box.y() : box.y() + box.height();
            if (Math.abs(px - cx) <= 6 && Math.abs(py - cy) <= 6) {
                return i;
            }
        }
        return -1;
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (super.mouseClicked(x, y, button)) {
            return true;
        }
        if (button != 0 || onCard(x, y)) {
            return onCard(x, y);
        }
        setFocused(null);
        OverlayPainter.View view = OverlayPainter.view(owner);
        corner = cornerAt(view, x, y);
        if (corner >= 0) {
            return true;
        }
        if (view.holds(x, y)) {
            moving = true;
            grabX = x / view.factor() - view.box().x();
            grabY = y / view.factor() - view.box().y();
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(double x, double y, int button, double dx, double dy) {
        if (moving) {
            OverlayPainter.View view = OverlayPainter.view(owner);
            change(s -> s.moveTo((int) Math.round(x / view.factor() - grabX),
                    (int) Math.round(y / view.factor() - grabY), view.screenWidth(), view.screenHeight(),
                    view.panelWidth(), view.panelHeight()));
            return true;
        }
        if (corner >= 0) {
            pull(x, y);
            return true;
        }
        return super.mouseDragged(x, y, button, dx, dy);
    }

    /** Sizes the overlay by one corner while the opposite one stays where it is. */
    private void pull(double x, double y) {
        OverlayPainter.View view = OverlayPainter.view(owner);
        var box = view.box();
        boolean right = (corner & 1) != 0;
        boolean lower = (corner & 2) != 0;
        double fixedX = right ? box.x() : box.x() + box.width();
        double fixedY = lower ? box.y() : box.y() + box.height();
        double wide = (right ? x / view.factor() - fixedX : fixedX - x / view.factor()) / view.panelWidth();
        double high = (lower ? y / view.factor() - fixedY : fixedY - y / view.factor()) / view.panelHeight();
        resize(Math.max(wide, high), fixedX, fixedY, right, lower);
    }

    private void resize(double wanted, double fixedX, double fixedY, boolean right, boolean lower) {
        double scale = Math.max(0.5, Math.min(2.0, Math.round(wanted * 20.0) / 20.0));
        if (scale == owner.settings().scale()) {
            return;
        }
        change(s -> s.scale(scale));
        OverlayPainter.View view = OverlayPainter.view(owner);
        int left = (int) Math.round(right ? fixedX : fixedX - view.box().width());
        int top = (int) Math.round(lower ? fixedY : fixedY - view.box().height());
        change(s -> s.moveTo(left, top, view.screenWidth(), view.screenHeight(), view.panelWidth(),
                view.panelHeight()));
        size.follow(sizeAt(scale));
    }

    @Override
    public boolean mouseReleased(double x, double y, int button) {
        if (moving || corner >= 0) {
            moving = false;
            corner = -1;
            // The card steps to the other side if the overlay was left under it.
            rebuildWidgets();
            return true;
        }
        return super.mouseReleased(x, y, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double amount) {
        OverlayPainter.View view = OverlayPainter.view(owner);
        if (!onCard(x, y) && view.holds(x, y)) {
            var box = view.box();
            // Grow away from the nearer edges, so a panel in a corner stays in its corner.
            boolean right = box.x() + box.width() / 2 < view.screenWidth() / 2;
            boolean lower = box.y() + box.height() / 2 < view.screenHeight() / 2;
            resize(owner.settings().scale() + Math.signum(amount) * 0.05, right ? box.x() : box.x() + box.width(),
                    lower ? box.y() : box.y() + box.height(), right, lower);
            return true;
        }
        return super.mouseScrolled(x, y, amount);
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        int across = key == GLFW.GLFW_KEY_RIGHT ? 1 : key == GLFW.GLFW_KEY_LEFT ? -1 : 0;
        int down = key == GLFW.GLFW_KEY_DOWN ? 1 : key == GLFW.GLFW_KEY_UP ? -1 : 0;
        // A control that has the keyboard keeps its arrows.
        if ((across != 0 || down != 0) && getFocused() == null) {
            int step = hasShiftDown() ? 10 : 1;
            OverlayPainter.View view = OverlayPainter.view(owner);
            change(s -> s.nudge(across * step, down * step, view.screenWidth(), view.screenHeight(),
                    view.panelWidth(), view.panelHeight()));
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }
}
