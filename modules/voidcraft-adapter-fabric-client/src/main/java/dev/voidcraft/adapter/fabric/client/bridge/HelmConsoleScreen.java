package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.gamepad.FocusSurface;
import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.client.gamepad.Focus;
import dev.voidcraft.client.gamepad.Pad.Action;
import dev.voidcraft.client.gamepad.Pad.Sample;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.HelmChatCommands;
import dev.voidcraft.adapter.fabric.bridge.HelmConsoleMenu;
import dev.voidcraft.adapter.fabric.bridge.HelmKeypad;
import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fabric.bridge.HelmNavKeys;
import dev.voidcraft.adapter.fabric.bridge.HelmStatusWords;
import dev.voidcraft.adapter.fabric.client.sensor.HudLayout;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.warp.WarpCamera;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.helm.HelmConsolePresentation;
import dev.voidcraft.client.helm.HelmConsoleView;
import dev.voidcraft.client.helm.HelmNavReadings;
import dev.voidcraft.client.helm.ShipAttitude;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.bridge.NavTargetProjection;
import dev.voidcraft.contract.bridge.TowState;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.model.helm.AutopilotMode;
import dev.voidcraft.model.helm.AutopilotRelease;
import dev.voidcraft.model.helm.AutopilotStatus;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.propulsion.ActuatorExclusionSummary;
import dev.voidcraft.model.propulsion.PropulsionFaultCode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.joml.Matrix4dc;

/**
 * The Helm console: Issue #166's instruments, and Issue #283's throttle, autopilot, waypoint keypad
 * and Helm target.
 *
 * <p>This class gathers and wires; it decides nothing. What the console says is
 * {@link HelmConsolePresentation}'s, built from the physical console's own vanilla
 * {@code ContainerData} (status, velocity, thrust, exclusions, assists, throttle, altitude, the
 * autopilot, and this console's own keypad — two slots for every wide value, see
 * {@link HelmStatusWords}), plus three inputs no {@code ContainerData} slot carries: this seat's own
 * render transform for the ship it is aboard ({@link #attitudeOf}), and this seat's station-lease
 * state and navigation target off {@code voidcraft:bridge_readout}, the per-observer channel.
 * Where it is drawn is {@link HelmConsolePanel}'s.
 *
 * <p>Every key submits through the station pipeline by menu-button id, as before: a maneuver as
 * {@code helm.set_intent}, a throttle step as {@code helm.set_throttle}, an autopilot key as
 * {@code nav.set_autopilot}, Next contact and Clear target as {@code nav.set_target}. Keypad keys
 * change only the console's own waypoint display on the server. The FLIGHT/NAV tabs are this
 * screen's own and send nothing.
 *
 * <p>The throttle bar is a slider (task #35): a press or drag along it shows where the lever would go, and
 * the release sends the one slider id ({@link HelmNavKeys#throttleSetId}) that sets it outright; scrolling
 * over it moves it by 5 %. The setting stays shown until the console reports it, so the bar does not jump
 * back while the press is in flight.
 *
 * <p>The flight view (task #34, ADR-0099) is the same screen with its panel put away: {@link HelmFlightView}'s key or
 * the VIEW tab turns it on, and the camera, {@link HelmFlightHud}'s readings and plot, and the keyboard take over.
 * Each key there presses the panel key of the same name; nothing else changes, so the seat, its lease and its
 * course are the panel's.
 *
 * <p>The chat and command keys open a chat line over the console ({@link HelmCommandScreen}) that
 * comes back here when it is sent or dismissed, without closing the console's menu, so a pilot can
 * type {@code /helm goto x y z} and keep the seat — and the lease — the command is checked against.
 */
public final class HelmConsoleScreen extends AbstractContainerScreen<HelmConsoleMenu> implements FocusSurface {

    /** The page the last Helm screen was left on, so reopening the console keeps the pilot's place. */
    private static HelmConsolePanel.Page lastPage = HelmConsolePanel.Page.FLIGHT;

