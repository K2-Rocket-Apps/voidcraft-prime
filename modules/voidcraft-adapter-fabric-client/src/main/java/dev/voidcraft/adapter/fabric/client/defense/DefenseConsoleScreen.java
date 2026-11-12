package dev.voidcraft.adapter.fabric.client.defense;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.DefenseConsoleMenu;
import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.menu.AuditedScreen;
import dev.voidcraft.adapter.fabric.client.menu.UiText;
import dev.voidcraft.client.menu.Box;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.HullFieldReport;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * The Defense Console's screen (ADR-0148): the ship's hull polarization by section, her emitters and breach fields,
 * and her stealth field, with the keys that switch each.
 *
 * <p>Three columns. <b>Polarization</b>: one ring per hull section, filled to its charge, with its state; POLARIZE
 * ON and OFF and the power level 1 to 4. <b>Emitters and fields</b>: each emitter's class, whether it is working and
 * its heat; each breach field's cells, integrity and phase (breach containment has no switch: it is up whenever the
 * ship has power, and the column says so). <b>Stealth</b>: the field's mode
 * and phase, its progress, the engines' load on it, its stability and how hard she is to see; OFF, CAMOUFLAGE and
 * CLOAK. The ship's warnings run along the foot.
 *
 * <p>It decides nothing. What it draws is the server's report of the ship; each key is a menu button the station
 * pipeline admits or refuses against this seat's DEFENSE domain and lease.
 */
public final class DefenseConsoleScreen extends AbstractContainerScreen<DefenseConsoleMenu> implements AuditedScreen {

    private static final int GREEN = 0x60EB82;
    private static final int AMBER = 0xFFB347;
    private static final int RED = 0xFF4D5E;
    private static final int GREY = 0x8A96A0;
    private static final int BLUE = 0x4FB8FF;
    private static final int VIOLET = 0xB38CFF;
    private static final int TEXT = 0xFFD8F4FF;
    private static final int DIM = 0xFF8FB4C4;
    private static final int KEY_HEIGHT = 14;
    /** The height kept at the foot of the columns for the transport inhibitors' keys (plan section 5.8). */
    private static final int INHIBITOR_STRIP = 40;

    private static final ShieldRegion[] ORDER = {
        ShieldRegion.FORWARD, ShieldRegion.DORSAL, ShieldRegion.PORT,
        ShieldRegion.AFT, ShieldRegion.VENTRAL, ShieldRegion.STARBOARD,
    };

    private Box panel;
    private Box polarization;
    private Box fields;
    private Box stealth;
    private Box inhibitorStrip;
    private UiText text;
    private long drawnReport = -1;

    /**
     * @param menu the console's menu
     * @param inventory the player's inventory
     * @param title the screen's title
     */
    public DefenseConsoleScreen(DefenseConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
        DefenseClient.reset();
    }

