package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.TacticalBankButtons;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.tactical.TacticalBanksView;
import dev.voidcraft.model.firecontrol.FireMount;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.function.IntConsumer;
import java.util.function.UnaryOperator;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/**
 * The Banks page's keys (Issue #272, ADR-0071): created once per screen layout at
 * {@link TacticalBanksPanel}'s slots, and brought up to date with the page each frame.
 *
 * <p>A key's id is looked up when it is pressed, from the page the operator is looking at — the bank
 * on that row, the mount on that row — through {@link TacticalBankButtons}, so a row that changed under
 * the pointer fires what it now shows. A key is live exactly when the page says so; a greyed key's
 * tooltip says why, and a press on it sends nothing. Every id names the seat's own ship only, and the
 * server decides everything a press leads to.
 */
final class TacticalBanksControls {

    private final List<Button> all = new ArrayList<>();
    private final Button[] bankFire = new Button[TacticalBanksPanel.BANK_ROWS];
    private final Button[] mountFire = new Button[TacticalBanksPanel.MOUNT_ROWS];
    private Button fireAllBearing;
    private Button torpedoSalvo;
    private Button phasers;
    private Button pointDefenseAuto;
    private Button pointDefenseOff;
    private Button pursue;
    private Button nullstar;
    private Button nullstarAuto;
    private Button barrage;
    private Boolean pursuing;
    private Button bankPageButton;
    private Button mountPageButton;
    private int bankPage;
    private int mountPage;
    private TacticalBanksView view;
    private TacticalBanksView shown;
    private int shownBankPage = -1;
    private int shownMountPage = -1;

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
        fireAllBearing = key(add, left, top, TacticalBanksPanel.fireAllBearingSlot(),
                TacticalBanksPanel.BIG_BUTTON_HEIGHT, "voidcraft.tactical.banks.fire_all_bearing",
                () -> OptionalInt.of(TacticalBankButtons.FIRE_ALL_BEARING), press);
        phasers = key(add, left, top, TacticalBanksPanel.phasersSlot(),
                TacticalBanksPanel.BIG_BUTTON_HEIGHT, "voidcraft.tactical.banks.phasers",
                () -> OptionalInt.of(TacticalBankButtons.PHASERS), press);
        torpedoSalvo = key(add, left, top, TacticalBanksPanel.torpedoSalvoSlot(),
                TacticalBanksPanel.BIG_BUTTON_HEIGHT, "voidcraft.tactical.banks.torpedo_salvo",
                () -> OptionalInt.of(TacticalBankButtons.TORPEDO_SALVO), press);
        pointDefenseAuto = key(add, left, top, TacticalBanksPanel.pointDefenseAutoSlot(),
                TacticalBanksPanel.BIG_BUTTON_HEIGHT, "voidcraft.tactical.banks.pd_auto_all",
                () -> OptionalInt.of(TacticalBankButtons.POINT_DEFENSE_AUTO_ALL), press);
        pointDefenseOff = key(add, left, top, TacticalBanksPanel.pointDefenseOffSlot(),
                TacticalBanksPanel.BIG_BUTTON_HEIGHT, "voidcraft.tactical.banks.pd_off_all",
                () -> OptionalInt.of(TacticalBankButtons.POINT_DEFENSE_OFF_ALL), press);
        // ADR-0106: PURSUE & DESTROY the seat's designation, shown above it in the page header.
        pursue = key(add, left, top, TacticalBanksPanel.pursueSlot(), TacticalBanksPanel.BIG_BUTTON_HEIGHT,
                TacticalConsoleScreen.PURSUE_KEY,
                () -> OptionalInt.of(BridgeStationBlockEntity.BUTTON_TACTICAL_PURSUE),
                press);
        pursuing = null;
        // ADR-0151: the only key that launches a Nullstar.
        nullstar = key(add, left, top, TacticalBanksPanel.nullstarSlot(), TacticalBanksPanel.BIG_BUTTON_HEIGHT,
                "voidcraft.tactical.banks.nullstar",
                () -> OptionalInt.of(BridgeStationBlockEntity.BUTTON_TACTICAL_NULLSTAR_LAUNCH), press);
        nullstar.setTooltip(Tooltip.create(Component.translatable("voidcraft.tactical.banks.nullstar.tooltip")));
        nullstarAuto = key(add, left, top, TacticalBanksPanel.nullstarAutoSlot(), TacticalBanksPanel.BIG_BUTTON_HEIGHT,
                "voidcraft.tactical.banks.nullstar_auto.off",
                () -> OptionalInt.of(BridgeStationBlockEntity.BUTTON_TACTICAL_NULLSTAR_AUTO), press);
        nullstarAuto.setTooltip(Tooltip.create(
                Component.translatable("voidcraft.tactical.banks.nullstar_auto.tooltip")));
        // Issue #716: the only key that fires a Capital Barrage.
        barrage = key(add, left, top, TacticalBanksPanel.barrageSlot(), TacticalBanksPanel.BIG_BUTTON_HEIGHT,
                "voidcraft.tactical.banks.barrage",
                () -> OptionalInt.of(BridgeStationBlockEntity.BUTTON_TACTICAL_FLAK_BARRAGE), press);
        for (int row = 0; row < bankFire.length; row++) {
            int index = row;
            bankFire[row] = key(add, left, top, TacticalBanksPanel.bankFireSlot(row),
                    TacticalBanksPanel.BIG_BUTTON_HEIGHT, "voidcraft.tactical.banks.fire", () -> bankId(index), press);
        }
        for (int row = 0; row < mountFire.length; row++) {
            int index = row;
            mountFire[row] = key(add, left, top, TacticalBanksPanel.mountFireSlot(row),
                    TacticalBanksPanel.BIG_BUTTON_HEIGHT, "voidcraft.tactical.banks.fire", () -> mountId(index), press);
        }
        TacticalConsolePanel.Slot bankPageSlot = TacticalBanksPanel.bankPageSlot();
        bankPageButton = add.apply(HoloButton.holo(Component.empty(), button -> bankPage = next(bankPage, bankPages()))
                .bounds(left + bankPageSlot.x(), top + bankPageSlot.y(), bankPageSlot.width(),
                        TacticalConsolePanel.BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.tactical.banks.page.banks.tooltip")))
                .accent(HoloChrome.CONSOLE_TACTICAL).build());
        TacticalConsolePanel.Slot mountPageSlot = TacticalBanksPanel.mountPageSlot();
        mountPageButton = add.apply(HoloButton.holo(Component.empty(),
                        button -> mountPage = next(mountPage, mountPages()))
                .bounds(left + mountPageSlot.x(), top + mountPageSlot.y(), mountPageSlot.width(),
                        TacticalConsolePanel.BUTTON_HEIGHT)
                .tooltip(Tooltip.create(Component.translatable("voidcraft.tactical.banks.page.mounts.tooltip")))
                .accent(HoloChrome.CONSOLE_TACTICAL).build());
        all.add(bankPageButton);
        all.add(mountPageButton);
    }

