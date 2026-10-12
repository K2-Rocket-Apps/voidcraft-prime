package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.TacticalTractorButtons;
import dev.voidcraft.client.tactical.TacticalTractorView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.IntConsumer;
import java.util.function.UnaryOperator;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/**
 * The Tractor page's keys (Issue #276, tractor T4; ADR-0081): ten for each emitter block, created once per screen
 * layout at {@link TacticalTractorPanel}'s slots and brought up to date with the page each frame.
 *
 * <p>A key sends the id {@link TacticalTractorButtons} pins for its slot and kind — nothing else, never a
 * ship, a target or a strength — and only while the page says it is live; a greyed key's tooltip says why,
 * and a press on it sends nothing. The server decides what the press aims at and whether a beam latches.
 */
final class TacticalTractorControls {

    private final List<Button> all = new ArrayList<>();
    private final Button[][] keys =
            new Button[TacticalTractorPanel.EMITTERS][TacticalTractorView.KeyKind.values().length];
    private TacticalTractorView view;
    private TacticalTractorView shown;

    /**
     * Creates every key.
     *
     * @param left the panel's left edge
     * @param top the panel's top edge
     * @param add adds a widget to the screen and returns it
     * @param press sends one button id to the server
     */
    void create(int left, int top, UnaryOperator<Button> add, IntConsumer press) {
        Objects.requireNonNull(add, "add");
        Objects.requireNonNull(press, "press");
        all.clear();
        shown = null;
        for (int emitter = 0; emitter < TacticalTractorPanel.EMITTERS; emitter++) {
            for (TacticalTractorView.KeyKind kind : TacticalTractorView.KeyKind.values()) {
                int row = emitter;
                TacticalConsolePanel.Slot slot = TacticalTractorPanel.keySlot(emitter, kind);
                Button button = add.apply(ConsoleButton.command(Component.translatable(labelKey(kind)), pressed -> {
                    if (live(row, kind)) {
                        press.accept(idOf(row + 1, kind));
                    }
                }).bounds(left + slot.x(), top + slot.y(), slot.width(), TacticalTractorPanel.KEY_HEIGHT)
                        .accent(HoloChrome.CONSOLE_TACTICAL).build());
                keys[emitter][kind.ordinal()] = button;
                all.add(button);
            }
        }
    }

    /**
     * Brings every key up to date with the page.
     *
     * @param page the page as last decided
     * @param visible whether the Tractor page is showing at all
     */
    void update(TacticalTractorView page, boolean visible) {
        view = Objects.requireNonNull(page, "page");
        for (Button button : all) {
            button.visible = visible;
        }
        if (!visible) {
            return;
        }
        boolean changed = !page.equals(shown);
        shown = page;
        for (int emitter = 0; emitter < TacticalTractorPanel.EMITTERS; emitter++) {
            boolean present = emitter < page.emitters().size();
            for (TacticalTractorView.KeyKind kind : TacticalTractorView.KeyKind.values()) {
                Button button = keys[emitter][kind.ordinal()];
                button.visible = present;
                if (present) {
                    TacticalTractorView.Command command = page.emitters().get(emitter).key(kind);
                    button.active = command.enabled();
                    if (changed) {
                        button.setTooltip(Tooltip.create(TacticalConsolePanel.componentOf(command.tooltip())));
                    }
                }
            }
        }
    }

    /** @return every key, for the screen's own visibility bookkeeping */
    List<Button> buttons() {
        return List.copyOf(all);
    }

    /** The id a key sends: the one {@link TacticalTractorButtons} pins for its slot and kind. */
    static int idOf(int slot, TacticalTractorView.KeyKind kind) {
        return TacticalTractorButtons.id(slot, TacticalTractorButtons.Key.valueOf(kind.name()));
    }

    /** The lang key a key's label reads. */
    static String labelKey(TacticalTractorView.KeyKind kind) {
        return keyOf("voidcraft.tactical.tractor.key", kind.name());
    }

    private static String keyOf(String prefix, String constant) {
        return prefix + "." + constant.toLowerCase(Locale.ROOT);
    }

    private boolean live(int row, TacticalTractorView.KeyKind kind) {
        return view != null && row < view.emitters().size() && view.emitters().get(row).key(kind).enabled();
    }
}
