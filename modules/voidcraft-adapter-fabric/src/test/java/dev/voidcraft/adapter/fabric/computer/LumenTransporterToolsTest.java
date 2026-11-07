package dev.voidcraft.adapter.fabric.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.transporter.TransporterConsoles;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.transporter.TransporterCameraReport;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import dev.voidcraft.model.transporter.TransporterProjectionView;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Plan section 17.3: every transporter tool submits the command its console key does, and nothing else. */
class LumenTransporterToolsTest {

    private static final ShipKey SHIP = new ShipKey(3);

    @AfterEach
    void forget() {
        TransporterConsoles.clear();
    }

    private static ConsoleActionTool tool(String name) {
        for (ComputerTool tool : ConsoleTools.all()) {
            if (tool.descriptor().name().equals(name)) {
                return (ConsoleActionTool) tool;
            }
        }
        throw new AssertionError("no tool " + name);
    }

    private static ConsoleActionTool.Plan plan(String name, JsonValue.Obj arguments) {
        return tool(name).plan(new ConsoleActionTool.Context(null, arguments, SHIP, null));
    }

    private static ConsoleActionTool.Plan.Submit submitted(String name, JsonValue.Obj arguments,
            StationCommandKind kind) {
        ConsoleActionTool.Plan plan = plan(name, arguments);
        ConsoleActionTool.Plan.Submit submit = assertInstanceOf(ConsoleActionTool.Plan.Submit.class, plan,
                name + " planned " + plan);
        assertEquals(kind, submit.kind(), name);
        return submit;
    }

    @Test
    void eachToolSubmitsItsConsoleKeysCommandOnTheShipsFirstInstallation() {
        TransporterConsoles.install(new FakeSource(Optional.of(new TransporterConsoles.Installation(5,
                List.of(10L, 11L)))));
        JsonValue.Obj none = JsonValue.object().build();
        assertEquals(new CommandPayload.TransporterTargetPayload(5, 11, 10),
                submitted("transporter_select_target", JsonValue.object().put("source_pad", 2)
                        .put("destination_pad", 1).build(), StationCommandKinds.TRANSPORTER_SELECT_TARGET)
                        .payload());
        assertEquals(new CommandPayload.TransporterCorePayload(5),
                submitted("transporter_lock", none, StationCommandKinds.TRANSPORTER_LOCK).payload());
        assertEquals(new CommandPayload.TransporterEnergizePayload(5, 0),
                submitted("transporter_energize", none, StationCommandKinds.TRANSPORTER_ENERGIZE).payload());
        assertEquals(new CommandPayload.TransporterCorePayload(5),
                submitted("transporter_abort", none, StationCommandKinds.TRANSPORTER_ABORT).payload());
        assertEquals(new CommandPayload.TransporterRecallPayload(42, true),
                submitted("transporter_recall_crew", JsonValue.object().put("communicator", 42)
                        .put("emergency", true).build(), StationCommandKinds.TRANSPORTER_RECALL_CREW).payload());
        assertEquals(new CommandPayload.TransportWindowPayload(dev.voidcraft.model.shield.ShieldRegion.PORT, 100),
                submitted("shield_request_transport_window", JsonValue.object().put("face", "port")
                        .put("seconds", 5).build(), StationCommandKinds.SHIELD_OPEN_TRANSPORT_WINDOW).payload());
        assertInstanceOf(ConsoleActionTool.Plan.Refuse.class, plan("transporter_select_target",
                JsonValue.object().put("source_pad", 3).put("destination_pad", 1).build()), "no third pad");
    }

    @Test
    void aShipWithNoTransporterIsRefusedInWordsAndNoToolTakesCoordinatesOrIsInvoluntary() {
        TransporterConsoles.install(new FakeSource(Optional.empty()));
        ConsoleActionTool.Plan.Refuse refused = assertInstanceOf(ConsoleActionTool.Plan.Refuse.class,
                plan("transporter_lock", JsonValue.object().build()));
        assertTrue(refused.explanation().contains("no transporter"));
        for (ComputerTool tool : ConsoleTools.all()) {
            String name = tool.descriptor().name();
            if (name.startsWith("transporter_")) {
                assertTrue(tool.descriptor().anyOf().contains(CommandDomain.TRANSPORTER), name);
                assertTrue(!name.contains("involuntary"), name);
                String schema = tool.descriptor().parameters().toJson();
                assertTrue(!schema.contains("\"x\"") && !schema.contains("coordinate"), name + " takes coordinates");
            }
        }
    }