    /**
     * Brings every key up to date with the page.
     *
     * @param page the page as last decided
     * @param visible whether the Banks page is showing at all
     */
    void update(TacticalBanksView page, boolean visible) {
        view = Objects.requireNonNull(page, "page");
        bankPage = Math.min(bankPage, bankPages() - 1);
        mountPage = Math.min(mountPage, mountPages() - 1);
        for (Button button : all) {
            button.visible = visible;
        }
        if (!visible) {
            return;
        }
        boolean changed = !page.equals(shown) || bankPage != shownBankPage || mountPage != shownMountPage;
        shown = page;
        shownBankPage = bankPage;
        shownMountPage = mountPage;
        command(fireAllBearing, page.fireAllBearing(), changed);
        command(torpedoSalvo, page.torpedoSalvo(), changed);
        command(phasers, page.phasers(), changed);
        command(pointDefenseAuto, page.pointDefense(), changed);
        command(pointDefenseOff, page.pointDefense(), changed);
        command(barrage, page.barrage(), changed);
        for (int row = 0; row < bankFire.length; row++) {
            int index = bankPage * TacticalBanksPanel.BANK_ROWS + row;
            boolean present = index < page.banks().size();
            bankFire[row].visible = present;
            if (present) {
                command(bankFire[row], page.banks().get(index).fire(), changed);
            }
        }
        for (int row = 0; row < mountFire.length; row++) {
            int index = mountPage * TacticalBanksPanel.MOUNT_ROWS + row;
            boolean present = index < page.mounts().size();
            mountFire[row].visible = present;
            if (present) {
                TacticalBanksView.MountRow mount = page.mounts().get(index);
                boolean reachable = mountKey(mount).isPresent();
                TacticalBanksView.Command fire = reachable ? mount.fire()
                        : new TacticalBanksView.Command(false, ConsoleText.of("voidcraft.tactical.banks.mount.beyond"));
                command(mountFire[row], fire, changed);
            }
        }
        bankPageButton.visible = bankPages() > 1;
        mountPageButton.visible = mountPages() > 1;
        bankPageButton.setMessage(Component.translatable("voidcraft.tactical.banks.page", bankPage + 1, bankPages()));
        mountPageButton.setMessage(
                Component.translatable("voidcraft.tactical.banks.page", mountPage + 1, mountPages()));
    }

