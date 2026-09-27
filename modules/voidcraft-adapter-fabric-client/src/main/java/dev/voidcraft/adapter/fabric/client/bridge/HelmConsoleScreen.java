package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.HelmConsoleMenu;
import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.helm.HelmConsolePresentation;
import dev.voidcraft.client.helm.HelmConsoleView;
import dev.voidcraft.client.helm.ShipAttitude;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.propulsion.ActuatorExclusionSummary;
import dev.voidcraft.model.propulsion.PropulsionFaultCode;
import java.util.Optional;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import org.joml.Matrix4dc;

/**
 * The Helm console: Issue #166's redesign so a pilot can fly the ship by the instruments — speed
 * and heading, attitude, commanded-versus-achieved thrust, named propulsion problems, and who
 * holds the stick — rather than a velocity triple and two actuator counts.
 *
 * <p>This class gathers and wires; it decides nothing. What the console says is
 * {@link HelmConsolePresentation}'s, built from the physical console's own vanilla
 * {@code ContainerData} (status, velocity, commanded/achieved thrust, named exclusion counts,
 * assists — everything {@code HelmSystem} already commits every tick), plus two inputs no
 * {@code ContainerData} slot can carry: this seat's own render transform for the ship it is
 * aboard ({@link #attitudeOf}, never a new per-tick server cost — see {@code ShipAttitude}), and
 * this seat's own station-lease state off {@code voidcraft:bridge_readout}
 * ({@link BridgeReadoutClientState}), already the per-observer channel Tactical and Captain read.
 * Where it is drawn is {@link HelmConsolePanel}'s.
 *
 * <p>Every maneuver and the emergency stop still submit through the unchanged ten-stage station
 * pipeline by button id, exactly as before this issue — see {@link HelmManeuvers}. No new command
 * kind is added; nothing here reads a station permission Helm does not hold, and nothing reaches
 * into Tactical's or Science's own projections for a target or navigation indicator this station
 * has no entitled path to.
 */
public final class HelmConsoleScreen extends AbstractContainerScreen<HelmConsoleMenu> {

    private final ConsoleAlertStrip alertStrip = new ConsoleAlertStrip();

    private Inputs lastInputs;
    private HelmConsoleView lastView;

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
        int left = leftPos;
        int top = topPos + HelmConsolePanel.BUTTONS_TOP_OFFSET;
        int pitch = HelmConsolePanel.BUTTON_ROW_PITCH;
        maneuver(left + 78, top, HelmManeuvers.FORWARD);
        maneuver(left + 78, top + pitch, HelmManeuvers.BACK);
        maneuver(left + 10, top, HelmManeuvers.PORT);
        maneuver(left + 146, top, HelmManeuvers.STARBOARD);
        maneuver(left + 10, top + pitch, HelmManeuvers.YAW_LEFT);
        maneuver(left + 146, top + pitch, HelmManeuvers.YAW_RIGHT);
        maneuver(left + 10, top + 2 * pitch, HelmManeuvers.UP);
        maneuver(left + 78, top + 2 * pitch, HelmManeuvers.ALL_STOP);
        maneuver(left + 146, top + 2 * pitch, HelmManeuvers.DOWN);
        attitude(left + 10, top + 3 * pitch, HelmManeuvers.PITCH_UP);
        attitude(left + 60, top + 3 * pitch, HelmManeuvers.PITCH_DOWN);
        attitude(left + 110, top + 3 * pitch, HelmManeuvers.ROLL_LEFT);
        attitude(left + 160, top + 3 * pitch, HelmManeuvers.ROLL_RIGHT);
        addRenderableWidget(Button.builder(
                Component.translatable(HelmManeuvers.EMERGENCY_STOP.translationKey()), b -> {
                    if (minecraft != null && minecraft.gameMode != null) {
                        minecraft.gameMode.handleInventoryButtonClick(
                                menu.containerId, HelmManeuvers.EMERGENCY_STOP.buttonId());
                    }
                }).bounds(left + 10, top + 4 * pitch, 196, HelmConsolePanel.BUTTON_HEIGHT).build());
    }

    private void maneuver(int x, int y, HelmManeuvers.Key key) {
        key(x, y, 60, key);
    }

    private void attitude(int x, int y, HelmManeuvers.Key key) {
        key(x, y, 46, key);
    }

    private void key(int x, int y, int width, HelmManeuvers.Key key) {
        addRenderableWidget(Button.builder(Component.translatable(key.translationKey()), b -> {
            if (minecraft != null && minecraft.gameMode != null) {
                minecraft.gameMode.handleInventoryButtonClick(menu.containerId, key.buttonId());
            }
        }).bounds(x, y, width, HelmConsolePanel.BUTTON_HEIGHT).build());
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        AccessibilityConfig accessibility = AccessibilityHolder.get();
        boolean present = menu.status(BridgeStationBlockEntity.IDX_PRESENT) != 0;
        Optional<Long> ship = currentShip();
        Inputs inputs = new Inputs(
                present,
                present ? statusOf(menu.status(BridgeStationBlockEntity.HELM_IDX_STATUS)) : HelmStatus.IDLE,
                present && menu.status(BridgeStationBlockEntity.HELM_IDX_TOKEN_HELD) != 0,
                menu.status(BridgeStationBlockEntity.HELM_IDX_VEL_X) / 100.0,
                menu.status(BridgeStationBlockEntity.HELM_IDX_VEL_Y) / 100.0,
                menu.status(BridgeStationBlockEntity.HELM_IDX_VEL_Z) / 100.0,
                ship.flatMap(this::attitudeOf),
                allocatorFaultOf(present ? menu.status(BridgeStationBlockEntity.HELM_IDX_ALLOCATOR_FAULT) : 0),
                menu.status(BridgeStationBlockEntity.HELM_IDX_THRUST_REQUESTED_X),
                menu.status(BridgeStationBlockEntity.HELM_IDX_THRUST_REQUESTED_Y),
                menu.status(BridgeStationBlockEntity.HELM_IDX_THRUST_REQUESTED_Z),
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
                ship.flatMap(BridgeReadoutClientState::readout)
                        .filter(BridgeReadoutProjection::available)
                        .map(BridgeReadoutProjection::control),
                menu.status(BridgeStationBlockEntity.HELM_IDX_SHIP_ALERT));
        if (!inputs.equals(lastInputs)) {
            lastInputs = inputs;
            lastView = viewOf(inputs);
        }
        HelmConsolePanel.render(
                new HelmConsoleSurface(graphics, font), leftPos, topPos, title, lastView, accessibility);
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
                in.achievedPermille(),
                exclusions,
                in.feasibleCount(), in.excludedCount(), in.degradedCount(),
                (assists & 0x1) != 0, (assists & 0x2) != 0, (assists & 0x4) != 0, (assists & 0x8) != 0,
                in.control(),
                in.shipAlertOrdinal());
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
        return VsClientShipTransforms.shipCarrying(minecraft.player);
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
        Optional<Matrix4dc> transform = VsClientShipTransforms.renderShipToWorld(minecraft.level, shipId);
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
            int shipAlertOrdinal) {
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        alertStrip.draw(graphics, minecraft, leftPos, topPos, imageWidth, imageHeight);
    }
}
