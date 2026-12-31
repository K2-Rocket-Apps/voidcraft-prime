package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.station.CourseKeeping;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The owner's playtest of {@code scenario warp 7} (2026-12-28, play7/server.log): all seven arms were ACCEPTED in one
 * tick, and only the last was APPLIED. Every developer seat was the next incarnation of one reserved session, so each
 * seat opened closed the one before it and its queued order with it; the others waited for the autopilot's next try,
 * a ship a time, and the seven engaged three seconds apart instead of together. Here seven ships are ordered in one
 * tick through the same developer station path the scenario uses, and the shipped bus and warp handler must apply
 * every one, in the order given, with the pipeline's own rules (role, lease, replay) still deciding.
 */
class DevStationCommandsSeveralShipsTest {

    private static final CourseKeeping KEEPING = (session, tick) -> false;

    @ParameterizedTest
    @EnumSource(value = Warp.Intent.class, names = {"ARM", "CONFIRM", "ENGAGE"})
    void sevenShipsOrderedInOneTickAreAllAppliedInOrder(Warp.Intent intent) {
        DevCommandFixtureHarness harness = new DevCommandFixtureHarness();
        List<ShipHandle> ships = new ArrayList<>();
        ships.add(harness.handle());
        for (int i = 1; i < 7; i++) {
            ships.add(harness.addPlateShip(new WorldPoint(1000 + 100 * i, 70, 2000)));
        }
        for (ShipHandle ship : ships) {
            harness.context().stations().bind(ship.ship(), StationRoles.HELM, new BlockCell(4, 2, 4),
                    ControlSharing.EXCLUSIVE, harness.currentTick());
            harness.context().stations().bind(ship.ship(), StationRoles.ENGINEERING, new BlockCell(5, 2, 5),
                    ControlSharing.EXCLUSIVE, harness.currentTick());
        }
        harness.drainStations();
        StationCommandKind kind = intent == Warp.Intent.CONFIRM ? StationCommandKinds.WARP_ENGINEERING
                : StationCommandKinds.WARP_HELM;
        // The scenario's order: the player's own ship first, then the rest, all on one tick.
        for (ShipHandle ship : ships) {
            String answer = harness.context().stationCommands().warp(harness.context(), ship, harness.actor(), kind,
                    new CommandPayload.WarpPayload(intent));
            assertTrue(answer.startsWith("ACCEPTED " + kind.id()), answer);
        }
        harness.advanceTick();
        List<CommandAcknowledgement> drained = harness.drainStations();
        harness.context().stationCommands().report(harness.context().stationGateway(), drained,
                harness.currentTick(), KEEPING);

        assertEquals(7, drained.size(), drained::toString);
        for (CommandAcknowledgement ack : drained) {
            assertEquals(CommandStatus.APPLIED, ack.status(), ack.toString());
        }
        String actor = intent == Warp.Intent.CONFIRM ? "ENGINEERING" : "HELM";
        List<String> want = new ArrayList<>();
        for (ShipHandle ship : ships) {
            want.add(ship.ship().value() + " " + intent + " " + actor + " " + harness.currentTick().tick());
        }
        assertEquals(want, harness.warpOrders(), "each ship's order applied once, in order, on the same tick");
        assertEquals(7, harness.context().stationCommands().outcomes().stream()
                .filter(line -> line.contains("was APPLIED")).count(), () -> harness.context().stationCommands()
                .outcomes().toString());
        for (CommandAcknowledgement ack : drained) {
            assertTrue(harness.context().stationGateway().stationOfSession(ack.session()).isEmpty(),
                    "every developer seat is closed once its order has drained: " + ack.session());
        }
        assertEquals(0, harness.context().stationCommands().pendingCount());
    }

    @ParameterizedTest
    @EnumSource(value = Warp.Intent.class, names = {"ARM", "ENGAGE"})
    void aLeaseSomebodyHoldsStillRefusesEachShipOnItsOwn(Warp.Intent intent) {
        // The pipeline's rules are kept per ship: a Helm held by somebody else refuses that ship's order alone.
        DevCommandFixtureHarness harness = new DevCommandFixtureHarness();
        ShipHandle second = harness.addPlateShip(new WorldPoint(1100, 70, 2000));
        for (ShipHandle ship : List.of(harness.handle(), second)) {
            harness.context().stations().bind(ship.ship(), StationRoles.HELM, new BlockCell(4, 2, 4),
                    ControlSharing.EXCLUSIVE, harness.currentTick());
        }
        harness.drainStations();
        var helm = harness.context().stations().stationsOf(harness.ship()).get(0);
        var held = new dev.voidcraft.model.station.SessionKey(harness.actor().value(), 1L);
        assertTrue(harness.context().stationGateway().openSession(held, harness.actor(), harness.handle(), helm.id(),
                dev.voidcraft.model.station.StationAccessMode.SERVER, harness.currentTick()).isAvailable());
        assertTrue(harness.context().stationGateway().acquire(held, harness.currentTick()).isAvailable());
        String first = harness.context().stationCommands().warp(harness.context(), harness.handle(), harness.actor(),
                StationCommandKinds.WARP_HELM, new CommandPayload.WarpPayload(intent));
        assertTrue(first.startsWith("refused, "), first);
        String other = harness.context().stationCommands().warp(harness.context(), second, harness.actor(),
                StationCommandKinds.WARP_HELM, new CommandPayload.WarpPayload(intent));
        assertTrue(other.startsWith("ACCEPTED"), other);
        harness.advanceTick();
        harness.drainStations();
        assertEquals(List.of(second.ship().value() + " " + intent + " HELM " + harness.currentTick().tick()),
                harness.warpOrders());
    }
}
