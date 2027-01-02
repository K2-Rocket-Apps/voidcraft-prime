package dev.voidcraft.adapter.fabric.client.warp;

import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleButton;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloDraw;
import dev.voidcraft.adapter.fabric.client.warp.WarpChaseView.Join;
import dev.voidcraft.adapter.fabric.client.warp.WarpChaseView.Row;
import dev.voidcraft.adapter.fabric.client.warp.WarpChaseView.Side;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.joml.Matrix4f;

/**
 * The Helm's chase page (ADR-0187): the ships in warp her scanner reads, a picture of the chosen one's lane with where
 * you would be on her, which side to come out on, and SLIPSTREAM. Opened from the warp panel, and like it, it shows the
 * server's last word and sends typed orders; it reckons nothing.
 */
public final class WarpChaseScreen extends Screen {

    private static final int MOST_WIDE = 430;
    private static final int MOST_HIGH = 272;
    private static final int HEADER = 28;
    private static final int LIST_WIDE = 142;
    private static final int ROW = 33;
    private static final int LANE_HIGH = 92;
    private static final int YOU = 0xFFB347;
    private static final int HER = 0x4DA6FF;
    private static final int GOOD = 0x7DFF9A;
    private static final int BAD = 0xFF5A4A;
    private static final int[] DRIVES = {0xFFB347, 0xFF5AD8, 0x4FE0FF};
    private static final String[] DRIVE_KEYS = {"normal", "transwarp", "riptide"};
    private static final int TEXT = 0xFFE8EEF4;
    private static final int DIM = 0xFFA3B1BE;

    private final Screen console;
    private final Supplier<WarpChaseView> source;
    private final boolean flies;
    private final Consumer<String> orders;
    private final List<Contact> contacts = new ArrayList<>();
    private final List<Approach> approaches = new ArrayList<>();
    private int left;
    private int top;
    private int panelWidth;
    private int panelHeight;
    private int first;
    private int chosen = -1;
    private Side side = Side.BEHIND;
    private Button go;

    /**
     * @param console the screen to return to
     * @param source the server's last word
     * @param flies whether the console it was opened from may give SLIPSTREAM
     * @param orders sends a typed warp order, without its slash and {@code warp}
     */
    public WarpChaseScreen(Screen console, Supplier<WarpChaseView> source, boolean flies,
            Consumer<String> orders) {
        super(Component.translatable("voidcraft.warp.chase.title"));
        this.console = console;
        this.source = source;
        this.flies = flies;
        this.orders = orders;
    }

    private Row row() {
        List<Row> rows = source.get().rows();
        for (Row row : rows) {
            if (row.handle() == chosen) {
                return row;
            }
        }
        return null;
    }

    private boolean chasing() {
        Join join = source.get().join();
        return join == Join.PURSUING || join == Join.BREAKING_IN || join == Join.IN_BUBBLE;
    }

    private int laneLeft() {
        return left + 8 + LIST_WIDE + 6;
    }