    @Test
    void choosingATargetPressesTheConsolesOwnKeyAndIsRefusedInWordsWhereAClickWouldBe() {
        TransporterConsoleView base = TransporterConsoleView.UNBOUND;
        List<TransporterConsoleView.ShipRow> ships = List.of(
                new TransporterConsoleView.ShipRow(-1, 0, -1, -1, 0, TransporterConsoleView.Relation.OWN, true,
                        Optional.empty()),
                new TransporterConsoleView.ShipRow(90, 0, 320, 1, 16, TransporterConsoleView.Relation.FRIENDLY,
                        false, Optional.empty()),
                new TransporterConsoleView.ShipRow(180, 90, -1, 0, 4, TransporterConsoleView.Relation.HOSTILE,
                        false, Optional.of(dev.voidcraft.model.transporter.TransportFaultCode.NOT_AUTHORIZED)));
        TransporterConsoleView view = new TransporterConsoleView(true, 5, base.grade(), true, false, base.stage(),
                base.sequenceTick(), 0, 0, base.alarm(), 0, -1, 0, -1, -1, List.of(), Optional.empty(), 0, 0, -1, 0,
                0, 0, List.of(), List.of(), -1, base.scan(), List.of(), List.of(), base.involuntary(), List.of(),
                false, base.path(), Optional.empty(), base.deployment(), base.stations(), List.of(), ships);
        CommandPayload.TransporterTargetPayload toPad = new CommandPayload.TransporterTargetPayload(5, 10, 77, 900);
        java.util.List<Integer> pressed = new java.util.ArrayList<>();
        TransporterConsoles.install(new FakeSource(Optional.of(new TransporterConsoles.Installation(5, List.of(10L))),
                Optional.of(view), button -> {
                    pressed.add(button);
                    return button == TransporterConsoles.BUTTON_SHIP_BASE + 1 ? Optional.of(new TransporterConsoles
                            .Press(StationCommandKinds.TRANSPORTER_SELECT_TARGET, toPad)) : Optional.empty();
                }));
        assertEquals(toPad, submitted("transporter_choose", JsonValue.object().put("target", "Ship 2").build(),
                StationCommandKinds.TRANSPORTER_SELECT_TARGET).payload());
        assertEquals(List.of(TransporterConsoles.BUTTON_SHIP_BASE + 1), pressed, "the SHIPS row's own key");
        ConsoleActionTool.Plan.Refuse hostile = assertInstanceOf(ConsoleActionTool.Plan.Refuse.class,
                plan("transporter_choose", JsonValue.object().put("target", "ship 3").build()));
        assertTrue(hostile.explanation().contains("not authorized"), hostile.explanation());
        ConsoleActionTool.Plan.Refuse unknown = assertInstanceOf(ConsoleActionTool.Plan.Refuse.class,
                plan("transporter_choose", JsonValue.object().put("target", "ship 9").build()));
        assertTrue(unknown.explanation().contains("transporter_targets"), unknown.explanation());
        assertEquals(1, pressed.size(), "nothing pressed for a refused or unknown target");
    }

    private record FakeSource(Optional<TransporterConsoles.Installation> installation,
            Optional<TransporterConsoleView> computer,
            java.util.function.IntFunction<Optional<TransporterConsoles.Press>> keys)
            implements TransporterConsoles.Source {

        FakeSource(Optional<TransporterConsoles.Installation> installation) {
            this(installation, Optional.empty(), button -> Optional.empty());
        }

        @Override
        public Optional<TransporterConsoleView> computerView(ShipKey ship) {
            return computer;
        }

        @Override
        public Optional<TransporterConsoles.Press> computerPress(ShipKey ship, int button) {
            return keys.apply(button);
        }

        @Override
        public TransporterConsoleView view(ShipKey ship, BlockCell console, long tick) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<TransporterConsoles.Press> press(ShipKey ship, BlockCell console, int button) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<TransporterProjectionView> projection(ShipKey ship, BlockCell console,
                TransporterCameraReport camera, long tick) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<TransporterConsoles.ConsolePlace> consoleWorld(ShipKey ship, BlockCell console) {
            throw new UnsupportedOperationException();
        }

        @Override
        public TransporterProjectionView forObserver(ShipKey ship, UUID observer, UUID operator,
                TransporterProjectionView full) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<TransporterConsoles.Installation> installation(ShipKey ship) {
            return installation;
        }
    }
}