    private static final Map<Integer, String> TOOLTIPS = Map.of(
            HelmNavKeys.AUTOPILOT_GOTO, "voidcraft.helm.autopilot.goto.tooltip",
            HelmNavKeys.AUTOPILOT_HOLD, "voidcraft.helm.autopilot.hold.tooltip",
            HelmNavKeys.AUTOPILOT_APPROACH, "voidcraft.helm.autopilot.approach.tooltip",
            HelmNavKeys.AUTOPILOT_FOLLOW, "voidcraft.helm.autopilot.follow.tooltip",
            HelmNavKeys.AUTOPILOT_OFF, "voidcraft.helm.autopilot.off.tooltip",
            HelmNavKeys.TARGET_NEXT, "voidcraft.helm.target.next.tooltip",
            HelmNavKeys.KEYPAD_MARK, "voidcraft.helm.keypad.mark.tooltip",
            HelmNavKeys.THROTTLE_BASE, "voidcraft.helm.throttle.tooltip",
            HelmNavKeys.THROTTLE_BASE + 3, "voidcraft.helm.throttle.tooltip",
            HelmNavKeys.POWER_BALANCE, "voidcraft.helm.power.balance.tooltip");

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();

    private HelmConsolePanel.Page page = lastPage;
    private Inputs lastInputs;
    private HelmConsoleView lastView;
    /** A slider drag in progress, in thousandths. */
    private OptionalInt throttleDrag = OptionalInt.empty();
    /** A setting sent and not yet reported back, and until when it is still shown. */
    private OptionalInt throttleSent = OptionalInt.empty();
    private long throttleSentUntilMillis;
    /** Keys held down in the flight view, so a key's auto-repeat presses its maneuver once, not twenty times. */
    private final java.util.Set<Integer> held = new java.util.HashSet<>();