    void nullstarAuto(boolean enabled) {
        if (nullstarAuto != null) {
            nullstarAuto.setMessage(Component.translatable(enabled ? "voidcraft.tactical.banks.nullstar_auto.on"
                    : "voidcraft.tactical.banks.nullstar_auto.off"));
        }
    }

    /**
     * The PURSUE key reads DISENGAGE while a pursuit runs, and says what it does in its tooltip (ADR-0106).
     *
     * @param running whether this ship's ENGAGE ALL is running under pursuit rules
     */
    void pursuing(boolean running) {
        if (pursue == null || Boolean.valueOf(running).equals(pursuing)) {
            return;
        }
        pursuing = running;
        pursue.setMessage(Component.translatable(running ? TacticalConsoleScreen.DISENGAGE_KEY
                : TacticalConsoleScreen.PURSUE_KEY));
        pursue.setTooltip(Tooltip.create(Component.translatable(running
                ? TacticalConsoleScreen.PURSUE_DISENGAGE_TOOLTIP_KEY : TacticalConsoleScreen.PURSUE_TOOLTIP_KEY)));
    }

    /** @return the bank table's page, from 0 */
    int bankPage() {
        return bankPage;
    }

    /** @return the mount list's page, from 0 */
    int mountPage() {
        return mountPage;
    }

    /** @return every key, for the screen's own visibility bookkeeping */
    List<Button> buttons() {
        return List.copyOf(all);
    }

    private int bankPages() {
        return view == null ? 1 : TacticalBanksPanel.pages(view.banks().size(), TacticalBanksPanel.BANK_ROWS);
    }

    private int mountPages() {
        return view == null ? 1 : TacticalBanksPanel.pages(view.mounts().size(), TacticalBanksPanel.MOUNT_ROWS);
    }

    private static int next(int page, int pages) {
        return (page + 1) % Math.max(1, pages);
    }

    private OptionalInt bankId(int row) {
        int index = bankPage * TacticalBanksPanel.BANK_ROWS + row;
        if (view == null || index >= view.banks().size() || !view.banks().get(index).fire().enabled()) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(TacticalBankButtons.bank(view.banks().get(index).bank()));
    }

    private OptionalInt mountId(int row) {
        int index = mountPage * TacticalBanksPanel.MOUNT_ROWS + row;
        if (view == null || index >= view.mounts().size() || !view.mounts().get(index).fire().enabled()) {
            return OptionalInt.empty();
        }
        return mountKey(view.mounts().get(index));
    }

    /** The mount list's key for one mount, when its slot has one (W1..W64, L1..L16). */
    static OptionalInt mountKey(TacticalBanksView.MountRow mount) {
        if (mount.mount() == FireMount.WEAPON && mount.slot() <= TacticalBankButtons.WEAPON_MOUNT_KEYS) {
            return OptionalInt.of(TacticalBankButtons.weaponMount(mount.slot()));
        }
        if (mount.mount() == FireMount.LAUNCHER && mount.slot() <= TacticalBankButtons.LAUNCHER_MOUNT_KEYS) {
            return OptionalInt.of(TacticalBankButtons.launcherMount(mount.slot()));
        }
        return OptionalInt.empty();
    }

    private Button key(UnaryOperator<Button> add, int left, int top, TacticalConsolePanel.Slot slot, int height,
            String labelKey, java.util.function.Supplier<OptionalInt> id, IntConsumer press) {
        Button button = add.apply(ConsoleButton.command(Component.translatable(labelKey), pressed -> {
            OptionalInt resolved = id.get();
            if (resolved.isPresent()) {
                press.accept(resolved.getAsInt());
            }
        }).bounds(left + slot.x(), top + slot.y(), slot.width(), height)
                .accent(HoloChrome.CONSOLE_TACTICAL).build());
        all.add(button);
        return button;
    }

    private static void command(Button button, TacticalBanksView.Command command, boolean changed) {
        button.active = command.enabled();
        if (changed) {
            button.setTooltip(Tooltip.create(TacticalConsolePanel.componentOf(command.tooltip())));
        }
    }
}
