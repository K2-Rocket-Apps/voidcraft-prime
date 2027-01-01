package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.adapter.fabric.client.gamepad.FocusSurface;
import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleButton;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.client.bridge.EngineeringConsoleLayout.Rect;
import dev.voidcraft.client.warp.WarpPanelLayout;
import dev.voidcraft.client.warp.WarpVisuals;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;

/**
 * The warp drive's panel (Issue #43, ADR-0171 D9), opened over the Helm's, Engineering's or the Captain's console as
 * the star map is: the console's menu, seat and lease stay where they are on the server. It shows the crew's record of
 * the drive (lane, state, field, coil heat, the lane run, every check with its reason) and gives the orders that
 * console may give. Each key sends {@code /warp <order>}, the typed order, so a press and a typed line are one path;
 * the station pipeline and the warp runtime decide both. Nothing here predicts: every figure is the last record's.
 *
 * <p>ADR-0185: a tile for each drive, showing what it does to space, and a key for each factor from 1 to 9. A drive
 * with no working core and a factor past her coils' reach say so and cannot be pressed.
 *
 * <p>ADR-0171 Amendment 5: the panel also shows the emergency override (whether it is authorised, how many coils
 * work, what it overrides or would, and what physical limit still stops her), and the Captain's and the Helm's panels
 * carry the EMERGENCY WARP key. It must be held for {@link #HOLD_NANOS}, so it is never pressed by accident; letting go
 * sooner cancels it. It sends {@code /warp emergency}, and the server decides whether this seat may give it.</p>
 */
public final class WarpPanelScreen extends Screen implements FocusSurface {

    /** How long the EMERGENCY WARP key must be held. */
    static final long HOLD_NANOS = 2_000_000_000L;
    private static final int CYAN = 0x7FE6FF;
    private static final int AMBER = 0xFFC24D;
    private static final int RED = 0xFF5A5A;
    private static final int GREEN = 0x7DFF9A;
    private static final int TEXT = 0xFFE4EEF4;
    private static final int DIM = 0xFF93A5B2;
    /** The hue of each drive, in {@code Warp.Kind} order: its light in the Movie. */
    private static final int[] HUES = {0x8FC8FF, 0xFF47D9, 0x3FA9FF};
    /** The tear in Riptide's water, and the lit edge of Transwarp's blocks. */
    private static final int TORN = 0xFF8F33;
    private static final int BURST = 0xFFD6FA;
    private static final List<Warp.Intent> WAYS =
            List.of(Warp.Intent.NORMAL, Warp.Intent.TRANSWARP, Warp.Intent.RIPTIDE);

    /** Which console the panel was opened from, so only that console's orders are offered. */
    public enum From { HELM, ENGINEERING, CAPTAIN }

    private final Screen console;
    private final From from;
    private WarpPanelLayout layout = WarpPanelLayout.of(300, WAYS.size(), 6);
    private int left;
    private int top;
    private ConsoleButton scanner;
    private ConsoleButton chase;
    private ConsoleButton survey;
    private long holdStart = -1;
    private long sentAt = Long.MIN_VALUE;

    /**
     * @param console the console screen to return to
     * @param from which console it is
     */
    public WarpPanelScreen(Screen console, From from) {
        super(Component.translatable("voidcraft.warp.panel.title"));
        this.console = console;
        this.from = from;
    }

    private List<Warp.Intent> orders() {
        return switch (from) {
            case HELM -> List.of(Warp.Intent.ARM, Warp.Intent.ENGAGE, Warp.Intent.ABORT, Warp.Intent.RESUME,
                    Warp.Intent.RETURN, Warp.Intent.CONFIRM);
            case ENGINEERING -> List.of(Warp.Intent.CONFIRM, Warp.Intent.ABORT);
            // The Captain may engage only an emergency warp they authorised; the server refuses anything else.
            case CAPTAIN -> List.of(Warp.Intent.CONFIRM, Warp.Intent.ENGAGE, Warp.Intent.ABORT);
        };
    }

