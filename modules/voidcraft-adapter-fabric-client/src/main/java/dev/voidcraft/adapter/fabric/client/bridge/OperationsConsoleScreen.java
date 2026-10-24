package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.OperationsConsoleMenu;
import dev.voidcraft.adapter.fabric.bridge.OperationsMasterButtons;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.tactical.TacticalReadinessClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.AlertPalette;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.bridge.ConsoleTypography;
import dev.voidcraft.client.tactical.TacticalTractorPresentation;
import dev.voidcraft.client.tactical.TacticalTractorView;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * The Operations console (ADR-0119): the ship's tractor beams on a console of their own, so Tactical's is weapons
 * only. Each emitter's state, what it holds, its strain, strength, power and heat, and its keys are Tactical's old
 * Tractor page as it was ({@link TacticalTractorPanel}, {@link TacticalTractorControls}); what is new is that the
 * seat chooses what its beams hold with its own Next Target and Release keys, through the TRACTOR-domain
 * designation, and never holds WEAPONS.
 *
 * <p>Under the emitters, the master row (ADR-0119 Amendment 1) orders every emitter aboard at once: Hold, Pull,
 * Push, Tow, Dock or Release. The server decides which emitters are in position to take part; those that are not
 * stand by, and say why only when none could.
 *
 * <p>Everything it shows is this seat's own: the beams on its readiness report (tractor rows only, ADR-0119), the
 * target from its own sensor report, the ship's condition from the bridge readout.
 */
public final class OperationsConsoleScreen extends AbstractContainerScreen<OperationsConsoleMenu> {

    /** Operations' own accent: a warm amber, distinct from Tactical's magenta. */
    static final int ACCENT = 0xFFFFB02E;
    private static final int HEADING = 0xFFFFD890;
    private static final int TARGET_KEY_WIDTH = 82;

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();
    private final TacticalTractorControls tractor = new TacticalTractorControls();
    private TractorInputs lastInputs;
    private TacticalTractorView lastView;
    private Button nextEmitters;
    private final List<Button> masterKeys = new ArrayList<>();

