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

    private record FakeSource(Optional<TransporterConsoles.Installation> installation)
            implements TransporterConsoles.Source {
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
