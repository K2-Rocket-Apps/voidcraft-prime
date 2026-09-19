package dev.voidcraft.adapter.fabric.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The client's own tick clock and its one store, mirroring {@code WeaponFireClientStateTest}.
 *
 * <p>Both properties matter for the same reason: a plume ages on this counter rather than on the
 * world's game time, so it expires even when the world's clock is frozen, and a reconnecting
 * client must not carry a burn into a session whose ship ids may have been re-minted.
 */
class ThrusterPlumeClientStateTest {

    @Test
    @DisplayName("the clock advances one tick at a time and never goes backwards")
    void clockAdvances() {
        long before = ThrusterPlumeClientState.tick();

        ThrusterPlumeClientState.advanceTick();
        ThrusterPlumeClientState.advanceTick();

        assertEquals(before + 2L, ThrusterPlumeClientState.tick());
    }

    @Test
    @DisplayName("resetting drops every ship, which is what a disconnect and a join both do")
    void resetDropsEveryShip() {
        long tick = ThrusterPlumeClientState.tick();
        ThrusterPlumeClientState.effects().accept(
                77L,
                List.of(ActuatorPlumeSample.of(
                        new ModelPoint(0.0, 0.0, -8.0), new ModelVector(0.0, 0.0, 1.0),
                        ActuatorClass.MAIN_ENGINE, 0.9, false)),
                tick);
        assertTrue(ThrusterPlumeClientState.effects().activePlumeCount(tick, 0.0) > 0);

        ThrusterPlumeClientState.reset();

        assertEquals(0, ThrusterPlumeClientState.effects().activePlumeCount(tick, 0.0));
    }
}
