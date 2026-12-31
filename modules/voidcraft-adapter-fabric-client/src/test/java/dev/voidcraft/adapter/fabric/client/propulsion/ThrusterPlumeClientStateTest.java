package dev.voidcraft.adapter.fabric.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.vs.client.propulsion.ThrusterTrailHistory;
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
    @DisplayName("what is drawn goes dark on the tick a cut arrives, while the sound still hears it fade")
    void theDrawnSetEndsWithTheCut() {
        long tick = ThrusterPlumeClientState.tick();
        ThrusterPlumeClientState.effects().accept(7, List.of(ActuatorPlumeSample.of(
                ModelPoint.ORIGIN, new ModelVector(0, 0, 1), ActuatorClass.MAIN_ENGINE, 1, false)), tick);
        assertEquals(1, ThrusterPlumeClientState.drawn().size());
        ThrusterPlumeClientState.effects().accept(7, List.of(), tick);

        assertTrue(ThrusterPlumeClientState.drawn().isEmpty(), "no flame the frame after a cut");
        assertEquals(1, ThrusterPlumeClientState.effects().exhaust(tick, 0.0).size(), "the sound's fade");
        ThrusterPlumeClientState.reset();
    }

    @Test
    void secondaryViewsCannotReplaceThePrimaryLevelOrClearItsBurn() {
        Object primary = new Object();
        Object other = new Object();
        ThrusterPlumeClientState.observeLevel(primary);
        long tick = ThrusterPlumeClientState.tick();
        ThrusterPlumeClientState.effects().accept(7, List.of(ActuatorPlumeSample.of(
                ModelPoint.ORIGIN, new ModelVector(0, 0, 1),
                ActuatorClass.MAIN_ENGINE, 1, false)), tick);
        assertTrue(!ThrusterPlumeClientState.beginRender(other, true));
        assertTrue(ThrusterPlumeClientState.beginRender(primary, true));
        assertEquals(1, ThrusterPlumeClientState.effects().freshExhaust(tick).size());
        ThrusterPlumeClientState.reset();
    }

    @Test
    void resourceReloadDropsWakeButRetainsFreshAuthoritativeBurn() {
        long tick = ThrusterPlumeClientState.tick();
        var burn = ActuatorPlumeSample.of(ModelPoint.ORIGIN, new ModelVector(0, 0, 1),
                ActuatorClass.MAIN_ENGINE, 1, false);
        ThrusterPlumeClientState.effects().accept(7, List.of(burn), tick);
        ThrusterPlumeClientState.trails().advance(tick,
                List.of(new ThrusterTrailHistory.Source(7, ModelPoint.ORIGIN, burn,
                        new ThrusterTrailHistory.WorldPoint(0, 0, 0))));
        ThrusterPlumeClientState.resourceReloaded();
        assertTrue(ThrusterPlumeClientState.trails().snapshot(tick).isEmpty());
        assertEquals(1, ThrusterPlumeClientState.effects().freshExhaust(tick).size());
        ThrusterPlumeClientState.reset();
    }

    @Test
    void levelIdentityChangeClearsBurnsAndWorldSpaceWake() {
        Object first = new Object();
        Object second = new Object();
        long tick = ThrusterPlumeClientState.tick();
        ActuatorPlumeSample burn = ActuatorPlumeSample.of(ModelPoint.ORIGIN,
                new ModelVector(0, 0, 1), ActuatorClass.MAIN_ENGINE, 1, false);
        ThrusterPlumeClientState.observeLevel(first);
        ThrusterPlumeClientState.effects().accept(7, List.of(burn), tick);
        ThrusterPlumeClientState.trails().advance(tick,
                List.of(new ThrusterTrailHistory.Source(7, ModelPoint.ORIGIN, burn,
                        new ThrusterTrailHistory.WorldPoint(0, 0, 0))));

        ThrusterPlumeClientState.observeLevel(first);
        assertEquals(1, ThrusterPlumeClientState.trails().snapshot(tick).size());
        ThrusterPlumeClientState.observeLevel(second);
        assertTrue(ThrusterPlumeClientState.trails().snapshot(tick).isEmpty());
        assertTrue(ThrusterPlumeClientState.effects().freshExhaust(tick).isEmpty());
        ThrusterPlumeClientState.reset();
    }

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