    private int laneWide() {
        return panelWidth - LIST_WIDE - 22;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(MOST_WIDE, width - 8);
        panelHeight = Math.min(MOST_HIGH, height - 6);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        WarpChaseView view = source.get();
        if (view.chased() >= 0) {
            chosen = view.chased();
            side = view.side();
        }
        addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.warp.panel.close"),
                pressed -> onClose()).bounds(left + panelWidth - 54, top + 7, 46, 15).build());
        int wide = (laneWide() - 8) / 3;
        int y = top + panelHeight - 27 - 50;
        approaches.clear();
        for (Side at : Side.values()) {
            approaches.add(addRenderableWidget(new Approach(at, laneLeft() + at.ordinal() * (wide + 4), y, wide, 44)));
        }
        go = addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.warp.chase.slipstream"),
                pressed -> press()).bounds(laneLeft(), top + panelHeight - 27, laneWide(), 19).accent(YOU).build());
        layOut();
    }

    private void press() {
        if (chasing()) {
            orders.accept("slipstream cancel");
        } else if (row() != null) {
            orders.accept("slipstream " + chosen + " " + side.name().toLowerCase(Locale.ROOT));
        }
    }

    private int shownRows() {
        return Math.max(1, (panelHeight - HEADER - 8) / ROW);
    }

    private void layOut() {
        contacts.forEach(this::removeWidget);
        contacts.clear();
        List<Row> rows = source.get().rows();
        if (row() == null && !rows.isEmpty()) {
            chosen = rows.get(0).handle();
        }
        first = Mth.clamp(first, 0, Math.max(0, rows.size() - shownRows()));
        for (int i = first; i < Math.min(rows.size(), first + shownRows()); i++) {
            contacts.add(addRenderableWidget(new Contact(rows.get(i), left + 8, top + HEADER + (i - first) * ROW,
                    LIST_WIDE, ROW - 3)));
        }
    }

    @Override
    public void tick() {
        List<Row> rows = source.get().rows();
        boolean same = row() != null || rows.isEmpty();
        int shown = Math.min(shownRows(), rows.size() - Math.min(first, rows.size()));
        same &= contacts.size() == shown;
        for (int i = 0; same && i < contacts.size(); i++) {
            Row now = rows.get(first + i);
            same = contacts.get(i).row.handle() == now.handle();
            if (same) {
                contacts.get(i).show(now);
            }
        }
        if (!same) {
            layOut();
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (source.get().rows().size() > shownRows() && amount != 0.0) {
            first -= (int) Math.signum(amount);
            layOut();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, amount);
    }

    private void small(GuiGraphics graphics, Component text, int x, int y, int wide, int argb) {
        WarpPanelScreen.small(graphics, font, text, x, y, wide, argb);
    }

    private static String clock(int ticks) {
        int seconds = Math.max(0, ticks) / 20;
        return seconds / 60 + ":" + String.format(Locale.ROOT, "%02d", seconds % 60);
    }

    private static boolean still() {
        return AccessibilityHolder.get().motionReduced();
    }

    private static double seconds() {
        return System.nanoTime() / 1.0e9 % 1000.0;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        WarpChaseView view = source.get();
        Row row = row();
        boolean breaking = view.join() == Join.BREAKING_IN;
        HoloChrome.panel(graphics, left, top, panelWidth, panelHeight,
                HoloChrome.argb(0xFF, breaking ? BAD : HoloChrome.CYAN), true);
        HoloChrome.glowText(graphics, font, title, left + 10, top + 10, TEXT);
        int pill = left + 20 + font.width(title);
        int hue = switch (view.join()) {
            case NONE -> HoloChrome.CYAN;
            case PURSUING -> YOU;
            case BREAKING_IN, FAILED -> BAD;
            case IN_BUBBLE -> GOOD;
        };
        HoloChrome.pill(graphics, font, pill, top + 9, left + panelWidth - 60 - pill, view.join() == Join.IN_BUBBLE
                ? Component.translatable("voidcraft.warp.chase.join.in_bubble", view.mates(), view.cap())
                : Component.translatable("voidcraft.warp.chase.join." + view.join().name().toLowerCase(Locale.ROOT)),
                HoloChrome.argb(0xFF, hue));
        go.setMessage(Component.translatable(chasing() ? "voidcraft.warp.chase.cancel"
                : "voidcraft.warp.chase.slipstream"));
        go.active = flies && (chasing() ? view.join() == Join.PURSUING : row != null && row.chance().mayOrder());
        for (Approach way : approaches) {
            way.visible = row != null;
            way.active = flies && row != null && !chasing();
        }
        if (row == null) {
            nothing(graphics);
        } else {
            lane(graphics, row, view);
            words(graphics, row);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void nothing(GuiGraphics graphics) {
        HoloChrome.card(graphics, font, laneLeft(), top + HEADER, laneWide(), LANE_HIGH, null, HoloChrome.CYAN);
        int y = top + HEADER + 30;
        for (FormattedCharSequence line : font.split(Component.translatable("voidcraft.warp.chase.nothing"),
                laneWide() - 30)) {
            graphics.drawCenteredString(font, line, laneLeft() + laneWide() / 2, y, DIM);
            y += 11;
        }
    }

    /**
     * Her lane from one end to the other, seen from the side: her in her bubble where she is, you behind her, and the
     * place you would be on her. Light streams past, faster for her factor.
     */
    private void lane(GuiGraphics graphics, Row row, WarpChaseView view) {
        int x = laneLeft();
        int y = top + HEADER;
        int wide = laneWide();
        HoloChrome.card(graphics, font, x, y, wide, LANE_HIGH, null, HoloChrome.CYAN);
        double from = x + 16;
        double run = wide - 32;
        double mid = y + 45;
        double her = from + run * row.progressPermille() / 1000.0;
        double meet = from + run * row.chance().permille() / 1000.0;
        boolean can = row.chance().possible() && view.join() != Join.IN_BUBBLE;
        double now = still() ? 0.0 : seconds();
        int own = row.drive() >= 0 && row.drive() < DRIVES.length ? DRIVES[row.drive()] : HER;
        graphics.flush();
        Matrix4f pose = graphics.pose().last().pose();
        try {
            HoloDraw.additive();
            BufferBuilder buffer = HoloDraw.begin();
            for (int i = 0; i < 26; i++) {
                double seed = fract(Math.sin(i * 91.7 + 3.1) * 4375.5);
                double high = fract(Math.sin(i * 47.3 + 7.7) * 2713.3);
                double speed = (30.0 + 60.0 * seed) * (0.6 + 0.15 * Math.max(1, row.factor()));
                double at = x + wide - 3 - (fract(seed * 7.0 + now * speed / wide) * (wide - 6));
                double tail = Math.min(x + wide - 3, at + 6 + 16 * seed);
                double level = y + 6 + high * (LANE_HIGH - 30);
                HoloDraw.line(buffer, pose, at, level, tail, level, 0.35, HoloDraw.argb(0.10 + 0.22 * seed, 0x9CC8FF),
                        HoloDraw.argb(0.0, 0x9CC8FF));
            }
            HoloDraw.line(buffer, pose, from, mid, from + run, mid, 0.5, HoloDraw.argb(0.45, own));
            HoloDraw.line(buffer, pose, from, mid, her, mid, 1.1, HoloDraw.argb(0.0, own), HoloDraw.argb(0.8, own));
            HoloDraw.circle(buffer, pose, from, mid, 2.2, 0.5, HoloDraw.argb(0.7, HoloChrome.CYAN));
            HoloDraw.circle(buffer, pose, from + run, mid, 2.2, 0.5, HoloDraw.argb(0.7, HoloChrome.CYAN));
            if (can) {
                // Where you are on her: the stretch you both have to go, and the meeting.
                HoloDraw.line(buffer, pose, her, mid, meet, mid, 0.8, HoloDraw.argb(0.55, GOOD));
                double beat = 0.75 + 0.25 * Math.sin(now * 5.0);
                HoloDraw.glow(buffer, pose, meet, mid, 11, HoloDraw.argb(0.55 * beat, GOOD), HoloDraw.argb(0.0, GOOD));
                HoloDraw.diamond(buffer, pose, meet, mid, 3.4, HoloDraw.argb(1.0, HoloChrome.hot(GOOD, 0.4)));
                HoloDraw.line(buffer, pose, meet, mid + 5, meet, mid + 15, 0.4, HoloDraw.argb(0.8, GOOD),
                        HoloDraw.argb(0.1, GOOD));
            }
            boolean inside = view.join() == Join.IN_BUBBLE;
            double yours = Math.max(from + 4, her - (inside ? 8 : 34 - 6 * Math.sin(now * 0.8)));
            double rise = inside ? side == Side.ABOVE ? -6 : side == Side.BELOW ? 6 : 0 : 0;
            bubble(buffer, pose, her, mid, inside ? 17 : 11, HER, now);
            ship(buffer, pose, her, mid, 5.5, HoloChrome.hot(HER, 0.5));
            if (!inside) {
                bubble(buffer, pose, yours, mid + rise, 8, YOU, now + 3);
            }
            ship(buffer, pose, yours, mid + rise, 4.2, HoloChrome.hot(YOU, 0.4));
            HoloDraw.end();
        } finally {
            HoloDraw.restore();
        }
        Component to = row.to().isEmpty() ? Component.translatable("voidcraft.warp.chase.lane.unknown")
                : Component.translatable("voidcraft.warp.chase.lane.to", row.to());
        small(graphics, to, x + 8, y + 7, wide - 16, DIM);
        if (row.etaTicks() >= 0) {
            Component eta = Component.translatable("voidcraft.warp.chase.eta", clock(row.etaTicks()));
            small(graphics, eta, x + wide - 8 - font.width(eta) * 4 / 5, y + 7, wide / 2, DIM);
        }
        if (can) {
            Component at = Component.translatable("voidcraft.warp.chase.meet", clock(row.chance().ticks()),
                    row.chance().permille() / 10);
            int half = font.width(at) / 2;
            int cx = Mth.clamp((int) meet, x + 8 + half, x + wide - 8 - half);
            graphics.drawString(font, at, cx - half, y + 63, HoloChrome.argb(0xFF, HoloChrome.hot(GOOD, 0.35)), false);
        }
        Component you = row.chance().yours() == 0 ? Component.translatable("voidcraft.warp.chase.factor.you.unknown")
                : Component.translatable("voidcraft.warp.chase.factor.you", row.chance().yours());
        int factor = row.chance().hers() == 0 ? row.factor() : row.chance().hers();
        Component them = factor == 0 ? Component.translatable("voidcraft.warp.chase.factor.unknown")
                : row.top() > 0 ? Component.translatable("voidcraft.warp.chase.factor.her.top", factor, row.top())
                : Component.translatable("voidcraft.warp.chase.factor.her", factor);
        small(graphics, you, x + 8, y + LANE_HIGH - 13, wide / 2, HoloChrome.argb(0xFF, YOU));
        small(graphics, them, x + wide - 8 - font.width(them) * 4 / 5, y + LANE_HIGH - 13, wide / 2,
                HoloChrome.argb(0xFF, HoloChrome.hot(HER, 0.3)));
    }

    /** Between the lane and the sides: why not and what to do about it, or what is being chosen. */
    private void words(GuiGraphics graphics, Row row) {
        int y = top + HEADER + LANE_HIGH + 5;
        int room = laneWide() - 4;
        int bottom = top + panelHeight - 27 - 52;
        if (!flies) {
            lines(graphics, Component.translatable("voidcraft.warp.chase.seat"), y, bottom, room, DIM);
        } else if (!chasing() && unreckoned(row)) {
            lines(graphics, Component.translatable("voidcraft.warp.chase.unreckoned"), y, bottom, room, DIM);
        } else if (!row.chance().possible() && !chasing()) {
            y = lines(graphics, Component.literal(row.chance().why()), y, bottom, room,
                    HoloChrome.argb(0xFF, HoloChrome.hot(BAD, 0.25)));
            if (!row.chance().fix().isEmpty()) {
                lines(graphics, Component.translatable("voidcraft.warp.chase.fix", row.chance().fix()), y, bottom, room,
                        TEXT);
            }
        } else if (!chasing() && y + 9 <= bottom) {
            small(graphics, Component.translatable("voidcraft.warp.chase.side"), laneLeft() + 2, y + 2, room, DIM);
        }
    }

    /** @return where the next line goes */
    private int lines(GuiGraphics graphics, Component text, int y, int bottom, int room, int argb) {
        return y + 9 * WarpPanelScreen.wrapped(graphics, font, text, laneLeft() + 2, y, room,
                Math.max(0, (bottom - y) / 9), argb);
    }

    /** Whether nothing has been reckoned for her yet: she is still forming her field, or neither is in her lane. */
    private static boolean unreckoned(Row row) {
        return !row.chance().possible() && row.chance().why().isEmpty();
    }

    private static Component chance(Row row) {
        return Component.translatable(row.chance().possible() ? "voidcraft.warp.chase.can"
                : unreckoned(row) ? "voidcraft.warp.chase.wait" : "voidcraft.warp.chase.cannot");
    }

    private static void bubble(BufferBuilder buffer, Matrix4f pose, double x, double y, double r, int hue, double now) {
        HoloDraw.glow(buffer, pose, x, y, r * 1.5, HoloDraw.argb(0.16, hue), HoloDraw.argb(0.0, hue));
        for (int i = 0; i < 28; i++) {
            double a = Math.PI * 2 * i / 28;
            double b = Math.PI * 2 * (i + 1) / 28;
            double light = 0.55 + 0.35 * Math.sin(a * 3 + now * 2);
            HoloDraw.line(buffer, pose, x + Math.cos(a) * r * 1.35, y + Math.sin(a) * r * 0.8,
                    x + Math.cos(b) * r * 1.35, y + Math.sin(b) * r * 0.8, 0.5, HoloDraw.argb(light, hue));
        }
    }

    /** A small ship seen from the side, bow to the right. */
    private static void ship(BufferBuilder buffer, Matrix4f pose, double x, double y, double r, int hue) {
        int argb = HoloDraw.argb(1.0, hue);
        HoloDraw.line(buffer, pose, x - r, y, x + r, y, r * 0.17, argb);
        HoloDraw.line(buffer, pose, x - r * 0.1, y - r * 0.18, x + r * 0.75, y - r * 0.06, r * 0.13, argb);
        HoloDraw.line(buffer, pose, x - r * 1.05, y - r * 0.42, x - r * 0.2, y - r * 0.42, r * 0.10, argb);
        HoloDraw.line(buffer, pose, x - r * 0.65, y - r * 0.42, x - r * 0.45, y, r * 0.08, argb);
        HoloDraw.glow(buffer, pose, x - r * 1.1, y - r * 0.2, r * 0.7, HoloDraw.argb(0.7, hue),
                HoloDraw.argb(0.0, hue));
    }

    private static double fract(double v) {
        return v - Math.floor(v);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        return WarpCamera.keyPressed(keyCode, scanCode) || super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(console);
        }
    }

    private static Component drive(Row row) {
        return Component.translatable(row.drive() < 0 || row.drive() >= DRIVE_KEYS.length ? "voidcraft.warp.chase.drive"
                : "voidcraft.warp.chase.drive." + DRIVE_KEYS[row.drive()]);
    }

    /** One ship in warp. */
    private final class Contact extends AbstractButton {
        private Row row;

        private Contact(Row row, int x, int y, int wide, int high) {
            super(x, y, wide, high, Component.literal(row.label()));
            show(row);
        }

        private void show(Row next) {
            row = next;
            setMessage(Component.literal(next.label()).append(", ").append(drive(next)).append(", ").append(
                    chance(next)));
        }

        @Override
        public void onPress() {
            if (!chasing()) {
                chosen = row.handle();
            }
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            boolean on = row.handle() == chosen;
            int hue = on ? YOU : HoloChrome.CYAN;
            HoloChrome.key(graphics, font, getX(), getY(), getWidth(), getHeight(), Component.empty(), true,
                    on || isHoveredOrFocused(), hue);
            int own = row.drive() >= 0 && row.drive() < DRIVES.length ? DRIVES[row.drive()] : 0x9FB3C2;
            int room = getWidth() - 14;
            Component chance = chance(row);
            int tag = font.width(chance) * 4 / 5;
            graphics.drawString(font, ConsoleChrome.fit(font, Component.literal(row.label()), room - tag - 4),
                    getX() + 7, getY() + 4, TEXT, false);
            small(graphics, chance, getX() + getWidth() - 6 - tag, getY() + 5, tag + 4, HoloChrome.argb(0xFF,
                    HoloChrome.hot(row.chance().possible() ? GOOD : unreckoned(row) ? HoloChrome.CYAN : BAD, 0.25)));
            Component how = row.factor() == 0 ? drive(row) : drive(row).copy().append(" "
                    + row.factor());
            small(graphics, row.wakeAgeTicks() > 0 ? how.copy().append("  ").append(Component.translatable(
                    "voidcraft.warp.chase.wake", clock(row.wakeAgeTicks()))) : how, getX() + 7, getY() + 16, room,
                    HoloChrome.argb(0xFF, HoloChrome.hot(own, 0.25)));
            int bar = getY() + getHeight() - 4;
            graphics.fill(getX() + 7, bar, getX() + 7 + room, bar + 1, HoloChrome.argb(0x38, own));
            graphics.fill(getX() + 7, bar, getX() + 7 + room * row.progressPermille() / 1000, bar + 1,
                    HoloChrome.argb(0xE0, own));
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }

    /** One way in: her bubble, and you coming through its wall on that side. */
    private final class Approach extends AbstractButton {
        private final Side at;

        private Approach(Side at, int x, int y, int wide, int high) {
            super(x, y, wide, high, Component.translatable("voidcraft.warp.chase.side."
                    + at.name().toLowerCase(Locale.ROOT)));
            this.at = at;
        }

        @Override
        public void onPress() {
            if (!chasing()) {
                side = at;
            }
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            boolean on = side == at;
            boolean lit = on || active && isHoveredOrFocused();
            HoloChrome.key(graphics, font, getX(), getY(), getWidth(), getHeight(), Component.empty(), on || active,
                    lit, on ? YOU : HoloChrome.CYAN);
            double cx = getX() + getWidth() * 0.56;
            double cy = getY() + 17;
            double now = still() ? 0.0 : seconds();
            double in = still() || !lit ? 0.35 : fract(now * 0.6);
            double dx = at == Side.BEHIND ? -1 : -0.34;
            double dy = at == Side.ABOVE ? -1 : at == Side.BELOW ? 1 : 0;
            double far = at == Side.BEHIND ? 33 - 14 * in : 17 - 9 * in;
            graphics.flush();
            Matrix4f pose = graphics.pose().last().pose();
            try {
                HoloDraw.additive();
                BufferBuilder buffer = HoloDraw.begin();
                bubble(buffer, pose, cx, cy, 13, HER, now);
                ship(buffer, pose, cx, cy, 6, HoloChrome.hot(HER, 0.5));
                double wallX = cx + dx * (at == Side.BEHIND ? 17 : 14);
                double wallY = cy + dy * 9.5;
                HoloDraw.glow(buffer, pose, wallX, wallY, 6, HoloDraw.argb(lit ? 0.9 : 0.45, 0xFF8024),
                        HoloDraw.argb(0.0, 0xFF8024));
                ship(buffer, pose, cx + dx * far, cy + dy * far * 0.8, 4.4, HoloChrome.hot(YOU, 0.35));
                HoloDraw.end();
            } finally {
                HoloDraw.restore();
            }
            Component name = getMessage();
            small(graphics, name, getX() + getWidth() / 2 - font.width(name) * 2 / 5, getY() + getHeight() - 10,
                    getWidth(), on ? HoloChrome.argb(0xFF, HoloChrome.hot(YOU, 0.4)) : active ? TEXT : DIM);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }
}