    @Override
    protected void init() {
        int w = Math.min(width - 16, 580);
        int h = Math.min(height - 16, 300 + INHIBITOR_STRIP);
        panel = new Box((width - w) / 2, (height - h) / 2, w, h);
        this.imageWidth = w;
        this.imageHeight = h;
        super.init();
        this.leftPos = panel.x();
        this.topPos = panel.y();
        text = new UiText(font);
        int inner = panel.width() - 20;
        int column = (inner - 12) / 3;
        int top = panel.y() + 24;
        int columnHeight = panel.height() - 24 - 34 - INHIBITOR_STRIP;
        polarization = new Box(panel.x() + 10, top, column, columnHeight);
        fields = new Box(polarization.x() + column + 6, top, column, columnHeight);
        stealth = new Box(fields.x() + column + 6, top, column, columnHeight);
        Optional<HullFieldReport> report = DefenseClient.report();

        int keyY = polarization.y() + polarization.height() - 2 * KEY_HEIGHT - 10;
        int half = (column - 16) / 2;
        boolean polarized = report.map(HullFieldReport::polarized).orElse(false);
        key(polarization.x() + 6, keyY, half, "screen.voidcraft.defense.polarize_on",
                BridgeStationBlockEntity.BUTTON_DEFENSE_POLARIZE_ON, polarized, BLUE);
        key(polarization.x() + 10 + half, keyY, half, "screen.voidcraft.defense.polarize_off",
                BridgeStationBlockEntity.BUTTON_DEFENSE_POLARIZE_OFF, report.isPresent() && !polarized, GREY);
        int level = report.map(HullFieldReport::powerLevel).orElse(0);
        int quarter = (column - 12 - 9) / 4;
        for (int step = 1; step <= 4; step++) {
            addRenderableWidget(HoloButton.holo(Component.translatable("screen.voidcraft.defense.level", step),
                            press(BridgeStationBlockEntity.BUTTON_DEFENSE_LEVEL_BASE + step - 1))
                    .bounds(polarization.x() + 6 + (step - 1) * (quarter + 3), keyY + KEY_HEIGHT + 4, quarter,
                            KEY_HEIGHT)
                    .build().accent(step == 4 ? AMBER : BLUE).selected(level == step));
        }

        StealthMode mode = report.map(r -> r.stealth().mode()).orElse(StealthMode.OFF);
        int third = (column - 12 - 6) / 3;
        int stealthKeyY = stealth.y() + stealth.height() - KEY_HEIGHT - 6;
        key(stealth.x() + 6, stealthKeyY, third, "screen.voidcraft.defense.stealth_off",
                BridgeStationBlockEntity.BUTTON_DEFENSE_STEALTH_OFF, report.isPresent() && mode == StealthMode.OFF,
                GREY);
        key(stealth.x() + 9 + third, stealthKeyY, third, "screen.voidcraft.defense.camouflage",
                BridgeStationBlockEntity.BUTTON_DEFENSE_CAMOUFLAGE, mode == StealthMode.CAMOUFLAGE, VIOLET);
        key(stealth.x() + 12 + 2 * third, stealthKeyY, third, "screen.voidcraft.defense.cloak",
                BridgeStationBlockEntity.BUTTON_DEFENSE_CLOAK, mode == StealthMode.CLOAK, VIOLET);
        // Plan section 5.8: one key a transport inhibitor, each press stepping its mode OFF, HOSTILE ONLY, LOCKDOWN.
        List<HullFieldReport.Inhibitor> inhibitors = report.map(HullFieldReport::inhibitors).orElse(List.of());
        inhibitorStrip = new Box(panel.x() + 10, top + columnHeight + 4, inner, INHIBITOR_STRIP - 6);
        int keyWidth = (inner - 12 - 3 * (HullFieldReport.MAX_INHIBITORS - 1)) / HullFieldReport.MAX_INHIBITORS;
        for (int index = 0; index < inhibitors.size(); index++) {
            HullFieldReport.Inhibitor inhibitor = inhibitors.get(index);
            String label = tr("screen.voidcraft.transporter.inhibitor_mode."
                    + inhibitor.mode().name().toLowerCase(Locale.ROOT));
            int accent = inhibitor.mode() == dev.voidcraft.model.transporter.InhibitorMode.OFF ? GREY
                    : !inhibitor.working() ? RED
                    : inhibitor.mode() == dev.voidcraft.model.transporter.InhibitorMode.LOCKDOWN ? AMBER : GREEN;
            addRenderableWidget(HoloButton.holo(Component.literal((index + 1) + " " + label),
                            press(dev.voidcraft.adapter.fabric.transporter.TransporterConsoles.BUTTON_INHIBITOR_BASE
                                    + index))
                    .bounds(inhibitorStrip.x() + 6 + index * (keyWidth + 3), inhibitorStrip.y() + 14, keyWidth,
                            KEY_HEIGHT)
                    .build().accent(accent).selected(inhibitor.mode()
                            != dev.voidcraft.model.transporter.InhibitorMode.OFF));
        }
        drawnReport = DefenseClient.received();
    }

    private void key(int x, int y, int w, String label, int button, boolean selected, int accent) {
        addRenderableWidget(HoloButton.holo(Component.translatable(label), press(button)).bounds(x, y, w, KEY_HEIGHT)
                .build().accent(accent).selected(selected));
    }

