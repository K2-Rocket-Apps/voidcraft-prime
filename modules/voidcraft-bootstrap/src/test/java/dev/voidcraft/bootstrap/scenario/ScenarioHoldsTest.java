package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.engine.ShipMoves;
import dev.voidcraft.model.collision.ContactAuthorization.Cause;
import dev.voidcraft.model.hull.HoldOwner;
import dev.voidcraft.model.hull.ShipHolds;
import dev.voidcraft.model.ship.ShipKey;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class ScenarioHoldsTest {

    @BeforeAll
    static void initialiseEngineTypes() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    private final ShipKey ship = new ShipKey(1);
    private final ShipHolds holds = new ShipHolds();
    private final ShipMoves engine = (ShipMoves) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[] {ShipMoves.class}, (proxy, method, args) -> switch (method.getName()) {
                case "holdStill" -> {
                    holds.set((ShipKey) args[0], (HoldOwner) args[1], (boolean) args[2]);
                    yield true;
                }
                case "heldStill" -> holds.ships().contains(args[0]);
                default -> throw new AssertionError(method);
            });
    private final List<Cause> grants = new ArrayList<>();

    private void set(HoldOwner owner, boolean still) {
        assertTrue(ScenarioHolds.set(engine, ship, owner, still, (key, cause) -> grants.add(cause)));
    }

    @Test
    void aHandoffDoesNotGrantSupportBeforeTheLastOwnerLetsGo() {
        set(HoldOwner.BUILD, true);
        set(HoldOwner.DRYDOCK, true);
        set(HoldOwner.BUILD, false);
        assertTrue(grants.isEmpty());
        set(HoldOwner.DRYDOCK, false);
        set(HoldOwner.DRYDOCK, false);
        assertEquals(List.of(Cause.DRYDOCK), grants);
    }

    @Test
    void aCrewHoldKeepsTheShipOffThePad() {
        set(HoldOwner.BUILD, true);
        set(HoldOwner.CREW, true);
        set(HoldOwner.BUILD, false);
        assertTrue(grants.isEmpty());
    }

    @Test
    void aFinishedBuildGetsOnePadGrant() {
        set(HoldOwner.BUILD, true);
        set(HoldOwner.BUILD, false);
        assertEquals(List.of(Cause.SPAWN_PAD), grants);
    }
}
