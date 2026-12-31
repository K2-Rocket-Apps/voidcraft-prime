package dev.voidcraft.adapter.fabric.client.power;

import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.EngineeringConsoleMenu;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleButton;
import dev.voidcraft.adapter.fabric.client.bridge.ConsoleChrome;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.contract.power.PowerPanelReport;
import dev.voidcraft.contract.power.PowerPanelReport.Breaker;
import dev.voidcraft.contract.power.PowerPanelReport.Lock;
import dev.voidcraft.model.power.BreakerMover;
import dev.voidcraft.model.power.EmergencyPowerMode;
import dev.voidcraft.model.power.EmergencyPowerStatus;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;

/**
 * Engineering's power page, opened over its console as the warp panel is: the console's menu, seat and lease stay where
 * they are on the server. On the left the ship's batteries, what goes in or out of them, and the life support lock; on
 * the right every breaker as the switch it is, closed or open, which a press throws, and under them what emergency
 * power is set to do.
 *
 * <p>It shows {@link PowerPanelClient}'s latest report and nothing of its own: a pressed switch moves when the report
 * says it moved. No state is told by colour alone.
 */
public final class PowerPanelScreen extends Screen {

    private static final int MOST_WIDE = 420;
    private static final int MOST_HIGH = 236;
    private static final int HEADER = 28;
    private static final int STORES_WIDE = 136;
    private static final int STORES_HIGH = 74;
    private static final int SWITCH_HIGH = 31;
    private static final int GAP = 3;
    private static final int EMERGENCY_HIGH = 48;
    /** Engineering's own hue. */
    private static final int ACCENT = 0xFF8C28;
    private static final int LIVE = 0xFFB84A;
    private static final int OPEN = 0x8FA6B8;
    private static final int FAULT = 0xFF4A3A;
    private static final int AIR = 0x7FE0FF;
    private static final int GOOD = 0x7DFF9A;
    private static final int TEXT = 0xFFE8EEF4;
    private static final int DIM = 0xFFA5B2BD;
    /** How far an open blade stands off its contact, degrees. */
    private static final float OPEN_ANGLE = 38.0f;
    private static final float THROW_SECONDS = 0.14f;

    private final Screen console;
    private final EngineeringConsoleMenu menu;
    private final List<Switch> switches = new ArrayList<>();
    /** Where each breaker's blade is, 0 closed to 1 open, kept while the page is open, by cell: numbers can shift. */
    private final Map<BlockCell, Float> blades = new HashMap<>();
    private Button lockOff;
    private final List<Button> modeKeys = new ArrayList<>();
    private EmergencyPowerMode modeShown;
    private int left;
    private int top;
    private int panelWidth;
    private int panelHeight;
    private int firstRow;
    private int rowsShown = 1;
    private int abreast = 1;
    private long lastNanos;
    private float frameSeconds;

    /**
     * @param console the console screen to return to
     * @param menu its menu, which the reports and orders name
     */
    public PowerPanelScreen(Screen console, EngineeringConsoleMenu menu) {
        super(Component.translatable("voidcraft.engineering.panel.title"));
        this.console = console;
        this.menu = menu;
    }

    private Optional<PowerPanelReport> report() {
        return PowerPanelClient.latest(menu);
    }

    private int switchesLeft() {
        return left + 8 + STORES_WIDE + 6;
    }

    private int switchesWide() {
        return panelWidth - 8 - STORES_WIDE - 6 - 13;
    }