    public HelmConsoleScreen(HelmConsoleMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, Component.translatable("screen.voidcraft.helm_console.title"));
        this.imageWidth = HelmConsolePanel.PANEL_WIDTH;
        this.imageHeight = HelmConsolePanel.PANEL_HEIGHT;
        this.inventoryLabelY = Integer.MIN_VALUE;
        this.titleLabelY = Integer.MIN_VALUE;
    }

    @Override
    protected void init() {
        super.init();
        if (HelmFlightView.on()) {
            // The flight view has no keys on screen: the keyboard flies her (keyPressed).
            return;
        }
        HelmConsolePanel.Slot view = HelmConsolePanel.viewTab();
        addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.helm.page.view"),
                b -> flightView(true))
                .bounds(leftPos + view.x(), topPos + view.y(), view.width(), view.height())
                .tooltip(Tooltip.create(Component.translatable("voidcraft.helm.page.view.tooltip",
                        HelmFlightView.keyNames().get(0))))
                .build());
        for (HelmConsolePanel.Page each : HelmConsolePanel.Page.values()) {
            HelmConsolePanel.Slot slot = HelmConsolePanel.tab(each);
            ConsoleButton tab = ConsoleButton.command(Component.translatable(each == HelmConsolePanel.Page.FLIGHT
                    ? "voidcraft.helm.page.flight" : "voidcraft.helm.page.nav"), b -> showPage(each))
                    .bounds(leftPos + slot.x(), topPos + slot.y(), slot.width(), slot.height()).build();
            // The page that is up is the one that cannot be pressed: the tab reads as selected.
            tab.active = each != page;
            addRenderableWidget(tab);
        }
        for (HelmConsolePanel.Placed key : HelmConsolePanel.commonKeys()) {
            addKey(key);
        }
        for (HelmConsolePanel.Placed key : HelmConsolePanel.pageKeys(page)) {
            addKey(key);
        }
        if (page == HelmConsolePanel.Page.NAV) {
            // Issue #42 (ADR-0169 D7): the star map, over the console, as the chat line is.
            HelmConsolePanel.Slot map = HelmConsolePanel.starMapKey();
            // Issue #43 (ADR-0171 D9): the star map key gives the end of its row to the warp drive's panel, which opens
            // over the console as the map does.
            int warpWidth = Math.max(40, map.width() / 3);
            addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.helm.star_map"),
                    b -> openStarMap())
                    .bounds(leftPos + map.x(), topPos + map.y(), map.width() - warpWidth - 3, map.height())
                    .tooltip(Tooltip.create(Component.translatable("voidcraft.helm.star_map.tooltip")))
                    .build());
            addRenderableWidget(ConsoleButton.command(Component.translatable("voidcraft.warp.panel.key"),
                    b -> openWarp())
                    .bounds(leftPos + map.x() + map.width() - warpWidth, topPos + map.y(), warpWidth, map.height())
                    .tooltip(Tooltip.create(Component.translatable("voidcraft.warp.panel.key.tooltip")))
                    .build());
        }
    }

    private void openWarp() {
        if (minecraft != null) {
            minecraft.setScreen(new dev.voidcraft.adapter.fabric.client.warp.WarpPanelScreen(this,
                    dev.voidcraft.adapter.fabric.client.warp.WarpPanelScreen.From.HELM));
        }
    }

    private void openStarMap() {
        if (minecraft != null) {
            minecraft.setScreen(new dev.voidcraft.adapter.fabric.client.navigation.HelmNavigationMapScreen(this));
        }
    }

    private void flightView(boolean value) {
        HelmFlightView.set(value);
        held.clear();
        rebuildWidgets();
    }

    private void showPage(HelmConsolePanel.Page next) {
        page = next;
        lastPage = next;
        rebuildWidgets();
    }

    private void press(int buttonId) {
        if (minecraft != null && minecraft.gameMode != null) {
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, buttonId);
        }
    }

    @Override
    public void controls(List<Focus> targets) {
        if (!HelmFlightView.on() && menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0) {
            HelmConsolePanel.instrumentControls(targets, leftPos, topPos, page);
        }
    }

    private boolean onThrottleSlider(double mouseX, double mouseY) {
        HelmConsolePanel.Slot slider = HelmConsolePanel.throttleSlider();
        return menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0
                && mouseX >= leftPos + slider.x() && mouseX < leftPos + slider.right()
                && mouseY >= topPos + slider.y() && mouseY < topPos + slider.bottom();
    }

    private void sendThrottle(int permille) {
        int id = HelmNavKeys.throttleSetId(permille);
        press(id);
        throttleSent = HelmNavKeys.throttleSet(id);
        throttleSentUntilMillis = System.currentTimeMillis() + 1500;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == 0 && onThrottleSlider(mouseX, mouseY)) {
            throttleDrag = OptionalInt.of(HelmConsolePanel.throttleAt(mouseX - leftPos));
            return true;
        }
        if (button == 0 && page == HelmConsolePanel.Page.FLIGHT
                && menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0) {
            // ADR-0098: a pip clicked gives its family that many of her twelve; the server rebalances the rest.
            Optional<HelmNavKeys.PowerSetting> setting = HelmConsolePanel.powerAt(mouseX - leftPos, mouseY - topPos);
            if (setting.isPresent()) {
                press(HelmNavKeys.powerSetId(setting.get().family(), setting.get().pips()));
                return true;
            }
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (throttleDrag.isPresent()) {
            throttleDrag = OptionalInt.of(HelmConsolePanel.throttleAt(mouseX - leftPos));
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (throttleDrag.isPresent()) {
            sendThrottle(throttleDrag.getAsInt());
            throttleDrag = OptionalInt.empty();
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        if (delta != 0 && (HelmFlightView.on() || onThrottleSlider(mouseX, mouseY))) {
            int now = throttleSent.orElse(menu.status(BridgeStationBlockEntity.HELM_IDX_THROTTLE_PERMILLE));
            sendThrottle(Math.round(now / 50f) * 50 + (delta > 0 ? 50 : -50));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, delta);
    }

    /** What the throttle bar shows instead of the lever: a drag, or a setting the console has not reported yet. */
    private OptionalInt throttlePreview() {
        if (throttleDrag.isPresent()) {
            return throttleDrag;
        }
        if (throttleSent.isPresent()) {
            boolean reported = menu.status(BridgeStationBlockEntity.HELM_IDX_THROTTLE_PERMILLE)
                    == throttleSent.getAsInt();
            if (reported || System.currentTimeMillis() > throttleSentUntilMillis) {
                throttleSent = OptionalInt.empty();
            }
        }
        return throttleSent;
    }

    private void addKey(HelmConsolePanel.Placed key) {
        ConsoleButton.Builder builder = ConsoleButton.command(Component.translatable(key.translationKey()),
                b -> press(key.buttonId()))
                .bounds(leftPos + key.slot().x(), topPos + key.slot().y(), key.slot().width(), key.slot().height());
        String tooltip = TOOLTIPS.get(key.buttonId());
        if (tooltip != null) {
            builder.tooltip(Tooltip.create(Component.translatable(tooltip)));
        }
        addRenderableWidget(builder.build());
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (HelmFlightView.isToggle(keyCode, scanCode)) {
            flightView(!HelmFlightView.on());
            return true;
        }
        if (WarpCamera.keyPressed(keyCode, scanCode)) {
            return true;
        }
        if (HelmFlightView.on()) {
            OptionalInt maneuver = HelmFlightView.maneuverFor(keyCode, scanCode);
            if (maneuver.isPresent()) {
                if (held.add(keyCode)) {
                    press(maneuver.getAsInt());
                }
                return true;
            }
        }
        if (minecraft != null && minecraft.options.keyChat.matches(keyCode, scanCode)) {
            minecraft.setScreen(new HelmCommandScreen(this, HelmChatCommands.CHAT_PREFIX));
            return true;
        }
        if (minecraft != null && minecraft.options.keyCommand.matches(keyCode, scanCode)) {
            minecraft.setScreen(new HelmCommandScreen(this, "/"));
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        held.remove(keyCode);
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        HoloChrome.batch(graphics, () -> HelmConsolePanel.render(new HelmConsoleSurface(graphics, font), leftPos,
                topPos, title, currentView(), page, accessibility, throttlePreview(),
                BridgeStationBlockEntity.powerOf(menu.status(BridgeStationBlockEntity.HELM_IDX_POWER))));
    }

    /** The panel's readings, re-derived only when what they are read from has changed. */
    private HelmConsoleView currentView() {
        boolean present = menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0;
        Optional<Long> ship = currentShip();
        Optional<BridgeReadoutProjection> readout = ship.flatMap(BridgeReadoutClientState::readout)
                .filter(BridgeReadoutProjection::available);
        Inputs inputs = new Inputs(
                present,
                present ? statusOf(menu.status(BridgeStationBlockEntity.HELM_IDX_STATUS)) : HelmStatus.IDLE,
                present && menu.status(BridgeStationBlockEntity.HELM_IDX_TOKEN_HELD) != 0,
                word(BridgeStationBlockEntity.HELM_IDX_VEL_X) / 100.0,
                word(BridgeStationBlockEntity.HELM_IDX_VEL_Y) / 100.0,
                word(BridgeStationBlockEntity.HELM_IDX_VEL_Z) / 100.0,
                ship.flatMap(this::attitudeOf),
                allocatorFaultOf(present ? menu.status(BridgeStationBlockEntity.HELM_IDX_ALLOCATOR_FAULT) : 0),
                word(BridgeStationBlockEntity.HELM_IDX_THRUST_REQUESTED_X),
                word(BridgeStationBlockEntity.HELM_IDX_THRUST_REQUESTED_Y),
                word(BridgeStationBlockEntity.HELM_IDX_THRUST_REQUESTED_Z),
                menu.status(BridgeStationBlockEntity.HELM_IDX_THRUST_ACHIEVED_PERMILLE),
                menu.status(BridgeStationBlockEntity.HELM_IDX_EXCL_DESTROYED),
                menu.status(BridgeStationBlockEntity.HELM_IDX_EXCL_INOPERATIVE),
                menu.status(BridgeStationBlockEntity.HELM_IDX_EXCL_DISABLED),
                menu.status(BridgeStationBlockEntity.HELM_IDX_EXCL_HEAT_LOCKED),
                menu.status(BridgeStationBlockEntity.HELM_IDX_EXCL_POWER_STARVED),
                menu.status(BridgeStationBlockEntity.HELM_IDX_EXCL_ALIGNMENT_EXCLUDED),
                menu.status(BridgeStationBlockEntity.HELM_IDX_FEASIBLE),
                menu.status(BridgeStationBlockEntity.HELM_IDX_EXCLUDED),
                menu.status(BridgeStationBlockEntity.HELM_IDX_DEGRADED_COUNT),
                menu.status(BridgeStationBlockEntity.HELM_IDX_ASSISTS),
                readout.map(BridgeReadoutProjection::control),
                menu.status(BridgeStationBlockEntity.HELM_IDX_SHIP_ALERT),
                present ? navReadings(readout.map(BridgeReadoutProjection::helm)) : HelmNavReadings.NONE);
        if (!inputs.equals(lastInputs)) {
            lastInputs = inputs;
            lastView = viewOf(inputs);
        }
        return lastView;
    }

    /** The flight view's overlay, over the world the chase camera draws. */
    private void renderFlightView(GuiGraphics graphics) {
        HelmConsoleView view = currentView();
        Optional<HelmFlightHud.Course> course = Optional.empty();
        if (minecraft != null && minecraft.player != null && view.attitude().isPresent()) {
            Optional<HelmFlightHud.Point> destination = lastInputs.nav().autopilot().destination()
                    .map(point -> new HelmFlightHud.Point(point.x() + 0.5, point.z() + 0.5));
            course = Optional.of(HelmFlightHud.Course.of(minecraft.player.getX(), minecraft.player.getZ(),
                    view.attitude().get().headingDegrees(), destination));
        }
        List<String> keys = HelmFlightView.keyNames();
        List<Component> hint = minecraft == null ? List.of() : List.of(
                Component.translatable("voidcraft.helm.flight_view.keys_move", keys.get(0),
                        name(minecraft.options.keyUp) + name(minecraft.options.keyLeft)
                                + name(minecraft.options.keyDown) + name(minecraft.options.keyRight),
                        name(minecraft.options.keyJump) + "/" + name(minecraft.options.keyShift)),
                Component.translatable("voidcraft.helm.flight_view.keys_turn", keys.get(1), keys.get(2),
                        keys.get(3), keys.get(4)));
        if (Gamepad.active()) {
            hint = List.of(Component.translatable("voidcraft.helm.flight_view.pad_move",
                            Gamepad.hint(Action.TABLET, ""), Gamepad.hint(Action.ZOOM_IN, ""),
                            Gamepad.hint(Action.ZOOM_OUT, ""), Gamepad.hint(Action.NEXT, ""),
                            Gamepad.hint(Action.PREVIOUS, "")),
                    Component.translatable("voidcraft.helm.flight_view.pad_turn",
                            Gamepad.hint(Action.ACCEPT, ""), Gamepad.hint(Action.BACK, "")));
        }
        // The combat HUD keeps the top left (ADR-0094): the strip goes beside it, or under it on a narrow screen.
        int[] hud = HudLayout.reservedBox(minecraft == null ? 2 : minecraft.getWindow().getGuiScale());
        HelmFlightHud.render(new HelmConsoleSurface(graphics, font), HelmFlightHud.Layout.of(width, height, hud[0],
                hud[1]), view, BridgeStationBlockEntity.powerOf(menu.status(BridgeStationBlockEntity.HELM_IDX_POWER)),
                course, hint, AccessibilityHolder.get());
    }

    private static String name(net.minecraft.client.KeyMapping key) {
        return HelmFlightView.shortName(key.getTranslatedKeyMessage().getString());
    }

    private int word(int index) {
        return HelmStatusWords.readInt(menu::status, index);
    }

    /** Issue #283's readings, off the console's own slots and this seat's readout; Issue #276's tow row. */
    private HelmNavReadings navReadings(Optional<HelmStationProjection> helm) {
        Optional<NavTargetProjection> navTarget = helm.flatMap(HelmStationProjection::navTarget);
        TowState tow = helm.map(HelmStationProjection::tow).orElse(TowState.NONE);
        boolean hasDestination = menu.status(BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_HAS_DESTINATION) != 0;
        int distanceDecimetres = word(BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_DISTANCE_DM);
        int bearing = menu.status(BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_BEARING);
        int eta = menu.status(BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_ETA_S);
        int release = menu.status(BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_RELEASE);
        HelmNavReadings.Autopilot autopilot = new HelmNavReadings.Autopilot(
                of(AutopilotMode.values(), menu.status(BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_MODE)),
                of(AutopilotStatus.values(), menu.status(BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_STATUS)),
                release > 0 && release <= AutopilotRelease.values().length
                        ? Optional.of(AutopilotRelease.values()[release - 1])
                        : Optional.empty(),
                hasDestination
                        ? Optional.of(new HelmNavReadings.Destination(
                                word(BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_DEST_X),
                                word(BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_DEST_Y),
                                word(BridgeStationBlockEntity.HELM_IDX_AUTOPILOT_DEST_Z)))
                        : Optional.empty(),
                distanceDecimetres >= 0 ? OptionalDouble.of(distanceDecimetres / 10.0) : OptionalDouble.empty(),
                bearing >= 0 ? OptionalInt.of(bearing) : OptionalInt.empty(),
                eta >= 0 ? OptionalInt.of(eta) : OptionalInt.empty());
        int flags = menu.status(BridgeStationBlockEntity.HELM_IDX_KEYPAD_FLAGS);
        HelmNavReadings.Keypad keypad = new HelmNavReadings.Keypad(HelmKeypad.selectedOf(flags), List.of(
                axis(flags, HelmKeypad.X, BridgeStationBlockEntity.HELM_IDX_KEYPAD_X),
                axis(flags, HelmKeypad.Y, BridgeStationBlockEntity.HELM_IDX_KEYPAD_Y),
                axis(flags, HelmKeypad.Z, BridgeStationBlockEntity.HELM_IDX_KEYPAD_Z)));
        return new HelmNavReadings(
                menu.status(BridgeStationBlockEntity.HELM_IDX_THROTTLE_PERMILLE),
                word(BridgeStationBlockEntity.HELM_IDX_ALTITUDE_CM) / 100.0,
                word(BridgeStationBlockEntity.HELM_IDX_VERTICAL_SPEED_CM) / 100.0,
                autopilot,
                keypad,
                navTarget,
                tow,
                (menu.status(BridgeStationBlockEntity.HELM_IDX_ASSISTS)
                        & BridgeStationBlockEntity.HELM_ASSIST_FINE_HOVER) != 0);
    }

    private HelmNavReadings.Axis axis(int flags, int axis, int index) {
        return new HelmNavReadings.Axis(HelmKeypad.enteredOf(flags, axis), HelmKeypad.negativeOf(flags, axis),
                Integer.toUnsignedLong(word(index)));
    }

    private static <E> E of(E[] values, int ordinal) {
        return values[Math.max(0, Math.min(ordinal, values.length - 1))];
    }

    private static HelmConsoleView viewOf(Inputs in) {
        ActuatorExclusionSummary exclusions = new ActuatorExclusionSummary(
                in.exclDestroyed(), in.exclInoperative(), in.exclDisabled(), in.exclHeatLocked(),
                in.exclPowerStarved(), in.exclAlignmentExcluded());
        int assists = in.assistsBitmask();
        return HelmConsolePresentation.viewOf(
                in.present(), in.status(), in.tokenHeld(),
                in.velX(), in.velY(), in.velZ(),
                in.attitude(),
                in.allocatorFault(),
                in.requestedX(), in.requestedY(), in.requestedZ(),
                Math.max(0, Math.min(1000, in.achievedPermille())),
                exclusions,
                in.feasibleCount(), in.excludedCount(), in.degradedCount(),
                (assists & 0x1) != 0, (assists & 0x2) != 0, (assists & 0x4) != 0, (assists & 0x8) != 0,
                (assists & 0x10) != 0, (assists & 0x20) != 0, (assists & 0x40) != 0,
                in.control(),
                in.shipAlertOrdinal(),
                in.nav());
    }

    private static HelmStatus statusOf(int ordinal) {
        HelmStatus[] values = HelmStatus.values();
        return values[Math.max(0, Math.min(ordinal, values.length - 1))];
    }

    /**
     * Decodes {@code HELM_IDX_ALLOCATOR_FAULT}'s wire encoding: {@code 0} for none, else
     * {@code ordinal + 1}.
     *
     * @param wireValue the raw {@code ContainerData} slot
     * @return the fault, empty when {@code wireValue} is {@code 0} or out of range
     */
    private static Optional<PropulsionFaultCode> allocatorFaultOf(int wireValue) {
        PropulsionFaultCode[] values = PropulsionFaultCode.values();
        int index = wireValue - 1;
        if (index < 0 || index >= values.length) {
            return Optional.empty();
        }
        return Optional.of(values[index]);
    }

    private Optional<Long> currentShip() {
        if (minecraft == null || minecraft.player == null) {
            return Optional.empty();
        }
        return ClientShips.engine().shipCarrying(minecraft.player);
    }

    /**
     * This client's own reading of the ship's attitude, off the same render transform Valkyrien
     * Skies already draws the hull with — no new per-tick server work, per Issue #166's
     * performance constraint.
     *
     * @param shipId the ship
     * @return the attitude, empty when this client has no loaded transform for it yet
     */
    private Optional<ShipAttitude> attitudeOf(long shipId) {
        if (minecraft == null || minecraft.level == null) {
            return Optional.empty();
        }
        Optional<Matrix4dc> transform = ClientShips.engine().renderShipToWorld(minecraft.level, shipId);
        return transform.map(ShipAttitude::fromShipToWorld);
    }

    /** What the view was last derived from, compared by value to skip re-deriving an unchanged view. */
    private record Inputs(
            boolean present,
            HelmStatus status,
            boolean tokenHeld,
            double velX,
            double velY,
            double velZ,
            Optional<ShipAttitude> attitude,
            Optional<PropulsionFaultCode> allocatorFault,
            int requestedX,
            int requestedY,
            int requestedZ,
            int achievedPermille,
            int exclDestroyed,
            int exclInoperative,
            int exclDisabled,
            int exclHeatLocked,
            int exclPowerStarved,
            int exclAlignmentExcluded,
            int feasibleCount,
            int excludedCount,
            int degradedCount,
            int assistsBitmask,
            Optional<ControlLeaseProjection> control,
            int shipAlertOrdinal,
            HelmNavReadings nav) {
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (HelmFlightView.on()) {
            // No dimmed background and no panel: the world, from the chase camera, is the point.
            renderFlightView(graphics);
            drawImpact(graphics, height / 4);
            // ADR-0181: an orbit entry being flown, with its numbers, under the flight strip.
            dev.voidcraft.adapter.fabric.client.planet.PlanetTransitionClient.drawHelmApproach(graphics, minecraft,
                    width / 2, height - 60);
            return;
        }
        Focus focus = Gamepad.focus(this);
        if (focus != null) {
            mouseX = focus.cx();
            mouseY = focus.cy();
        }
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        renderTooltip(graphics, mouseX, mouseY);
        if (throttleDrag.isEmpty() && onThrottleSlider(mouseX, mouseY)) {
            Component throttle = Gamepad.active() ? Component.translatable("voidcraft.helm.pad_throttle",
                    Gamepad.hint(Action.ACCEPT, ""), HelmConsolePanel.throttleAt(mouseX - leftPos) / 10)
                    : Component.translatable("voidcraft.helm.throttle.slider.tooltip");
            graphics.renderTooltip(font, font.split(throttle, 220), mouseX, mouseY);
        } else if (page == HelmConsolePanel.Page.FLIGHT
                && HelmConsolePanel.powerAt(mouseX - leftPos, mouseY - topPos).isPresent()) {
            Component power = Gamepad.active() ? Component.translatable("voidcraft.helm.pad_power",
                    Gamepad.hint(Action.ACCEPT, "")) : Component.translatable("voidcraft.helm.power.tooltip");
            graphics.renderTooltip(font, font.split(power, 240), mouseX, mouseY);
        }
        alertStrip.draw(graphics, minecraft, leftPos, topPos, imageWidth, imageHeight);
        drawImpact(graphics, Math.max(2, topPos - 12));
        // ADR-0181: an orbit entry being flown: approach distance, relative speed, ETA and the maneuver's status.
        dev.voidcraft.adapter.fabric.client.planet.PlanetTransitionClient.drawHelmApproach(graphics, minecraft,
                width / 2, Math.min(height - 40, topPos + imageHeight + 6));
    }

    /**
     * Issue #685 (E3): her hull's last collision, in the words of a fire result ({@code IMPACT: FWD HULL 12.4 m/s}),
     * for the ten seconds the server keeps sending it, and above it her collision warning. Text, so it reads with
     * colour and motion turned off.
     */
    private void drawImpact(GuiGraphics graphics, int y) {
        Optional<dev.voidcraft.contract.bridge.HelmStationProjection> helm = currentShip()
                .flatMap(BridgeReadoutClientState::readout)
                .filter(BridgeReadoutProjection::available)
                .map(BridgeReadoutProjection::helm);
        Optional<dev.voidcraft.contract.bridge.HelmImpactProjection> impact =
                helm.flatMap(dev.voidcraft.contract.bridge.HelmStationProjection::lastImpact);
        if (impact.isPresent()) {
            int colour = impact.get().scrape() ? 0xFFFFB000 : 0xFFFF4040;
            graphics.drawCenteredString(font, impact.get().words(), width / 2, y, colour);
            y -= 11;
        }
        // Issue #685 (E3): the collision warning, red for COLLISION, amber for CAUTION, grey for ground with no data.
        Optional<dev.voidcraft.contract.bridge.HelmWarningProjection> warning =
                helm.flatMap(dev.voidcraft.contract.bridge.HelmStationProjection::warning)
                        .filter(dev.voidcraft.contract.bridge.HelmWarningProjection::shown);
        if (warning.isPresent()) {
            int colour = switch (warning.get().band()) {
                case COLLISION -> 0xFFFF4040;
                case CAUTION -> 0xFFFFB000;
                case CLEAR -> 0xFFA0A0A0;
            };
            graphics.drawCenteredString(font, warning.get().words(), width / 2, Math.max(2, y), colour);
        }
    }

    private int lastManeuver = -1;

    public boolean flightActive() {
        return HelmFlightView.on();
    }

    /** The console's VIEW uses discrete presets, unlike the analog stick on a command seat. */
    public boolean padFlight(Sample input) {
        if (!HelmFlightView.on()) {
            lastManeuver = -1;
            return false;
        }
        if (Gamepad.pressed(Action.TABLET)) {
            flightView(false);
            return true;
        }
        HelmManeuvers.Key key = Gamepad.pressed(Action.ACCEPT) ? HelmManeuvers.ALL_STOP
                : Gamepad.held(Action.ZOOM_IN) ? HelmManeuvers.FORWARD
                : Gamepad.held(Action.ZOOM_OUT) ? HelmManeuvers.BACK
                : Gamepad.held(Action.NEXT) ? HelmManeuvers.UP : Gamepad.held(Action.PREVIOUS) ? HelmManeuvers.DOWN
                : input.ly() < -.4 ? HelmManeuvers.PITCH_UP : input.ly() > .4 ? HelmManeuvers.PITCH_DOWN
                : input.lx() < -.4 ? HelmManeuvers.YAW_LEFT : input.lx() > .4 ? HelmManeuvers.YAW_RIGHT
                : input.ry() < -.4 ? HelmManeuvers.ROLL_LEFT : input.ry() > .4 ? HelmManeuvers.ROLL_RIGHT
                : input.rx() < -.4 ? HelmManeuvers.PORT : input.rx() > .4 ? HelmManeuvers.STARBOARD : null;
        int next = key == null ? -1 : key.buttonId();
        if (next != lastManeuver && next >= 0) {
            press(next);
        }
        lastManeuver = next;
        return true;
    }
}
