package dev.voidcraft.adapter.fabric.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.BridgeStatusSource;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0192 and the Lumen rule: the computer sets the fire-control arrays' mode with exactly the command Tactical's keys
 * send, from a WEAPONS seat, and Science's {@code sensor_mode} no longer counts them among its arrays.
 */
class LumenFireControlToolTest {

    private static final ShipKey SHIP = new ShipKey(3);

    /** Two fire-control arrays, 71 and 72, and one other array, 9, as the consoles list them. */
    private static final BridgeStatusSource STATUS = new Stub();

    /** Answers only the array lists; every other readout is empty. */
    private static final class Stub implements BridgeStatusSource {

        @Override
        public List<Long> sensorArrayComponentKeys(ShipKey ship) {
            return List.of(9L);
        }

        @Override
        public List<Long> fireControlArrayComponentKeys(ShipKey ship) {
            return List.of(71L, 72L);
        }

        @Override
        public Optional<Long> primarySensorArrayComponentKey(ShipKey ship) {
            return Optional.of(9L);
        }

        @Override
        public Optional<Long> primaryWeaponMountComponentKey(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<Long> primaryLauncherMountComponentKey(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<Long> primaryPointDefenseMountComponentKey(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<int[]> engineeringStatus(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<Long> primaryReactorComponentKey(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<int[]> helmStatus(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<int[]> tacticalStatus(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public Optional<int[]> viewportStatus(ShipKey ship) {
            return Optional.empty();
        }

        @Override
        public dev.voidcraft.model.viewscreen.ViewscreenFeed viewscreenFeed(ShipKey ship,
                dev.voidcraft.model.space.BlockCell viewscreenCell,
                Optional<dev.voidcraft.model.viewscreen.ViewerSelection> saved) {
            throw new UnsupportedOperationException("not asked by a sensor tool");
        }

        @Override
        public dev.voidcraft.model.viewscreen.ViewerStatus viewerStatus(ShipKey ship) {
            throw new UnsupportedOperationException("not asked by a sensor tool");
        }

        @Override
        public Optional<ShipKey> designatedTarget(dev.voidcraft.model.station.SessionKey session, ShipKey ship,
                dev.voidcraft.model.station.StationRole role) {
            return Optional.empty();
        }

        @Override
        public Optional<dev.voidcraft.model.space.ModelVector> mountForward(ShipKey ship, long component) {
            return Optional.empty();
        }

        @Override
        public int shipAlertLevel(ShipKey ship) {
            return 0;
        }

        @Override
        public Optional<Long> nextDesignationToken(dev.voidcraft.model.station.SessionKey session, ShipKey ship,
                dev.voidcraft.model.station.StationRole role) {
            return Optional.empty();
        }
    }

    private static ConsoleActionTool tool(String name) {
        for (ComputerTool tool : ConsoleTools.all()) {
            if (tool.descriptor().name().equals(name)) {
                return (ConsoleActionTool) tool;
            }
        }
        throw new AssertionError("no tool " + name);
    }

    private static ConsoleActionTool.Plan plan(JsonValue.Obj arguments) {
        return tool("fire_control_mode").plan(new ConsoleActionTool.Context(null, arguments, SHIP, STATUS));
    }

    @Test
    void focusChoosesARegionOfThisSeatsContactOrReturnsToAutomaticSelection() {
        var sensors = tool("sensor_mode");
        var choice = JsonValue.object().put("mode", "focus").put("contact_token", 42).put("region", 5).build();
        var selected = assertInstanceOf(ConsoleActionTool.Plan.Submit.class,
                sensors.plan(new ConsoleActionTool.Context(null, choice, SHIP, STATUS)));
        assertEquals(StationCommandKinds.SENSOR_SET_SCAN_FOCUS, selected.kind());
        assertEquals(CommandTarget.NONE, selected.target());
        assertEquals(new CommandPayload.TargetSelectionPayload(42, new dev.voidcraft.model.targeting.AimSpec.Area(
                dev.voidcraft.model.targeting.HullArea.STERN_UPPER)), selected.payload());
        var automatic = JsonValue.object().put("mode", "focus").put("contact_token", 42).build();
        var cleared = assertInstanceOf(ConsoleActionTool.Plan.Submit.class,
                sensors.plan(new ConsoleActionTool.Context(null, automatic, SHIP, STATUS)));
        assertEquals(new CommandPayload.TargetSelectionPayload(42, dev.voidcraft.model.targeting.AimSpec.centre()),
                cleared.payload());
        for (int invalid : new int[] {-1, 6}) {
            var bad = JsonValue.object().put("mode", "focus").put("contact_token", 42).put("region", invalid).build();
            assertInstanceOf(ConsoleActionTool.Plan.Refuse.class,
                    sensors.plan(new ConsoleActionTool.Context(null, bad, SHIP, STATUS)));
        }
    }

    @Test
    void scanTargetLeavesBothContactAndSurveyArrayToTheServer() {
        ConsoleActionTool scan = tool("scan_target");
        assertTrue(scan.descriptor().anyOf().contains(CommandDomain.WEAPONS));
        ConsoleActionTool.Plan.Submit step = assertInstanceOf(ConsoleActionTool.Plan.Submit.class,
                scan.plan(new ConsoleActionTool.Context(null, JsonValue.object().build(), SHIP, STATUS)));
        assertEquals(StationCommandKinds.SENSOR_SCAN_TARGET, step.kind());
        assertEquals(CommandTarget.NONE, step.target());
        assertEquals(new CommandPayload.SensorModePayload(SensorMode.FOCUSED), step.payload());
    }

    @Test
    @DisplayName("with no array named, every fire-control array is set, one Tactical command each")
    void everyArrayByDefault() {
        assertTrue(tool("fire_control_mode").descriptor().anyOf().contains(CommandDomain.WEAPONS));
        ConsoleActionTool.Plan.Sequence all = assertInstanceOf(ConsoleActionTool.Plan.Sequence.class,
                plan(JsonValue.object().put("mode", "focused").build()));
        assertEquals(2, all.steps().size());
        for (int index = 0; index < 2; index++) {
            ConsoleActionTool.Plan.Submit step = all.steps().get(index);
            assertEquals(StationCommandKinds.SENSOR_SET_FIRE_CONTROL_MODE, step.kind());
            assertEquals(new CommandTarget.OnComponent(new ComponentKey(71L + index)), step.target());
            assertEquals(new CommandPayload.SensorModePayload(SensorMode.FOCUSED), step.payload());
        }
    }

    @Test
    @DisplayName("Science's sensor_mode counts only Science's arrays: number 1 is array 9, not a fire-control array")
    void scienceCountsItsOwnArrays() {
        ConsoleActionTool.Plan.Submit science = assertInstanceOf(ConsoleActionTool.Plan.Submit.class,
                tool("sensor_mode").plan(new ConsoleActionTool.Context(null,
                        JsonValue.object().put("array", 1).put("mode", "active").build(), SHIP, STATUS)));
        assertEquals(StationCommandKinds.SENSOR_SET_MODE, science.kind());
        assertEquals(new CommandTarget.OnComponent(new ComponentKey(9L)), science.target());
    }

    @Test
    @DisplayName("a named array is set alone, and a number past the last is refused by name")
    void oneArrayByNumber() {
        ConsoleActionTool.Plan.Submit one = assertInstanceOf(ConsoleActionTool.Plan.Submit.class,
                plan(JsonValue.object().put("mode", "passive").put("array", 2).build()));
        assertEquals(new CommandTarget.OnComponent(new ComponentKey(72L)), one.target());
        assertEquals(new CommandPayload.SensorModePayload(SensorMode.PASSIVE), one.payload());
        assertInstanceOf(ConsoleActionTool.Plan.Refuse.class,
                plan(JsonValue.object().put("mode", "active").put("array", 3).build()));
    }
}