    @Override
    protected void init() {
        List<Warp.Intent> orders = orders();
        layout = WarpPanelLayout.of(height, WAYS.size(), orders.size());
        left = (width - WarpPanelLayout.WIDTH) / 2;
        top = (height - layout.height()) / 2;
        for (int i = 0; i < WAYS.size(); i++) {
            addRenderableWidget(new DriveTile(layout.drives().get(i), WAYS.get(i)));
        }
        for (int i = 0; i < WarpPanelLayout.FACTORS; i++) {
            addRenderableWidget(new FactorKey(layout.factors().get(i), i + 1));
        }
        for (int i = 0; i < orders.size(); i++) {
            Warp.Intent intent = orders.get(i);
            Rect at = layout.orders().get(i);
            addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.warp.panel." + intent.word()),
                    b -> order(intent.word())).bounds(left + at.x(), top + at.y(), at.width(), at.height())
                    .accent(intent == Warp.Intent.ENGAGE ? GREEN : intent == Warp.Intent.ABORT ? RED : CYAN).build());
        }
        Rect back = layout.back();
        addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.warp.panel.close"), b -> onClose())
                .bounds(left + back.x(), top + back.y(), back.width(), back.height()).accent(CYAN).build());
        // ADR-0186: what her warp scanner reads, and INTERCEPT.
        Rect scan = layout.scanner();
        scanner = addRenderableWidget(ConsoleButton.command(scannerName(), b -> {
            if (minecraft != null) {
                minecraft.setScreen(new WarpScannerScreen(this, flies()));
            }
        }).bounds(left + scan.x(), top + scan.y(), scan.width(), scan.height()).accent(CYAN)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.warp.panel.scanner.tooltip"))).build());
        // ADR-0187: the ships in warp she could catch, and SLIPSTREAM, which only the Helm gives.
        Rect hunt = layout.chase();
        chase = addRenderableWidget(ConsoleButton.command(chaseName(), b -> {
            if (minecraft != null) {
                minecraft.setScreen(new WarpChaseScreen(this, WarpChaseClient::chase, from == From.HELM, this::order));
            }
        }).bounds(left + hunt.x(), top + hunt.y(), hunt.width(), hunt.height()).accent(CYAN)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.warp.panel.chase.tooltip"))).build());
        // ADR-0193: what her instruments read at the end of the lane while she is in warp.
        Rect ahead = layout.survey();
        survey = addRenderableWidget(ConsoleButton.command(WarpSurveyScreen.keyName(), b -> {
            if (minecraft != null) {
                minecraft.setScreen(new WarpSurveyScreen(this));
            }
        }).bounds(left + ahead.x(), top + ahead.y(), ahead.width(), ahead.height()).accent(CYAN)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.warp.panel.survey.tooltip"))).build());
    }

    /** The chase's key says how it stands while there is one. */
    private static Component chaseName() {
        return Component.translatable(switch (WarpChaseClient.chase().join()) {
            case NONE, FAILED -> "voidcraft.warp.panel.chase";
            case PURSUING -> "voidcraft.warp.panel.chase.pursuing";
            case BREAKING_IN -> "voidcraft.warp.panel.chase.breaking_in";
            case IN_BUBBLE -> "voidcraft.warp.panel.chase.in_bubble";
        });
    }

    /** The scanner's key says how many fields are forming near her, so a crew at this panel need not go and look. */
    private static Component scannerName() {
        int fields = WarpScanView.current().rows().size();
        return fields == 0 ? Component.translatable("voidcraft.warp.panel.scanner")
                : Component.translatable("voidcraft.warp.panel.scanner.fields", fields);
    }

    /** Engineering confirms or drops her out; which way and how fast she goes is the Helm's and the Captain's. */
    private boolean flies() {
        return from != From.ENGINEERING;
    }

    /** Whether the drive may still be changed: once the field is being made it is that drive's field. */
    private static boolean settled(Warp.Progress p) {
        return !p.state().busy() && !p.state().inWarp();
    }

    /** Whether the factor may be changed now: not while she goes in or comes out. */
    private static boolean dials(Warp.Progress p) {
        return switch (p.state()) {
            case ENGAGING, DROPPING_OUT, ARRIVING, RECOVERING, QUARANTINED -> false;
            default -> true;
        };
    }

    private void order(String words) {
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.connection.sendCommand("warp " + words);
        }
    }

    private boolean overHold(double mouseX, double mouseY) {
        Rect key = layout.hold();
        return flies() && mouseX >= left + key.x() && mouseX < left + key.right() && mouseY >= top + key.y()
                && mouseY < top + key.bottom();
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && overHold(mouseX, mouseY)) {
            holdStart = System.nanoTime();
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button == 0 && holdStart >= 0) {
            holdStart = -1;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private void small(GuiGraphics graphics, Component text, int x, int y, int wide, int argb) {
        small(graphics, font, text, x, y, wide, argb);
    }

    private void wrapped(GuiGraphics graphics, Component text, int x, int y, int wide, int most, int argb) {
        wrapped(graphics, font, text, x, y, wide, most, argb);
    }

    /** One line of text at four fifths of its size, cut to fit. */
    static void small(GuiGraphics graphics, Font font, Component text, int x, int y, int wide, int argb) {
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0.0f);
        graphics.pose().scale(0.8f, 0.8f, 1.0f);
        graphics.drawString(font, ConsoleChrome.fit(font, text, wide * 5 / 4), 0, 0, argb, false);
        graphics.pose().popPose();
    }

    private void smallCentred(GuiGraphics graphics, Component text, int centre, int y, int wide, int argb) {
        int shown = Math.min(wide, font.width(text) * 4 / 5);
        small(graphics, text, centre - shown / 2, y, wide, argb);
    }

    /** Text at four fifths of its size, on as many lines as it needs, up to the most. Tells how many it took. */
    static int wrapped(GuiGraphics graphics, Font font, Component text, int x, int y, int wide, int most, int argb) {
        List<FormattedCharSequence> lines = font.split(text, wide * 5 / 4);
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0.0f);
        graphics.pose().scale(0.8f, 0.8f, 1.0f);
        int shown = Math.min(most, lines.size());
        for (int i = 0; i < shown; i++) {
            graphics.drawString(font, lines.get(i), 0, i * 11, argb, false);
        }
        graphics.pose().popPose();
        return shown;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        scanner.setMessage(scannerName());
        chase.setMessage(chaseName());
        survey.setMessage(WarpSurveyScreen.keyName());
        WarpVisuals visuals = WarpClient.visuals();
        Warp.Progress p = visuals.current();
        int hue = p.state() == Warp.State.DROPPING_OUT || p.refusal() != Warp.Refusal.NONE ? RED
                : p.state() == Warp.State.TRANSIT || p.state() == Warp.State.READY ? HUES[p.kind().ordinal()]
                : settled(p) ? CYAN : AMBER;
        HoloChrome.panel(graphics, left, top, WarpPanelLayout.WIDTH, layout.height(), HoloChrome.argb(0xFF, hue), true);
        HoloChrome.glowText(graphics, font, title, left + 10, top + 9, HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.4)));
        factorName(graphics, p);
        int words = top + layout.wordsY();
        int inner = WarpPanelLayout.WIDTH - 2 * WarpPanelLayout.EDGE;
        int x = left + WarpPanelLayout.EDGE + 2;
        if (p.state() == Warp.State.IDLE && p.request() == 0) {
            wrapped(graphics, Component.translatable("voidcraft.warp.panel.idle"), x, words + 4, inner - 4,
                    (layout.emergency().y() - layout.wordsY() - 6) / 9, TEXT);
        } else {
            graphics.drawString(font, ConsoleChrome.fit(font, Component.literal(visuals.headline()), inner - 4), x,
                    words, HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.35)), false);
            small(graphics, Component.literal(visuals.detail()), x, words + 12, inner - 4, TEXT);
            gauges(graphics, p);
            checks(graphics, p);
        }
        emergency(graphics, p, mouseX, mouseY);
        super.render(graphics, mouseX, mouseY, partialTick);
        if (overHold(mouseX, mouseY) && holdStart < 0) {
            graphics.renderTooltip(font, font.split(Component.translatable("voidcraft.warp.panel.emergency.tooltip"),
                    220), mouseX, mouseY);
        }
    }

    /** Whether she is in another ship's bubble: that ship's drive carries her, at that ship's factor. */
    private static boolean riding() {
        return WarpChaseClient.chase().join() == WarpChaseView.Join.IN_BUBBLE;
    }

    private void factorName(GuiGraphics graphics, Warp.Progress p) {
        Rect first = layout.factors().get(0);
        int x = left + WarpPanelLayout.EDGE + 2;
        int y = top + first.y();
        int room = WarpPanelLayout.FACTOR_LABEL - 6;
        graphics.drawString(font, ConsoleChrome.fit(font, p.factor() == 0
                ? Component.translatable("voidcraft.warp.panel.factor.none")
                : Component.translatable("voidcraft.warp.panel.factor", p.factor()), room), x, y, TEXT, false);
        if (p.topFactor() > 0) {
            small(graphics, Component.translatable(WarpPanelWords.best(riding()), p.topFactor()), x, y + 10, room,
                    DIM);
        }
    }

    private void gauges(GuiGraphics graphics, Warp.Progress p) {
        int heat = Math.min(1000, p.coilHeatPermille());
        Component left3 = p.etaTicks() > 0 ? Component.literal(WarpVisuals.time(p.etaTicks()))
                : Component.translatable("voidcraft.console.permille_percent", p.progressPermille() / 10);
        boolean running = p.state() == Warp.State.TRANSIT;
        gauge(graphics, 0, "voidcraft.warp.panel.field", p.chargePermille(), HUES[p.kind().ordinal()],
                !running && p.etaTicks() > 0 ? left3
                        : Component.translatable("voidcraft.console.permille_percent", p.chargePermille() / 10));
        gauge(graphics, 1, "voidcraft.warp.panel.heat", heat, p.coilHeatPermille() > 800 ? RED : AMBER,
                Component.translatable("voidcraft.console.permille_percent", p.coilHeatPermille() / 10));
        gauge(graphics, 2, "voidcraft.warp.panel.lane", p.progressPermille(), GREEN, running ? left3
                : Component.translatable("voidcraft.console.permille_percent", p.progressPermille() / 10));
    }

    /** A ring that fills, what it reads in its middle and its name under it. */
    private void gauge(GuiGraphics graphics, int place, String key, int permille, int hue, Component reading) {
        Rect at = layout.gauges().get(place);
        int radius = Math.min(19, (at.height() - 13) / 2);
        int cx = left + at.x() + at.width() / 2;
        int cy = top + at.y() + radius + 1;
        HoloChrome.ring(graphics, cx, cy, radius, 4, permille, HoloChrome.argb(0xFF, hue));
        smallCentred(graphics, reading, cx, cy - 3, 2 * radius - 6, TEXT);
        smallCentred(graphics, Component.translatable(key), cx, cy + radius + 4, at.width(), DIM);
    }

    /** What stops her first, by name; what is well only counted, so the one that matters is never off the list. */
    private void checks(GuiGraphics graphics, Warp.Progress p) {
        Rect at = layout.checks();
        List<Warp.Check> failing = p.checks().stream().filter(check -> !check.passes()).toList();
        int passed = p.checks().size() - failing.size();
        HoloChrome.card(graphics, font, left + at.x(), top + at.y(), at.width(), at.height(), null,
                failing.isEmpty() ? GREEN : RED);
        int x = left + at.x() + 8;
        int y = top + at.y() + 5;
        int room = at.width() - 14;
        String words = WarpPanelWords.checks(passed, failing.size(), riding());
        MutableComponent heading = failing.isEmpty() ? Component.translatable(words, passed)
                : Component.translatable(words, failing.size(), passed);
        wrapped(graphics, heading, x, y, room, p.checks().isEmpty() ? 3 : 1, HoloChrome.argb(0xFF,
                HoloChrome.hot(failing.isEmpty() ? GREEN : RED, 0.3)));
        List<Warp.Check> listed = failing.isEmpty() ? p.checks() : failing;
        int rows = (at.height() - 16) / 9;
        int abreast = listed.size() > rows ? 2 : 1;
        for (int i = 0; i < Math.min(listed.size(), rows * abreast); i++) {
            Warp.Check check = listed.get(i);
            small(graphics, Component.literal((check.passes() ? "✔ " : "✕ ")
                    + WarpVisuals.checkLabel(check.check(), check.passes())), x + i % abreast * (room / 2),
                    y + 10 + i / abreast * 9, room / abreast - 3, check.passes() ? DIM : TEXT);
        }
    }

    /** The emergency override's box: its state, her coils, what it overrides, and the hold-to-authorise key. */
    private void emergency(GuiGraphics graphics, Warp.Progress p, int mouseX, int mouseY) {
        Rect box = layout.emergency();
        int x = left + box.x() + 8;
        int y = top + box.y();
        boolean authorised = p.emergency();
        boolean possible = p.emergencyPossible();
        int hue = authorised ? RED : possible ? AMBER : 0x6F8290;
        HoloChrome.card(graphics, font, left + box.x(), y, box.width(), box.height(), null, hue);
        Component status = authorised ? Component.translatable("voidcraft.warp.panel.emergency.active")
                : possible ? Component.translatable("voidcraft.warp.panel.emergency.possible")
                : Component.translatable("voidcraft.warp.panel.emergency.blocked", p.emergencyBlock().text());
        graphics.drawString(font, ConsoleChrome.fit(font, status, box.width() - 16), x, y + 6,
                HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.3)), false);
        int room = flies() ? layout.hold().x() - box.x() - 14 : box.width() - 16;
        int line = y + 18;
        if (p.coils() > 0) {
            small(graphics, Component.translatable("voidcraft.warp.panel.emergency.coils", p.functionalCoils(),
                    p.coils()), x, line, room, p.functionalCoils() > 0 ? TEXT : HoloChrome.argb(0xFF, RED));
            line += 9;
        }
        if (!p.overridden().isEmpty()) {
            StringBuilder text = new StringBuilder(Component.translatable(authorised
                    ? "voidcraft.warp.panel.emergency.overriding"
                    : "voidcraft.warp.panel.emergency.would_override").getString()).append(": ");
            for (int i = 0; i < p.overridden().size(); i++) {
                text.append(i == 0 ? "" : ", ").append(p.overridden().get(i).text());
            }
            small(graphics, Component.literal(text.toString()), x, line, room, HoloChrome.argb(0xFF, AMBER));
        }
        if (flies()) {
            hold(graphics, mouseX, mouseY);
        }
    }

    /** A deliberate key: hazard red, and a fill that climbs while it is held. */
    private void hold(GuiGraphics graphics, int mouseX, int mouseY) {
        long now = System.nanoTime();
        double held = holdStart < 0 ? 0 : Math.min(1, (now - holdStart) / (double) HOLD_NANOS);
        if (held >= 1) {
            holdStart = -1;
            sentAt = now;
            order(Warp.Intent.EMERGENCY.word());
        }
        Rect key = layout.hold();
        int x = left + key.x();
        int y = top + key.y();
        boolean justSent = sentAt != Long.MIN_VALUE && now - sentAt < 1_500_000_000L;
        HoloChrome.key(graphics, font, x, y, key.width(), key.height(), Component.empty(), true,
                overHold(mouseX, mouseY) || justSent, RED);
        graphics.fill(x + 2, y + 2, x + 2 + (int) ((key.width() - 4) * held), y + key.height() - 2, 0xC0C02020);
        graphics.drawCenteredString(font, Component.translatable(held > 0 ? "voidcraft.warp.panel.emergency.arm"
                : "voidcraft.warp.panel.emergency"), x + key.width() / 2, y + 5, 0xFFFFE0E0);
    }

    /** One drive: what it does to space, its name, and whether she has it and goes by it. */
    private final class DriveTile extends AbstractButton {
        private final Warp.Intent way;
        private final int hue;
        private String told = "";

        private DriveTile(Rect at, Warp.Intent way) {
            super(left + at.x(), top + at.y(), at.width(), at.height(),
                    Component.translatable("voidcraft.warp.panel.way." + way.word()));
            this.way = way;
            this.hue = HUES[way.kind().ordinal()];
        }

        @Override
        public void onPress() {
            order(way.word());
        }

        private String standing(Warp.Progress p) {
            return !p.offers(way.kind()) ? "no_core" : way.kind() == p.kind() ? "set"
                    : !settled(p) ? "locked" : "ready";
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            // The little picture alone is a few hundred dots.
            HoloChrome.batch(graphics, () -> tile(graphics));
        }

        private void tile(GuiGraphics graphics) {
            Warp.Progress p = WarpClient.visuals().current();
            String standing = standing(p);
            boolean set = standing.equals("set");
            active = flies() && standing.equals("ready");
            if (!standing.equals(told)) {
                told = standing;
                setTooltip(Tooltip.create(Component.translatable("voidcraft.warp.panel.way." + way.word() + ".tooltip")
                        .append("\n").append(Component.translatable("voidcraft.warp.panel.way.standing." + standing
                                + ".tooltip"))));
            }
            boolean lit = set || standing.equals("ready");
            HoloChrome.key(graphics, font, getX(), getY(), getWidth(), getHeight(), Component.empty(), lit,
                    set || active && isHoveredOrFocused(), hue);
            sight(graphics, way.kind(), getX() + 5, getY() + 4, getHeight() - 8, set, lit);
            int x = getX() + getHeight() + 3;
            int room = getWidth() - getHeight() - 7;
            graphics.drawString(font, ConsoleChrome.fit(font, getMessage(), room), x, getY() + 8,
                    lit ? TEXT : DIM, false);
            small(graphics, Component.translatable("voidcraft.warp.panel.way.standing." + standing), x, getY() + 20,
                    room, set ? HoloChrome.argb(0xFF, GREEN) : lit ? HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.4))
                            : DIM);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }

    /**
     * What a drive does to space, small: Warp's stars drawn out into strings, Transwarp's square way of blocks inside
     * blocks, Riptide's water going round. It runs on the drive she goes by and stands still on the others.
     */
    private static void sight(GuiGraphics graphics, Warp.Kind kind, int x, int y, int size, boolean runs, boolean lit) {
        graphics.fill(x, y, x + size, y + size, 0xFF03060C);
        double time = runs && !AccessibilityHolder.get().motionReduced() ? System.nanoTime() / 1.0e9 : 0.4;
        double cx = x + size / 2.0;
        double cy = y + size / 2.0;
        double half = size / 2.0;
        int full = lit ? 0xFF : 0x60;
        switch (kind) {
            case NORMAL -> {
                for (int i = 0; i < 14; i++) {
                    double turn = i * 2.399963;
                    double out = ((i * 0.37 + time * 0.8) % 1.0);
                    double from = 2 + out * half;
                    double to = Math.min(half * 1.35, from + 1.5 + out * 6);
                    for (double r = from; r < to; r += 0.7) {
                        dot(graphics, x, y, size, cx + Math.cos(turn) * r, cy + Math.sin(turn) * r,
                                HoloChrome.argb((int) (full * Math.min(1, 0.25 + out)), HoloChrome.hot(HUES[0], out)));
                    }
                }
            }
            case TRANSWARP -> {
                for (int ring = 3; ring >= 0; ring--) {
                    double out = (ring + time * 0.9 % 1.0) / 4.0;
                    int r = (int) Math.round(half * out * out + 1);
                    int argb = HoloChrome.argb((int) (full * (0.35 + 0.65 * out)), HoloChrome.hot(HUES[1], 1 - out));
                    if (r < half) {
                        graphics.renderOutline((int) cx - r, (int) cy - r, 2 * r, 2 * r, argb);
                    }
                }
                for (int i = 0; i < 4; i++) {
                    int bx = i % 2 == 0 ? x + 1 : x + size - 5;
                    int by = i < 2 ? y + 1 : y + size - 5;
                    graphics.fill(bx, by, bx + 4, by + 4, 0xFF0B0712);
                    graphics.renderOutline(bx, by, 4, 4, HoloChrome.argb(full, i == 1 ? BURST : HUES[1]));
                }
            }
            case RIPTIDE -> {
                for (int arm = 0; arm < 5; arm++) {
                    for (double r = 1.5; r < half; r += 0.55) {
                        double turn = arm * Math.PI * 2 / 5 + r * 0.33 - time * 2.4;
                        dot(graphics, x, y, size, cx + Math.cos(turn) * r, cy + Math.sin(turn) * r,
                                HoloChrome.argb((int) (full * (0.45 + 0.55 * r / half)),
                                        arm == 0 ? TORN : HoloChrome.hot(HUES[2], 0.6 - 0.6 * r / half)));
                    }
                }
            }
        }
    }

    private static void dot(GuiGraphics graphics, int x, int y, int size, double px, double py, int argb) {
        int at = (int) Math.floor(px);
        int down = (int) Math.floor(py);
        if (at >= x && at < x + size && down >= y && down < y + size) {
            graphics.fill(at, down, at + 1, down + 1, argb);
        }
    }

    /** One factor: a step of the dial, lit up to the one she goes at, and shut past what her coils and core reach. */
    private final class FactorKey extends AbstractButton {
        private final int factor;
        private int toldTop = -1;

        private FactorKey(Rect at, int factor) {
            super(left + at.x(), top + at.y(), at.width(), at.height(),
                    Component.translatable("voidcraft.warp.panel.factor", factor));
            this.factor = factor;
        }

        @Override
        public void onPress() {
            order("factor " + factor);
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            HoloChrome.batch(graphics, () -> step(graphics));
        }

        private void step(GuiGraphics graphics) {
            Warp.Progress p = WarpClient.visuals().current();
            boolean reach = factor <= p.topFactor();
            active = flies() && reach && dials(p);
            if (toldTop != p.topFactor()) {
                toldTop = p.topFactor();
                setTooltip(Tooltip.create(reach ? Component.translatable("voidcraft.warp.panel.factor.tooltip", factor)
                        : Component.translatable("voidcraft.warp.panel.factor.past", toldTop)));
            }
            boolean on = reach && factor <= p.factor();
            int hue = HUES[p.kind().ordinal()];
            HoloChrome.key(graphics, font, getX(), getY(), getWidth(), getHeight(), Component.empty(), reach,
                    on || active && isHoveredOrFocused(), hue);
            int high = 3 + (getHeight() - 7) * factor / WarpPanelLayout.FACTORS;
            int base = getY() + getHeight() - 2;
            graphics.fill(getX() + 3, base - high, getX() + 6, base, HoloChrome.argb(on ? 0xFF : reach ? 0x50 : 0x20,
                    HoloChrome.hot(hue, on ? 0.35 : 0)));
            Component name = Component.literal(factor == p.factor() ? factor + "◂" : reach ? factor + "" : "×");
            graphics.drawString(font, name, getX() + getWidth() / 2 - font.width(name) / 2 + 3, getY() + 5,
                    factor == p.factor() ? 0xFFFFFFFF : reach ? TEXT : DIM, false);
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(console);
        }
    }

    /** Same camera toggle as the keyboard shortcut while the panel is open. */
    public void watch() {
        WarpCamera.toggle();
    }

    /** The Warp camera's key works from the panel too: it puts the panel away and looks. */
    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (WarpCamera.keyPressed(keyCode, scanCode)) {
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void controls(java.util.List<Focus> targets) {
        if (flies()) {
            Rect key = layout.hold();
            targets.add(new Focus(left + key.x(), top + key.y(), key.width(), key.height()));
        }
    }
}
