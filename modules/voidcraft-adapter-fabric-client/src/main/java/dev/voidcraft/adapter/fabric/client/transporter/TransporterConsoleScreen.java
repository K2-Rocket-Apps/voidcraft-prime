package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.adapter.fabric.bridge.TransporterConsoleMenu;
import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.bridge.HoloButton;
import dev.voidcraft.adapter.fabric.client.bridge.HoloChrome;
import dev.voidcraft.adapter.fabric.client.menu.AuditedScreen;
import dev.voidcraft.adapter.fabric.client.menu.UiText;
import dev.voidcraft.adapter.fabric.transporter.TransporterConsoles;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.menu.Box;
import dev.voidcraft.client.transporter.TransportConsoleCues;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.transporter.TransportStage;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * The Transporter Operations console's screen, version 1 (ADR-0152 Amendment 3): the installation's state, its pads
 * with who stands on each, the chosen source and destination, the lock, the capacitor, the heat and the sequence, and
 * the keys that work them. It decides nothing: what it draws is the server's view of the installation the console is
 * bound to, and each key is a menu button the station pipeline admits or refuses against this seat's TRANSPORTER
 * domain and lease. The holographic presentation of the target is T6.
 */
public final class TransporterConsoleScreen extends AbstractContainerScreen<TransporterConsoleMenu>
        implements AuditedScreen {

    private static final int TEAL = 0x3FE0C5;
    private static final int GREEN = 0x60EB82;
    private static final int AMBER = 0xFFB347;
    private static final int RED = 0xFF4D5E;
    private static final int GREY = 0x8A96A0;
    private static final int TEXT = 0xFFD8F4FF;
    private static final int DIM = 0xFF8FB4C4;
    private static final int KEY_HEIGHT = 14;

    private Box panel;
    private Box padsCard;
    private Box sequenceCard;
    private UiText text;
    private long drawnView = -1;
    private boolean announced;
    private Optional<TransporterConsoleView> heard = Optional.empty();

    /**
     * @param menu the console's menu
     * @param inventory the player's inventory
     * @param title the screen's title
     */
    public TransporterConsoleScreen(TransporterConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
        TransporterClient.reset();
    }

    @Override
    protected void init() {
        int w = Math.min(width - 16, 520);
        int h = Math.min(height - 16, 280);
        panel = new Box((width - w) / 2, (height - h) / 2, w, h);
        this.imageWidth = w;
        this.imageHeight = h;
        super.init();
        this.leftPos = panel.x();
        this.topPos = panel.y();
        text = new UiText(font);
        int inner = panel.width() - 20;
        int top = panel.y() + 24;
        int cardHeight = panel.height() - 24 - 2 * KEY_HEIGHT - 20;
        padsCard = new Box(panel.x() + 10, top, inner / 2 - 3, cardHeight);
        sequenceCard = new Box(padsCard.x() + padsCard.width() + 6, top, inner - padsCard.width() - 6, cardHeight);
        Optional<TransporterConsoleView> view = TransporterClient.view().filter(TransporterConsoleView::bound);
        int keyY = panel.y() + panel.height() - 2 * KEY_HEIGHT - 12;
        int keyWidth = (inner - 3 * 4) / 4;
        boolean standby = view.map(TransporterConsoleView::standby).orElse(false);
        TransportStage stage = view.flatMap(TransporterConsoleView::stage).orElse(null);
        key(0, keyY, keyWidth, "screen.voidcraft.transporter.source_next", TransporterConsoles.BUTTON_SOURCE_NEXT,
                false, TEAL);
        key(1, keyY, keyWidth, "screen.voidcraft.transporter.ship_next", TransporterConsoles.BUTTON_SHIP_NEXT,
                view.map(v -> v.target() != 0).orElse(false), TEAL);
        key(2, keyY, keyWidth, "screen.voidcraft.transporter.destination_next",
                TransporterConsoles.BUTTON_DESTINATION_NEXT, false, TEAL);
        key(3, keyY, keyWidth, "screen.voidcraft.transporter.lock", TransporterConsoles.BUTTON_LOCK,
                stage == TransportStage.LOCKED, TEAL);
        int lower = keyY + KEY_HEIGHT + 4;
        key(0, lower, keyWidth, "screen.voidcraft.transporter.energize", TransporterConsoles.BUTTON_ENERGIZE,
                stage != null && stage.isInSequence(), GREEN);
        key(1, lower, keyWidth, "screen.voidcraft.transporter.energize_self",
                TransporterConsoles.BUTTON_ENERGIZE_SELF,
                view.map(v -> v.selfCountdownTicks() >= 0).orElse(false), GREEN);
        key(2, lower, keyWidth, "screen.voidcraft.transporter.abort", TransporterConsoles.BUTTON_ABORT, false, RED);
        key(3, lower, keyWidth, "screen.voidcraft.transporter.standby", TransporterConsoles.BUTTON_STANDBY, standby,
                GREY);
        drawnView = TransporterClient.received();
        if (!announced) {
            announced = true;
            cue(CombatCue.TRANSPORTER_CONSOLE_ACTIVATE);
        }
    }

    /** Plays one of the console's own cues to its seat. */
    private void cue(CombatCue cue) {
        if (minecraft != null && minecraft.level != null && minecraft.player != null) {
            var level = minecraft.level;
            var player = minecraft.player;
            CombatAudio.personal(cue, 1.0, 1.0f, AccessibilityHolder.get()).ifPresent(play -> CombatAudioClient
                    .play(level, play, player.getX(), player.getEyeY(), player.getZ()));
        }
    }

    private void key(int column, int y, int w, String label, int button, boolean selected, int accent) {
        int x = panel.x() + 10 + column * (w + 4);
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
        if (TransporterClient.received() != drawnView) {
            Optional<TransporterConsoleView> now = TransporterClient.view();
            if (now.isPresent()) {
                for (CombatCue cue : TransportConsoleCues.between(heard, now.get())) {
                    cue(cue);
                }
                heard = now;
            }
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
        Optional<TransporterConsoleView> view = TransporterClient.view();
        HoloChrome.panel(graphics, panel.x(), panel.y(), panel.width(), panel.height(),
                HoloChrome.argb(0xFF, TEAL), true);
        text.glow(graphics, tr("screen.voidcraft.transporter.title"), panel.x() + 10, panel.y() + 7, 220,
                HoloChrome.argb(0xFF, HoloChrome.hot(TEAL, 0.45)));
        HoloChrome.pill(graphics, font, panel.x() + panel.width() - 190, panel.y() + 6, 180, headline(view),
                headlineColour(view));
        HoloChrome.card(graphics, font, padsCard.x(), padsCard.y(), padsCard.width(), padsCard.height(),
                Component.translatable("screen.voidcraft.transporter.pads"), TEAL);
        HoloChrome.card(graphics, font, sequenceCard.x(), sequenceCard.y(), sequenceCard.width(),
                sequenceCard.height(), Component.translatable("screen.voidcraft.transporter.sequence"), TEAL);
        if (view.isEmpty()) {
            text.draw(graphics, tr("screen.voidcraft.transporter.connecting"), padsCard.x() + 8, padsCard.y() + 20,
                    padsCard.width() - 16, DIM);
        } else if (!view.orElseThrow().bound()) {
            text.draw(graphics, tr("voidcraft.transporter.fault.core_offline"), padsCard.x() + 8, padsCard.y() + 20,
                    padsCard.width() - 16, HoloChrome.argb(0xFF, AMBER));
            text.draw(graphics, tr("screen.voidcraft.transporter.unbound"), padsCard.x() + 8, padsCard.y() + 32,
                    padsCard.width() - 16, DIM);
        } else {
            renderPads(graphics, view.orElseThrow());
            renderSequence(graphics, view.orElseThrow());
        }
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
    }

    private void renderPads(GuiGraphics graphics, TransporterConsoleView view) {
        int y = padsCard.y() + 20;
        int w = padsCard.width() - 16;
        List<TransporterConsoleView.Pad> pads = view.pads();
        if (pads.isEmpty()) {
            text.draw(graphics, tr("screen.voidcraft.transporter.no_pads"), padsCard.x() + 8, y, w, DIM);
            return;
        }
        for (int index = 0; index < pads.size() && y < padsCard.y() + padsCard.height() - 12; index++) {
            TransporterConsoleView.Pad pad = pads.get(index);
            String role = index == view.source() ? tr("screen.voidcraft.transporter.from")
                    : index == view.destination() ? tr("screen.voidcraft.transporter.to") : "";
            String line = tr("screen.voidcraft.transporter.pad", index + 1, pad.occupants(),
                    tr(pad.inService() ? (pad.emitter() ? "screen.voidcraft.transporter.pad_ready_emitter"
                            : "screen.voidcraft.transporter.pad_ready") : "screen.voidcraft.transporter.pad_down"));
            int colour = !pad.inService() ? HoloChrome.argb(0xFF, RED)
                    : index == view.source() || index == view.destination() ? HoloChrome.argb(0xFF, TEAL) : TEXT;
            text.draw(graphics, role, padsCard.x() + 8, y, 28, HoloChrome.argb(0xFF, GREEN));
            text.draw(graphics, line, padsCard.x() + 38, y, w - 30, colour);
            y += 12;
        }
    }

    private void renderSequence(GuiGraphics graphics, TransporterConsoleView view) {
        int x = sequenceCard.x() + 8;
        int w = sequenceCard.width() - 16;
        int y = sequenceCard.y() + 20;
        text.draw(graphics, tr("screen.voidcraft.transporter.core", view.grade().name(),
                tr(view.online() ? "screen.voidcraft.transporter.online" : "screen.voidcraft.transporter.offline")),
                x, y, w, view.online() ? HoloChrome.argb(0xFF, GREEN) : HoloChrome.argb(0xFF, AMBER));
        y += 12;
        String target = view.target() == 0
                ? tr("screen.voidcraft.transporter.target_here", view.destination() + 1)
                : tr("screen.voidcraft.transporter.target_ship", view.target(), view.targetPad() + 1,
                        view.targetPads());
        text.draw(graphics, target + "  " + tr("screen.voidcraft.transporter.distance", view.distanceMetres()), x, y,
                w, TEXT);
        y += 12;
        y = meter(graphics, x, y, w, "screen.voidcraft.transporter.lock_quality", view.lockPermille(),
                view.lockPermille() >= 750 ? GREEN : view.lockPermille() >= 600 ? AMBER : RED);
        y = meter(graphics, x, y, w, "screen.voidcraft.transporter.capacitor", view.capacitorPermille(), TEAL);
        y = meter(graphics, x, y, w, "screen.voidcraft.transporter.heat", view.heatPermille(),
                view.alarm() == ThermalAlarmLevel.NOMINAL ? GREEN : view.alarm() == ThermalAlarmLevel.CRITICAL ? RED
                        : AMBER);
        if (view.sequenceTick() >= 0) {
            HoloChrome.bar(graphics, x, y, w, 4, (w - 2) * Math.min(60, view.sequenceTick()) / 60,
                    HoloChrome.argb(0xE0, TEAL));
            y += 8;
        }
        if (view.cooldownTicks() > 0) {
            text.draw(graphics, tr("screen.voidcraft.transporter.cooldown", (view.cooldownTicks() + 19) / 20), x, y, w,
                    DIM);
            y += 11;
        }
        if (view.selfCountdownTicks() >= 0) {
            text.draw(graphics, tr("screen.voidcraft.transporter.self_countdown",
                    (view.selfCountdownTicks() + 19) / 20), x, y, w, HoloChrome.argb(0xFF, GREEN));
            y += 11;
        }
        text.draw(graphics, tr("screen.voidcraft.transporter.transports", view.transports()), x, y, w, DIM);
        view.lastFault().ifPresent(fault -> text.draw(graphics, tr(fault.translationKey()), x,
                sequenceCard.y() + sequenceCard.height() - 14, w, HoloChrome.argb(0xFF, AMBER)));
    }

    private int meter(GuiGraphics graphics, int x, int y, int w, String key, int permille, int colour) {
        text.draw(graphics, tr(key, permille / 10), x, y, w, DIM);
        HoloChrome.bar(graphics, x, y + 10, w, 3, (w - 2) * Math.max(0, Math.min(1000, permille)) / 1000,
                HoloChrome.argb(0xD0, colour));
        return y + 17;
    }

    private Component headline(Optional<TransporterConsoleView> view) {
        if (view.isEmpty()) {
            return Component.translatable("screen.voidcraft.transporter.connecting");
        }
        TransporterConsoleView value = view.orElseThrow();
        if (!value.bound()) {
            return Component.translatable("voidcraft.transporter.fault.core_offline");
        }
        if (value.standby()) {
            return Component.translatable("screen.voidcraft.transporter.headline.standby");
        }
        return value.stage().map(stage -> Component.translatable("screen.voidcraft.transporter.stage."
                + stage.name().toLowerCase(Locale.ROOT)))
                .orElse(Component.translatable("screen.voidcraft.transporter.headline.ready"));
    }

    private static int headlineColour(Optional<TransporterConsoleView> view) {
        if (view.isEmpty() || !view.orElseThrow().bound() || view.orElseThrow().standby()) {
            return GREY;
        }
        return view.orElseThrow().stage().filter(TransportStage::isInSequence).isPresent() ? GREEN : TEAL;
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