    private int lockTop() {
        return top + HEADER + STORES_HIGH + 5;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(MOST_WIDE, width - 8);
        panelHeight = Math.min(MOST_HIGH, height - 6);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.engineering.panel.back"),
                pressed -> onClose()).bounds(left + panelWidth - 54, top + 7, 46, 15).accent(ACCENT).build());
        lockOff = addRenderableWidget(ConsoleButton.command(
                Component.translatable("voidcraft.engineering.lock.release"), pressed -> PowerPanelClient.lockOff(menu))
                .bounds(left + 14, top + panelHeight - 27, STORES_WIDE - 12, 15).accent(FAULT)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.engineering.lock.release.tooltip"))).build());
        layOut();
        modeKeys();
    }

    /** What emergency power is set to, as the console's own status says. */
    private static EmergencyPowerMode mode(EngineeringConsoleMenu menu) {
        EmergencyPowerMode[] modes = EmergencyPowerMode.values();
        return modes[Mth.clamp(menu.status(BridgeStationBlockEntity.ENG_IDX_EMERGENCY_MODE), 0, modes.length - 1)];
    }

    private static EmergencyPowerStatus.Phase phase(EngineeringConsoleMenu menu) {
        EmergencyPowerStatus.Phase[] phases = EmergencyPowerStatus.Phase.values();
        return phases[Mth.clamp(menu.status(BridgeStationBlockEntity.ENG_IDX_EMERGENCY_PHASE), 0, phases.length - 1)];
    }

    /**
     * @param menu the console's menu
     * @return what emergency power is set to, for the console's own pill
     */
    public static Component emergencyMode(EngineeringConsoleMenu menu) {
        return Component.translatable("voidcraft.engineering.auto_mode." + mode(menu).name().toLowerCase(Locale.ROOT));
    }

    /**
     * @param menu the console's menu
     * @return whether emergency power is doing what it is set to
     */
    public static ConsoleState emergencyState(EngineeringConsoleMenu menu) {
        if (mode(menu) == EmergencyPowerMode.OFF) {
            return ConsoleState.DISABLED;
        }
        return switch (phase(menu)) {
            case NO_PATH, BUDGET_LIMIT, STALE -> ConsoleState.WARNING;
            default -> ConsoleState.NORMAL;
        };
    }

    private int emergencyTop() {
        return top + panelHeight - 9 - EMERGENCY_HIGH;
    }

    /** The four settings, the one in force marked with more than its colour. */
    private void modeKeys() {
        modeKeys.forEach(this::removeWidget);
        modeKeys.clear();
        modeShown = mode(menu);
        EmergencyPowerMode[] modes = EmergencyPowerMode.values();
        int each = (switchesWide() - 12 - 3 * GAP) / modes.length;
        for (EmergencyPowerMode mode : modes) {
            String key = "voidcraft.engineering.emergency." + mode.name().toLowerCase(Locale.ROOT);
            boolean set = mode == modeShown;
            Component label = set ? Component.literal("▶ ").append(Component.translatable(key))
                    : Component.translatable(key);
            modeKeys.add(addRenderableWidget(ConsoleButton.command(label, pressed -> {
                if (minecraft != null && minecraft.gameMode != null) {
                    minecraft.gameMode.handleInventoryButtonClick(menu.containerId,
                            BridgeStationBlockEntity.BUTTON_ENGINEERING_EMERGENCY_BASE + mode.ordinal());
                }
            }).bounds(switchesLeft() + 6 + mode.ordinal() * (each + GAP), emergencyTop() + 16, each, 15)
                    .accent(set ? GOOD : ACCENT)
                    .tooltip(Tooltip.create(Component.translatable(key + ".tooltip"))).build()));
        }
    }

    /** One switch for each breaker reported: one abreast while they all fit so, else two. */
    private void layOut() {
        switches.forEach(this::removeWidget);
        switches.clear();
        List<Breaker> breakers = report().map(PowerPanelReport::breakers).orElse(List.of());
        rowsShown = Math.max(1, (emergencyTop() - 14 - top - HEADER + GAP) / (SWITCH_HIGH + GAP));
        abreast = breakers.size() <= rowsShown ? 1 : 2;
        int wide = (switchesWide() - (abreast - 1) * GAP) / abreast;
        for (Breaker breaker : breakers) {
            switches.add(addRenderableWidget(new Switch(breaker, wide)));
        }
        scrollTo(firstRow);
    }

    private int rows() {
        return (switches.size() + abreast - 1) / abreast;
    }

    private void scrollTo(int row) {
        firstRow = Mth.clamp(row, 0, Math.max(0, rows() - rowsShown));
        for (int i = 0; i < switches.size(); i++) {
            Switch at = switches.get(i);
            int shownRow = i / abreast - firstRow;
            at.setX(switchesLeft() + i % abreast * (at.getWidth() + GAP));
            at.setY(top + HEADER + shownRow * (SWITCH_HIGH + GAP));
            at.shown = shownRow >= 0 && shownRow < rowsShown;
        }
    }

    @Override
    public void tick() {
        if (mode(menu) != modeShown) {
            modeKeys();
        }
        List<Breaker> now = report().map(PowerPanelReport::breakers).orElse(List.of());
        if (now.size() != switches.size()) {
            layOut();
            return;
        }
        for (int i = 0; i < now.size(); i++) {
            if (now.get(i).number() != switches.get(i).breaker.number()) {
                layOut();
                return;
            }
            switches.get(i).show(now.get(i));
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

    /** One line of text at four fifths of its size, cut to fit. */
    private void small(GuiGraphics graphics, Component text, int x, int y, int wide, int argb) {
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0.0f);
        graphics.pose().scale(0.8f, 0.8f, 1.0f);
        graphics.drawString(font, ConsoleChrome.fit(font, text, wide * 5 / 4), 0, 0, argb, false);
        graphics.pose().popPose();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        long nanos = System.nanoTime();
        frameSeconds = Math.min(0.1f, (nanos - lastNanos) / 1.0e9f);
        lastNanos = nanos;
        renderBackground(graphics);
        Optional<PowerPanelReport> report = report();
        boolean stale = PowerPanelClient.stale(menu);
        boolean locked = report.map(shown -> shown.lock().on()).orElse(false);
        HoloChrome.panel(graphics, left, top, panelWidth, panelHeight,
                HoloChrome.argb(0xFF, locked ? FAULT : ACCENT), true);
        HoloChrome.glowText(graphics, font, title, left + 10, top + 10, HoloChrome.argb(0xFF,
                HoloChrome.hot(ACCENT, 0.45)));
        // A key is live only on a live report, and once pressed waits for the report to answer it.
        lockOff.visible = locked;
        lockOff.active = locked && !stale && !report.get().lock().offOrdered() && !PowerPanelClient.lockWaiting();
        for (Switch at : switches) {
            at.active = !stale && !PowerPanelClient.waiting(at.breaker.number());
        }
        int pillX = left + 18 + font.width(title);
        int pillRoom = panelWidth - 54 - 26 - font.width(title);
        if (report.isEmpty() || stale) {
            HoloChrome.pill(graphics, font, pillX, top + 9, pillRoom,
                    Component.translatable("voidcraft.engineering.panel.stale"), HoloChrome.argb(0xFF, FAULT));
        }
        emergency(graphics);
        report.ifPresent(shown -> {
            stores(graphics, shown);
            lock(graphics, shown.lock());
            list(graphics, shown);
        });
        super.render(graphics, mouseX, mouseY, partialTick);
        if (report.isPresent() && stale) {
            // What is under this is the last that was heard, not what is.
            graphics.fill(left + 4, top + HEADER - 2, left + panelWidth - 4, top + panelHeight - 4, 0x90040810);
        }
    }

    /** Emergency power: what it is set to, how that is going, and what it has done. */
    private void emergency(GuiGraphics graphics) {
        int x = switchesLeft();
        int y = emergencyTop();
        ConsoleState state = emergencyState(menu);
        int hue = state == ConsoleState.DISABLED ? OPEN : state == ConsoleState.WARNING ? LIVE : GOOD;
        HoloChrome.card(graphics, font, x, y, switchesWide(), EMERGENCY_HIGH, null, hue);
        Component heading = Component.translatable("voidcraft.engineering.emergency");
        small(graphics, heading, x + 8, y + 6, switchesWide() / 2, HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.4)));
        Component doing = ConsoleChrome.fit(font, Component.translatable("voidcraft.engineering.emergency.phase."
                + phase(menu).name().toLowerCase(Locale.ROOT)), switchesWide() / 2);
        small(graphics, doing, x + switchesWide() - 8 - font.width(doing) * 4 / 5, y + 6, switchesWide() / 2, TEXT);
        small(graphics, Component.translatable("voidcraft.engineering.emergency.counts",
                menu.status(BridgeStationBlockEntity.ENG_IDX_EMERGENCY_STARVED),
                menu.status(BridgeStationBlockEntity.ENG_IDX_EMERGENCY_NETWORKS),
                menu.status(BridgeStationBlockEntity.ENG_IDX_EMERGENCY_CLOSED),
                menu.status(BridgeStationBlockEntity.ENG_IDX_EMERGENCY_OVERRIDES)), x + 8, y + 36,
                switchesWide() - 14, DIM);
    }

    /** The batteries: how full, how much, and which way it is going. */
    private void stores(GuiGraphics graphics, PowerPanelReport shown) {
        int x = left + 8;
        int y = top + HEADER;
        HoloChrome.card(graphics, font, x, y, STORES_WIDE, STORES_HIGH, null, ACCENT);
        int full = shown.capacity() == 0 ? 0 : (int) (shown.stored() * 1000.0 / shown.capacity());
        int hue = full < 150 ? FAULT : full < 400 ? LIVE : GOOD;
        int cx = x + 31;
        int cy = y + 34;
        HoloChrome.ring(graphics, cx, cy, 18, 5, full, HoloChrome.argb(0xFF, hue));
        int kept = shown.capacity() == 0 ? 0 : (int) (shown.reserve() * 1000.0 / shown.capacity());
        if (kept > 0 && kept < 1000) {
            keptMark(graphics, cx, cy, kept);
        }
        Component percent = Component.translatable("voidcraft.console.permille_percent", full / 10);
        graphics.drawString(font, percent, cx - font.width(percent) / 2, cy - 4, TEXT, false);
        int side = x + 60;
        int room = STORES_WIDE - 65;
        small(graphics, Component.translatable("voidcraft.engineering.battery"), side, y + 8, room,
                HoloChrome.argb(0xFF, HoloChrome.hot(ACCENT, 0.4)));
        graphics.drawString(font, ConsoleChrome.fit(font, Component.literal(energy(shown.stored())), room), side,
                y + 18, TEXT, false);
        small(graphics, Component.translatable("voidcraft.engineering.battery.of", energy(shown.capacity())), side,
                y + 29, room, DIM);
        int net = shown.chargeWatts() - shown.dischargeWatts();
        flow(graphics, side, y + 41, net);
        boolean atReserve = kept > 0 && full <= kept && net <= 0;
        Component moving = atReserve ? Component.translatable("voidcraft.engineering.battery.reserve")
                : net > 0 ? Component.translatable("voidcraft.engineering.battery.charge", net)
                : net < 0 ? Component.translatable("voidcraft.engineering.battery.discharge", -net)
                : Component.translatable("voidcraft.engineering.battery.idle");
        small(graphics, moving, x + 8, y + STORES_HIGH - 13, STORES_WIDE - 14, atReserve || net < 0
                ? HoloChrome.argb(0xFF, HoloChrome.hot(LIVE, 0.3)) : net > 0
                ? HoloChrome.argb(0xFF, HoloChrome.hot(GOOD, 0.3)) : DIM);
    }

    /** The mark on the battery ring where only life support may still draw: the ship goes dark there. */
    private static void keptMark(GuiGraphics graphics, int cx, int cy, int permille) {
        double turn = Math.PI * 2.0 * permille / 1000.0;
        for (int out = 12; out <= 20; out++) {
            int x = (int) Math.round(cx + Math.sin(turn) * out);
            int y = (int) Math.round(cy - Math.cos(turn) * out);
            graphics.fill(x, y, x + 1, y + 1, TEXT);
        }
    }

    /** Chevrons that run up while the batteries fill and down while they drain; still when nothing moves. */
    private void flow(GuiGraphics graphics, int x, int y, int net) {
        boolean still = AccessibilityHolder.get().motionReduced();
        int hue = net > 0 ? GOOD : net < 0 ? LIVE : OPEN;
        double run = still || net == 0 ? 0.0 : System.nanoTime() / 1.0e9 * 5.0 % 6.0;
        for (int i = 0; i < 6; i++) {
            int step = net < 0 ? 5 - i : i;
            double away = (step - run + 6.0) % 6.0;
            int alpha = net == 0 ? 0x40 : still ? 0xC0 : (int) (0x40 + 0xBF * Math.max(0.0, 1.0 - away / 3.0));
            int argb = HoloChrome.argb(alpha, hue);
            for (int row = 0; row < 3; row++) {
                int in = net < 0 ? 2 - row : row;
                graphics.fill(x + i * 9 + in, y + 2 - row, x + i * 9 + in + 2, y + 3 - row, argb);
                graphics.fill(x + i * 9 + in, y + 2 + row, x + i * 9 + in + 2, y + 3 + row, argb);
            }
        }
    }

    /** The life support lock: off, or how long the air lasts and why it is on. */
    private void lock(GuiGraphics graphics, Lock lock) {
        int x = left + 8;
        int y = lockTop();
        int high = top + panelHeight - 9 - y;
        int hue = lock.on() ? lock.recovering() ? GOOD : FAULT : AIR;
        HoloChrome.card(graphics, font, x, y, STORES_WIDE, high, null, hue);
        int room = STORES_WIDE - 14;
        small(graphics, Component.translatable("voidcraft.engineering.lock"), x + 8, y + 7, room,
                HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.4)));
        int line = y + 17;
        if (!lock.on()) {
            line = wrapped(graphics, Component.translatable(lock.offOrdered()
                    ? "voidcraft.engineering.lock.off_ordered" : "voidcraft.engineering.lock.off"), x + 8, line, room,
                    lock.offOrdered() ? HoloChrome.argb(0xFF, HoloChrome.hot(LIVE, 0.3)) : DIM, 3);
            return;
        }
        boolean calm = AccessibilityHolder.get().motionReduced();
        double beat = calm || lock.recovering() ? 1.0 : 0.75 + 0.25 * Math.sin(System.nanoTime() / 1.0e9 * 4.0);
        graphics.fill(x + 1, y + 5, x + STORES_WIDE - 1, y + high - 5, HoloChrome.argb((int) (0x22 * beat), hue));
        // UNTIMED: a plant carries the air, so no battery is feeding it.
        boolean timed = lock.secondsLeft() != Lock.UNTIMED;
        String clock = !timed ? "--:--"
                : lock.secondsLeft() / 60 + ":" + String.format(Locale.ROOT, "%02d", lock.secondsLeft() % 60);
        graphics.pose().pushPose();
        graphics.pose().translate(x + 8, line, 0.0f);
        graphics.pose().scale(2.0f, 2.0f, 1.0f);
        graphics.drawString(font, clock, 0, 0, HoloChrome.argb((int) (0xFF * beat), HoloChrome.hot(hue, 0.55)), false);
        graphics.pose().popPose();
        int beside = x + 14 + font.width(clock) * 2;
        small(graphics, Component.translatable(timed ? "voidcraft.engineering.lock.of_air"
                : "voidcraft.engineering.lock.by_plant"), beside, line + 8,
                x + STORES_WIDE - 6 - beside, TEXT);
        line += 20;
        line = wrapped(graphics, Component.translatable(lock.recovering() ? "voidcraft.engineering.lock.recovering"
                : "voidcraft.engineering.lock.on"), x + 8, line, room, TEXT, 2);
        if (line + 8 < y + high - 20) {
            line = wrapped(graphics, Component.translatable("voidcraft.engineering.lock.cause."
                    + lock.cause().name().toLowerCase(Locale.ROOT)), x + 8, line, room, DIM, 2);
        }
        if (lock.lockedNetworks() > 1 && line + 8 < y + high - 20) {
            small(graphics, Component.translatable("voidcraft.engineering.lock.networks", lock.lockedNetworks()), x + 8,
                    line, room, DIM);
        }
    }

    private int wrapped(GuiGraphics graphics, Component text, int x, int y, int wide, int argb, int most) {
        List<FormattedCharSequence> lines = font.split(text, wide * 5 / 4);
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0.0f);
        graphics.pose().scale(0.8f, 0.8f, 1.0f);
        int shown = Math.min(most, lines.size());
        for (int i = 0; i < shown; i++) {
            graphics.drawString(font, lines.get(i), 0, i * 10, argb, false);
        }
        graphics.pose().popPose();
        return y + shown * 8 + 2;
    }

    /** What goes round the switches: the scroll bar, and what is not listed. */
    private void list(GuiGraphics graphics, PowerPanelReport shown) {
        int y = top + HEADER;
        if (shown.breakers().isEmpty()) {
            small(graphics, Component.translatable("voidcraft.engineering.breaker.none"), switchesLeft() + 4, y + 6,
                    switchesWide(), DIM);
        }
        if (rows() > rowsShown) {
            int x = left + panelWidth - 10;
            int high = rowsShown * (SWITCH_HIGH + GAP) - GAP;
            int thumb = Math.max(8, high * rowsShown / rows());
            int at = (high - thumb) * firstRow / (rows() - rowsShown);
            graphics.fill(x, y, x + 2, y + high, HoloChrome.argb(0x30, ACCENT));
            graphics.fill(x, y + at, x + 2, y + at + thumb, HoloChrome.argb(0xE0, ACCENT));
        }
        int open = 0;
        for (Breaker breaker : shown.breakers()) {
            open += breaker.closed() ? 0 : 1;
        }
        MutableComponent foot = Component.translatable("voidcraft.engineering.breaker.count",
                shown.breakers().size() - open, open);
        if (shown.breakersOmitted() > 0) {
            foot.append("  ").append(Component.translatable("voidcraft.engineering.breaker.omitted",
                    shown.breakersOmitted()));
        }
        small(graphics, foot, switchesLeft() + 2, emergencyTop() - 10, switchesWide(), DIM);
    }

    /** Watt-ticks as joules, short. */
    private static String energy(long wattTicks) {
        double joules = wattTicks / 20.0;
        return joules >= 1.0e6 ? String.format(Locale.ROOT, "%.2f MJ", joules / 1.0e6)
                : joules >= 1.0e3 ? String.format(Locale.ROOT, "%.1f kJ", joules / 1.0e3)
                : String.format(Locale.ROOT, "%.0f J", joules);
    }

    /** What a screen reader says for the page: its title, how full the batteries are, and the lock. */
    @Override
    public Component getNarrationMessage() {
        Optional<PowerPanelReport> report = report();
        if (report.isEmpty() || PowerPanelClient.stale(menu)) {
            return Component.empty().append(title).append(". ")
                    .append(Component.translatable("voidcraft.engineering.panel.stale"));
        }
        PowerPanelReport shown = report.get();
        int full = shown.capacity() == 0 ? 0 : (int) (shown.stored() * 1000.0 / shown.capacity());
        Lock lock = shown.lock();
        MutableComponent said = Component.empty().append(title).append(". ")
                .append(Component.translatable("voidcraft.engineering.battery")).append(" ")
                .append(Component.translatable("voidcraft.console.permille_percent", full / 10)).append(". ");
        if (!lock.on()) {
            said.append(Component.translatable(lock.offOrdered() ? "voidcraft.engineering.lock.off_ordered"
                    : "voidcraft.engineering.lock.off"));
        } else {
            said.append(Component.translatable(lock.recovering() ? "voidcraft.engineering.lock.recovering"
                    : "voidcraft.engineering.lock.on")).append(", ")
                    .append(lock.secondsLeft() == Lock.UNTIMED
                            ? Component.translatable("voidcraft.engineering.lock.untimed")
                            : Component.translatable("voidcraft.engineering.lock.seconds", lock.secondsLeft()));
        }
        said.append(". ").append(emergencyMode(menu));
        return said;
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

    private static Component name(Breaker breaker) {
        Component number = Component.translatable("voidcraft.engineering.breaker", breaker.number());
        return breaker.label().isEmpty() ? number : Component.literal(breaker.number() + "  " + breaker.label());
    }

    private static Component state(Breaker breaker) {
        return Component.translatable("voidcraft.engineering.breaker."
                + (breaker.damaged() ? "damaged" : breaker.closed() ? "closed" : "open"));
    }

    private static Component mover(Breaker breaker) {
        return Component.translatable("voidcraft.engineering.breaker.last_by."
                + breaker.lastBy().name().toLowerCase(Locale.ROOT));
    }

    /** One breaker, drawn as the switch it is. A press asks the server to throw it. */
    private final class Switch extends AbstractButton {
        private Breaker breaker;
        private boolean shown;

        private Switch(Breaker breaker, int wide) {
            super(0, 0, wide, SWITCH_HIGH, name(breaker));
            show(breaker);
        }

        private void show(Breaker next) {
            if (next.equals(breaker)) {
                return;
            }
            breaker = next;
            MutableComponent all = name(next).copy().append(": ").append(state(next));
            setMessage(all);
            MutableComponent tip = all.copy().append("\n").append(mover(next)).append("\n")
                    .append(Component.translatable(next.autoMayUse() ? "voidcraft.engineering.breaker.auto_may_use"
                            : "voidcraft.engineering.breaker.auto_excluded"));
            if (next.tie()) {
                tip.append("\n").append(Component.translatable("voidcraft.engineering.breaker.tie"));
            }
            setTooltip(Tooltip.create(tip));
        }

        @Override
        public void onPress() {
            // The page's key: the breaker as last reported, by number and cell; the server checks both.
            PowerPanelClient.throwBreaker(menu, breaker.number(), breaker.cell());
        }

        @Override
        public void setFocused(boolean focused) {
            super.setFocused(focused);
            if (focused && !shown) {
                scrollTo(switches.indexOf(this) / abreast);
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
        public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            // Off the list: not drawn, and no tooltip from where it would have been.
            if (shown) {
                super.render(graphics, mouseX, mouseY, partialTick);
            }
        }

        @Override
        protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
            boolean tripped = !breaker.closed() && breaker.lastBy() == BreakerMover.TRIPPED;
            int hue = breaker.damaged() || tripped ? FAULT : breaker.closed() ? LIVE : OPEN;
            HoloChrome.key(graphics, font, getX(), getY(), getWidth(), getHeight(), Component.empty(), active,
                    isHoveredOrFocused(), hue);
            blade(graphics, getX() + 7, getY() + 12, hue);
            int x = getX() + 42;
            int room = getWidth() - 46;
            int badge = breaker.autoMayUse() ? 9 : 0;
            graphics.drawString(font, ConsoleChrome.fit(font, name(breaker), room - badge), x, getY() + 5, TEXT, false);
            small(graphics, state(breaker).copy().append(" · ").append(mover(breaker)), x, getY() + 18,
                    room - (breaker.tie() ? 16 : 0), HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.3)));
            if (badge > 0) {
                graphics.drawString(font, "A", getX() + getWidth() - 9, getY() + 5, HoloChrome.argb(0xFF, GOOD), false);
            }
            if (breaker.tie()) {
                small(graphics, Component.translatable("voidcraft.engineering.breaker.tie.short"),
                        getX() + getWidth() - 18, getY() + 18, 15, HoloChrome.argb(0xFF, AIR));
            }
        }

        /** Two contacts and the blade between them: down and lit when it conducts, lifted when it does not. */
        private void blade(GuiGraphics graphics, int x, int y, int hue) {
            float to = breaker.closed() ? 0.0f : 1.0f;
            float at = blades.getOrDefault(breaker.cell(), to);
            float step = AccessibilityHolder.get().motionReduced() ? 1.0f : frameSeconds / THROW_SECONDS;
            at = at < to ? Math.min(to, at + step) : Math.max(to, at - step);
            blades.put(breaker.cell(), at);
            int metal = HoloChrome.argb(0xFF, HoloChrome.hot(hue, 0.35));
            int wire = HoloChrome.argb(at < 0.5f ? 0xFF : 0x80, hue);
            // The live side reaches the hinge either way; the far side is lit only through the blade.
            graphics.fill(x, y + 3, x + 6, y + 5, HoloChrome.argb(0xFF, hue));
            graphics.fill(x + 24, y + 3, x + 30, y + 5, wire);
            graphics.fill(x + 5, y + 1, x + 9, y + 7, metal);
            graphics.fill(x + 21, y + 1, x + 25, y + 7, metal);
            graphics.pose().pushPose();
            graphics.pose().translate(x + 7.0f, y + 4.0f, 1.0f);
            graphics.pose().mulPose(Axis.ZP.rotationDegrees(-OPEN_ANGLE * at));
            if (at < 0.5f) {
                graphics.fill(-1, -3, 18, 3, HoloChrome.argb(0x40, hue));
            }
            graphics.fill(0, -1, 17, 1, metal);
            graphics.pose().popPose();
            if (breaker.damaged()) {
                graphics.drawString(font, "!", x + 14, y - 8, HoloChrome.argb(0xFF, FAULT), false);
            }
        }

        @Override
        protected void updateWidgetNarration(NarrationElementOutput narration) {
            defaultButtonNarrationText(narration);
        }
    }
}