    /**
     * @param menu the synced menu
     * @param inventory the viewing player's inventory
     * @param title the screen title
     */
    public OperationsConsoleScreen(OperationsConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.operations_console.title"));
        this.imageWidth = TacticalConsolePanel.WIDTH;
        this.imageHeight = TacticalConsolePanel.HEIGHT;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        super.init();
        tractor.create(leftPos, topPos, this::addRenderableWidget, this::send);
        int keyY = topPos + TacticalConsolePanel.PAD;
        int right = leftPos + imageWidth - TacticalConsolePanel.PAD;
        addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.operations.release"),
                        pressed -> send(BridgeStationBlockEntity.BUTTON_TACTICAL_RELEASE_TARGET))
                .bounds(right - TARGET_KEY_WIDTH, keyY, TARGET_KEY_WIDTH, TacticalConsolePanel.BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.operations.release.tooltip")))
                .accent(ACCENT & 0xFFFFFF).build());
        addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.operations.next_target"),
                        pressed -> send(BridgeStationBlockEntity.BUTTON_TACTICAL_DESIGNATE_NEXT))
                .bounds(right - 2 * TARGET_KEY_WIDTH - 4, keyY, TARGET_KEY_WIDTH, TacticalConsolePanel.BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.operations.next_target.tooltip")))
                .accent(ACCENT & 0xFFFFFF).build());
        nextEmitters = addRenderableWidget(ConsoleButton.command(
                        Component.translatable("voidcraft.operations.next_emitters"),
                        pressed -> send(OperationsConsoleMenu.BUTTON_NEXT_EMITTERS))
                .bounds(right - 104, topPos + TacticalTractorPanel.MORE_Y - 2, 104,
                        TacticalConsolePanel.BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.operations.next_emitters.tooltip")))
                .accent(ACCENT & 0xFFFFFF).build());
        masterKeys.clear();
        for (int index = 0; index < OperationsMasterButtons.MODES.length; index++) {
            String mode = OperationsMasterButtons.MODES[index].name().toLowerCase(Locale.ROOT);
            int id = OperationsMasterButtons.id(OperationsMasterButtons.MODES[index]);
            TacticalConsolePanel.Slot slot = TacticalTractorPanel.masterKeySlot(index);
            masterKeys.add(addRenderableWidget(ConsoleButton.command(
                            Component.translatable("voidcraft.operations.all." + mode), pressed -> send(id))
                    .bounds(leftPos + slot.x(), topPos + slot.y(), slot.width(), TacticalTractorPanel.KEY_HEIGHT)
                    .tooltip(Tooltip.create(Component.translatable("voidcraft.operations.all." + mode + ".tooltip")))
                    .accent(ACCENT & 0xFFFFFF).build()));
        }
    }

    private void send(int buttonId) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
        }
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        Optional<Long> ship = currentShip();
        Optional<BridgeReadoutProjection> readout = ship.flatMap(BridgeReadoutClientState::readout)
                .filter(BridgeReadoutProjection::available);
        int alert = readout.map(r -> r.alerts().shipLevel().ordinal()).orElse(0);
        Optional<TacticalReadinessProjection> readiness = ship.flatMap(TacticalReadinessClientState::report);
        boolean present = readout.isPresent() && readiness.isPresent();

        TacticalConsoleSurface surface = new TacticalConsoleSurface(graphics, font);
        ConsoleChrome.panel(graphics, leftPos, topPos, imageWidth, imageHeight, ACCENT, present ? alert : 0);
        int x = leftPos + TacticalConsolePanel.LEFT_X;
        ConsoleChrome.text(graphics, font, ConsoleTypography.HEADING, title, x, topPos + TacticalConsolePanel.TITLE_Y,
                HEADING);
        if (!present) {
            tractor.update(TacticalTractorPresentation.viewOf(Optional.empty(), target()), false);
            nextEmitters.visible = false;
            masterKeys.forEach(key -> key.visible = false);
            ConsoleChrome.text(graphics, font, ConsoleTypography.VALUE,
                    Component.translatable("voidcraft.viewport.no_signal"), x,
                    topPos + TacticalConsolePanel.COLUMNS_TOP, ConsolePalette.stateArgb(ConsoleState.DISABLED,
                            accessibility));
            return;
        }
        Component condition = Component.translatable("voidcraft.console.label_value",
                Component.translatable("voidcraft.bridge.ship_condition"),
                Component.translatable(ALERT_KEYS[Math.min(alert, ALERT_KEYS.length - 1)]));
        int conditionX = x + font.width(title) + 12;
        ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL,
                ConsoleChrome.fit(font, condition, imageWidth - 2 * TARGET_KEY_WIDTH - 24 - (conditionX - leftPos)),
                conditionX, topPos + TacticalConsolePanel.TITLE_Y, AlertPalette.levelArgb(alert, accessibility));

        TacticalTractorView all = viewOf(readiness);
        int maxPage = Math.max(0, (all.emitters().size() - 1) / TacticalTractorPanel.EMITTERS);
        int page = Math.min(menu.emitterPage(), maxPage);
        int start = page * TacticalTractorPanel.EMITTERS;
        int end = Math.min(all.emitters().size(), start + TacticalTractorPanel.EMITTERS);
        TacticalTractorView visible = new TacticalTractorView(all.target(), all.targetState(), all.aim(),
                all.emitters().subList(start, end), all.emittersEmpty(), 0, 0, all.engaged());
        tractor.update(visible, true);
        nextEmitters.visible = all.emitters().size() > TacticalTractorPanel.EMITTERS;
        nextEmitters.active = nextEmitters.visible;
        boolean anyEmitter = !all.emitters().isEmpty();
        masterKeys.forEach(key -> {
            key.visible = anyEmitter;
            key.active = anyEmitter;
        });
        TacticalConsolePanel.PlotRegion region = TacticalConsolePanel.plotRegion();
        surface.section(leftPos + region.x(), topPos + region.y(), region.width(), region.height(),
                ACCENT & 0xFFFFFF);
        TacticalTractorPanel.render(surface, leftPos, topPos, visible, accessibility);
        if (!all.emitters().isEmpty()) {
            Component pageLabel = Component.translatable("voidcraft.operations.emitters_page", start + 1,
                    end, all.emitters().size() + all.omitted());
            ConsoleChrome.text(graphics, font, ConsoleTypography.UNIT, pageLabel,
                    leftPos + region.x(), topPos + TacticalTractorPanel.MORE_Y,
                    ConsolePalette.textArgb(ConsoleTypography.UNIT));
            Component master = ConsoleChrome.fit(font, Component.translatable("voidcraft.operations.all.label"),
                    TacticalTractorPanel.MASTER_KEY_X - 4);
            ConsoleChrome.text(graphics, font, ConsoleTypography.LABEL, master, leftPos + region.x(),
                    topPos + TacticalTractorPanel.MASTER_Y + 4, HEADING);
        }
    }

    /** The page as this seat's own reports decide it, re-derived only when one of them changed. */
    private TacticalTractorView viewOf(Optional<TacticalReadinessProjection> readiness) {
        TargetStatus target = target();
        TractorInputs inputs = new TractorInputs(readiness, target.lines(),
                target.target().isPresent() && target.targetHeld());
        if (!inputs.equals(lastInputs) || lastView == null) {
            lastInputs = inputs;
            lastView = TacticalTractorPresentation.viewOf(readiness, target);
        }
        return lastView;
    }

    /** This seat's own designation, from its own sensor report; Operations holds no lock of its own to read. */
    private static TargetStatus target() {
        return TargetStatus.of(ScienceClientState.current(), List.of(), Optional.empty(),
                ScienceClientState.ticksSinceReport());
    }

    private Optional<Long> currentShip() {
        if (minecraft == null || minecraft.player == null) {
            return Optional.empty();
        }
        return VsClientShipTransforms.shipCarrying(minecraft.player);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        alertStrip.draw(graphics, minecraft, leftPos, topPos, imageWidth, imageHeight);
        renderTooltip(graphics, mouseX, mouseY);
    }

    private static final String[] ALERT_KEYS = {
        "voidcraft.alert.nominal", "voidcraft.alert.caution", "voidcraft.alert.warning", "voidcraft.alert.critical",
    };

    /** What the page was last derived from, compared by value. */
    private record TractorInputs(
            Optional<TacticalReadinessProjection> readiness,
            List<ConsoleText> targetLines,
            boolean targetHeld) {
    }
}