    private net.minecraft.client.gui.components.Button.OnPress press(int button) {
        return pressed -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, button);
            }
        };
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        if (DefenseClient.received() != drawnReport) {
            rebuildWidgets();
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        // Drawn in render, under the widgets.
    }

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        // The header carries the console's identity.
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        text.clear();
        Optional<HullFieldReport> report = DefenseClient.report();
        HoloChrome.panel(graphics, panel.x(), panel.y(), panel.width(), panel.height(),
                HoloChrome.argb(0xFF, BLUE), true);
        text.glow(graphics, tr("screen.voidcraft.defense.title"), panel.x() + 10, panel.y() + 7, 200,
                HoloChrome.argb(0xFF, HoloChrome.hot(BLUE, 0.45)));
        HoloChrome.pill(graphics, font, panel.x() + panel.width() - 190, panel.y() + 6, 180, headline(report),
                headlineColour(report));
        HoloChrome.card(graphics, font, polarization.x(), polarization.y(), polarization.width(),
                polarization.height(), Component.translatable("screen.voidcraft.defense.polarization"), BLUE);
        HoloChrome.card(graphics, font, fields.x(), fields.y(), fields.width(), fields.height(),
                Component.translatable("screen.voidcraft.defense.fields"), BLUE);
        HoloChrome.card(graphics, font, stealth.x(), stealth.y(), stealth.width(), stealth.height(),
                Component.translatable("screen.voidcraft.defense.stealth"), VIOLET);
        if (report.isPresent()) {
            HullFieldReport value = report.orElseThrow();
            renderPolarization(graphics, value);
            renderFields(graphics, value);
            renderContainment(graphics, value);
            renderStealth(graphics, value);
            renderInhibitors(graphics, value);
            renderFoot(graphics, value);
        } else {
            text.draw(graphics, tr("screen.voidcraft.defense.connecting"), polarization.x() + 8,
                    polarization.y() + 20, polarization.width() - 16, DIM);
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    private Component headline(Optional<HullFieldReport> report) {
        if (report.isEmpty()) {
            return Component.translatable("screen.voidcraft.defense.connecting");
        }
        HullFieldReport value = report.orElseThrow();
        if (value.stealth().phase() != StealthPhase.OFF) {
            return Component.translatable("screen.voidcraft.defense.headline.stealth",
                    Component.translatable(modeKey(value.stealth().mode())),
                    Component.translatable(phaseKey(value.stealth().phase())));
        }
        return Component.translatable(value.polarized() ? "screen.voidcraft.defense.headline.polarized"
                : "screen.voidcraft.defense.headline.standby");
    }

    private static int headlineColour(Optional<HullFieldReport> report) {
        if (report.isEmpty()) {
            return GREY;
        }
        HullFieldReport value = report.orElseThrow();
        return value.stealth().phase() != StealthPhase.OFF ? VIOLET : value.polarized() ? BLUE : GREY;
    }

    private void renderPolarization(GuiGraphics graphics, HullFieldReport report) {
        int cellWidth = (polarization.width() - 12) / 3;
        int radius = Math.max(10, Math.min(18, cellWidth / 2 - 8));
        for (int index = 0; index < ORDER.length; index++) {
            ShieldRegion region = ORDER[index];
            HullFieldReport.Section section = report.sections().get(region);
            int cx = polarization.x() + 6 + cellWidth * (index % 3) + cellWidth / 2;
            int cy = polarization.y() + 22 + radius + (index / 3) * (2 * radius + 26);
            int permille = section == null || section.capacity() <= 0 ? 0
                    : (int) Math.min(1000L, 1000L * section.charge() / section.capacity());
            int colour = sectionColour(section);
            HoloChrome.ring(graphics, cx, cy, radius, 4, 1000, HoloChrome.argb(0x30, colour));
            HoloChrome.ring(graphics, cx, cy, radius, 4, permille, HoloChrome.argb(0xE0, colour));
            String percent = section == null || section.capacity() <= 0 ? "--" : (permille / 10) + "%";
            text.draw(graphics, percent, cx - font.width(percent) / 2, cy - 4, 2 * radius, TEXT);
            String label = tr("screen.voidcraft.defense.section." + region.name().toLowerCase(Locale.ROOT));
            text.draw(graphics, label, cx - Math.min(font.width(label), cellWidth - 4) / 2, cy + radius + 3,
                    cellWidth - 4, HoloChrome.argb(0xFF, colour));
        }
        int stateY = polarization.y() + 22 + 2 * (2 * radius + 26) - 4;
        int covered = report.sections().values().stream().mapToInt(HullFieldReport.Section::coveredCells).sum();
        int exterior = report.sections().values().stream().mapToInt(HullFieldReport.Section::exteriorCells).sum();
        text.draw(graphics, tr("screen.voidcraft.defense.coverage", covered, exterior), polarization.x() + 8,
                stateY, polarization.width() - 16, DIM);
    }

    private static int sectionColour(HullFieldReport.Section section) {
        if (section == null) {
            return GREY;
        }
        return switch (section.state()) {
            case OFF -> GREY;
            case SPREADING -> BLUE;
            case ACTIVE -> section.paused() ? AMBER : BLUE;
            case DEPLETED -> RED;
            case FAILING -> AMBER;
        };
    }

    private void renderFields(GuiGraphics graphics, HullFieldReport report) {
        int x = fields.x() + 8;
        int y = fields.y() + 20;
        int w = fields.width() - 16;
        text.draw(graphics, tr("screen.voidcraft.defense.emitters"), x, y, w, DIM);
        y += 11;
        List<HullFieldReport.Emitter> emitters = report.emitters();
        for (int index = 0; index < Math.min(4, emitters.size()); index++) {
            HullFieldReport.Emitter emitter = emitters.get(index);
            String state = tr(emitter.tripped() ? "screen.voidcraft.defense.emitter.tripped"
                    : emitter.online() ? "screen.voidcraft.defense.emitter.online"
                    : "screen.voidcraft.defense.emitter.offline");
            text.draw(graphics, tr("screen.voidcraft.defense.emitter.row", index + 1,
                    tr("screen.voidcraft.defense.grade." + emitter.grade().name().toLowerCase(Locale.ROOT)), state,
                    emitter.heat() / 10), x, y, w,
                    HoloChrome.argb(0xFF, emitter.tripped() ? RED : emitter.online() ? GREEN : GREY));
            y += 10;
        }
        if (emitters.isEmpty()) {
            text.draw(graphics, tr("screen.voidcraft.defense.no_emitters"), x, y, w, HoloChrome.argb(0xFF, AMBER));
            y += 10;
        }
        y += 4;
        text.draw(graphics, tr("screen.voidcraft.defense.breaches", report.fields().size()), x, y, w, DIM);
        y += 11;
        int limit = (fields.y() + fields.height() - 26 - y) / 16;
        for (int index = 0; index < Math.min(limit, report.fields().size()); index++) {
            HullFieldReport.Field field = report.fields().get(index);
            int colour = field.phase() == BreachFieldPhase.STABLE ? BLUE
                    : field.phase() == BreachFieldPhase.UNSTABLE ? AMBER
                    : field.phase() == BreachFieldPhase.FORMING ? GREEN : RED;
            String line = field.phase() == BreachFieldPhase.COLLAPSED && field.recoverInTicks() > 0
                    ? tr("screen.voidcraft.defense.field.recovering", field.id(), field.cells(),
                            (field.recoverInTicks() + 19) / 20)
                    : tr("screen.voidcraft.defense.field.row", field.id(), field.cells(),
                            tr("screen.voidcraft.defense.field_phase."
                                    + field.phase().name().toLowerCase(Locale.ROOT)));
            text.draw(graphics, line, x, y, w, HoloChrome.argb(0xFF, colour));
            int fill = field.maxIntegrity() <= 0 ? 0
                    : (int) ((long) (w - 2) * field.integrity() / field.maxIntegrity());
            HoloChrome.bar(graphics, x, y + 10, w, 3, fill, HoloChrome.argb(0xD0, colour));
            y += 16;
        }
    }

    /** The transport inhibitors' strip (plan section 5.8): its title, or that the ship has none. */
    private void renderInhibitors(GuiGraphics graphics, HullFieldReport report) {
        HoloChrome.card(graphics, font, inhibitorStrip.x(), inhibitorStrip.y(), inhibitorStrip.width(),
                inhibitorStrip.height(), Component.translatable("screen.voidcraft.defense.inhibitors"), BLUE);
        if (report.inhibitors().isEmpty()) {
            text.draw(graphics, tr("screen.voidcraft.transporter.inhibitors_none"), inhibitorStrip.x() + 8,
                    inhibitorStrip.y() + 16, inhibitorStrip.width() - 16, DIM);
        }
    }

    private void renderContainment(GuiGraphics graphics, HullFieldReport report) {
        boolean powered = report.emitters().stream().anyMatch(HullFieldReport.Emitter::online);
        text.draw(graphics, tr(powered ? "screen.voidcraft.defense.containment.ready"
                        : "screen.voidcraft.defense.containment.unpowered"), fields.x() + 8,
                fields.y() + fields.height() - 16, fields.width() - 16,
                HoloChrome.argb(0xFF, powered ? GREEN : AMBER));
    }

    private void renderStealth(GuiGraphics graphics, HullFieldReport report) {
        HullFieldReport.Stealth field = report.stealth();
        int x = stealth.x() + 8;
        int y = stealth.y() + 20;
        int w = stealth.width() - 16;
        text.draw(graphics, tr("screen.voidcraft.defense.stealth.mode", tr(modeKey(field.mode())),
                tr(phaseKey(field.phase()))), x, y, w, TEXT);
        y += 12;
        HoloChrome.bar(graphics, x, y, w, 4, (w - 2) * Math.max(0, Math.min(1000, field.progressPermille())) / 1000,
                HoloChrome.argb(0xD0, VIOLET));
        y += 10;
        y = meter(graphics, x, y, w, "screen.voidcraft.defense.stealth.load", field.loadPermille(),
                field.loadPermille() > 1000 ? RED : field.loadPermille() > 400 ? AMBER : GREEN);
        y = meter(graphics, x, y, w, "screen.voidcraft.defense.stealth.stability", field.stabilityPermille(),
                field.stabilityPermille() < 500 ? RED : field.stabilityPermille() < 900 ? AMBER : GREEN);
        y = meter(graphics, x, y, w, "screen.voidcraft.defense.stealth.concealment", field.concealmentPermille(),
                VIOLET);
        text.draw(graphics, tr("screen.voidcraft.defense.devices", report.devices().size(),
                (long) (field.ratingNewtons() / 1000.0)), x, y, w, DIM);
        y += 11;
        if (field.weaponsLocked()) {
            text.draw(graphics, tr("screen.voidcraft.defense.weapons_locked"), x, y, w,
                    HoloChrome.argb(0xFF, AMBER));
            y += 11;
        }
        if (!field.lastFault().isEmpty()) {
            text.draw(graphics, tr("screen.voidcraft.defense.last_fault", field.lastFault()), x, y, w,
                    HoloChrome.argb(0xFF, RED));
        }
    }

    private int meter(GuiGraphics graphics, int x, int y, int w, String key, int permille, int colour) {
        text.draw(graphics, tr(key, permille / 10), x, y, w, DIM);
        HoloChrome.bar(graphics, x, y + 10, w, 3, (w - 2) * Math.max(0, Math.min(1000, permille)) / 1000,
                HoloChrome.argb(0xD0, colour));
        return y + 17;
    }

    private void renderFoot(GuiGraphics graphics, HullFieldReport report) {
        int y = panel.y() + panel.height() - 28;
        text.draw(graphics, tr("screen.voidcraft.defense.power", report.servedWatts(), report.demandWatts()),
                panel.x() + 10, y, 160, DIM);
        List<String> warnings = report.warnings();
        int x = panel.x() + 176;
        int w = panel.width() - 186;
        for (int index = 0; index < Math.min(2, warnings.size()); index++) {
            text.draw(graphics, warnings.get(warnings.size() - 1 - index), x, y + index * 10, w,
                    HoloChrome.argb(0xFF, AMBER));
        }
    }

    private static String modeKey(StealthMode mode) {
        return "screen.voidcraft.defense.mode." + mode.name().toLowerCase(Locale.ROOT);
    }

    private static String phaseKey(StealthPhase phase) {
        return "screen.voidcraft.defense.phase." + phase.name().toLowerCase(Locale.ROOT);
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    @Override
    public List<UiText.Run> drawnText() {
        return text.runs();
    }

    @Override
    public Box auditBounds() {
        return panel;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
