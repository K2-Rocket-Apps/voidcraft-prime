package dev.voidcraft.bootstrap.computer;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.application.computer.ToolReply;
import dev.voidcraft.contract.warp.WarpChaseProjection;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.warp.Warp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0187 C9: Lumen reads the Helm chase page, the same page the Helm's crew are sent. */
class LumenChaseReadTest {

    private static final ShipKey SHIP = new ShipKey(8);

    private static ComputerTool status(java.util.function.Function<ShipKey, Optional<WarpChaseProjection>> chase) {
        return new SystemReadTools(ship -> Optional.empty(), ship -> Optional.empty()).withChase(chase).all()
                .stream().filter(tool -> tool.descriptor().name().equals("ship_system_status"))
                .findFirst().orElseThrow();
    }

    private static String read(ComputerTool status) {
        LumenCaller caller = new LumenCaller(new ActorKey(1), "Ana", Optional.of(SHIP), ComputerStatus.NO_CORE,
                Optional.empty());
        ToolReply reply = status.invoke(caller, JsonValue.object().put("system", "chase").build(),
                new TickStamp(1L));
        return reply.toString();
    }

    @Test
    void theChasePageIsReadWithItsHandlesReckoningAndWords() {
        WarpChaseProjection page = new WarpChaseProjection(List.of(
                new WarpChaseProjection.Row(3, "In pursuit", Optional.of(Warp.Kind.TRANSWARP), 1, "Sol",
                        "Alpha Centauri", 250, 4_000, 0, Optional.of(new WarpChaseProjection.Catch(
                                Warp.Refusal.NONE, 340, 410, 4, 2))),
                new WarpChaseProjection.Row(7, "Warp field", Optional.empty(), 0, "", "", 0, -1, 0, Optional.of(
                        new WarpChaseProjection.Catch(Warp.Refusal.LANE_NOT_READ, 0, 0, 4, 0)))),
                3, WarpChaseProjection.Side.ABOVE, Warp.ChaseJoin.PURSUING, 1, 6);
        ComputerTool status = status(ship -> ship.equals(SHIP) ? Optional.of(page) : Optional.empty());
        String body = read(status);

        assertTrue(body.contains("pursuing"), body);
        assertTrue(body.contains("chased=Num[value=3]"), body);
        assertTrue(body.contains("above"), body);
        assertTrue(body.contains("Alpha Centauri"), body);
        assertTrue(body.contains("catchSeconds=Num[value=17]"), body);
        assertTrue(body.contains("catchPercent=Num[value=41]"), body);
        assertTrue(body.contains(Warp.Refusal.LANE_NOT_READ.text()), body);
        assertTrue(body.contains(Warp.Refusal.LANE_NOT_READ.fix()), body);
        assertTrue(status.descriptor().description().contains("chase"));
        assertTrue(status.descriptor().description().length() <= 700);
    }

    @Test
    void theManualExplainsTheChaseWithTheRulesItIsDecidedBy() {
        assertTrue(LumenManual.topics().contains("slipstream"), LumenManual.topics().toString());
        String text = LumenManual.text("slipstream");
        assertTrue(text.contains("SLIPSTREAM"), text);
        assertTrue(text.contains("behind, above or below"), text);
        assertTrue(text.contains("capital warp scanner"), text);
        assertTrue(text.contains(dev.voidcraft.domain.warp.SlipstreamSolve.JOIN_MIN_TICKS / 20 + " seconds"), text);
        assertTrue(text.contains("reach her before she reaches the end of her lane"), text);
        assertTrue(text.contains("never arrive before her"), text);
        assertTrue(text.contains("ship_system_status"), text);
    }

    @Test
    void withNoPageItSaysSo() {
        String body = read(status(ship -> Optional.empty()));
        assertTrue(body.contains("explanation"), body);
        assertTrue(body.contains("no chase"), body);
    }
}
