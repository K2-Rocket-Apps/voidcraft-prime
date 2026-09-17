package dev.voidcraft.domain.ewar;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ewar.EwarMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #36: live emitter state is held beside the component rather than in it, and the store that
 * holds it cannot be grown by playing.
 */
class EwarEmitterRuntimeTest {

    private static final ShipKey SHIP = new ShipKey(100L);
    private static final ShipKey OTHER_SHIP = new ShipKey(200L);
    private static final ComponentKey EMITTER = new ComponentKey(1L);
    private static final ComponentKey SECOND = new ComponentKey(2L);

    @Test
    @DisplayName("an emitter is first seen cool, in the mode its extension carries")
    void anEmitterIsSeededCool() {
        EwarEmitterRuntime runtime = new EwarEmitterRuntime();
        EwarEmitterRuntime.EmitterState state =
                runtime.stateOf(SHIP, EMITTER, EwarMode.BARRAGE);
        assertEquals(EwarMode.BARRAGE, state.mode());
        assertEquals(0, state.heat());
        assertEquals(1, runtime.size());
    }

    /**
     * The defect this rules out: dropping to standby and back would otherwise be a free way to dump
     * heat, which turns a thermal budget into a button-mashing exercise.
     */
    @Test
    @DisplayName("switching to standby and back does not shed heat")
    void aModeChangeCarriesHeatAcross() {
        EwarEmitterRuntime runtime = new EwarEmitterRuntime();
        runtime.stateOf(SHIP, EMITTER, EwarMode.BARRAGE);
        runtime.put(SHIP, EMITTER,
                runtime.stateOf(SHIP, EMITTER, EwarMode.BARRAGE).withHeat(240));
        assertEquals(240, runtime.stateOf(SHIP, EMITTER, EwarMode.STANDBY).heat());
        assertEquals(240, runtime.stateOf(SHIP, EMITTER, EwarMode.BARRAGE).heat());
        assertEquals(EwarMode.BARRAGE, runtime.stateOf(SHIP, EMITTER, EwarMode.BARRAGE).mode());
    }

    /**
     * The unbounded-growth defect {@code SensorArrayRuntime} was fixed for: without this, one entry
     * accumulates every time an emitter is destroyed and rebuilt, and a player grows a server-side
     * store simply by playing.
     */
    @Test
    @DisplayName("an emitter that no longer exists on its hull is reclaimed")
    void aRemovedEmitterIsReclaimed() {
        EwarEmitterRuntime runtime = new EwarEmitterRuntime();
        runtime.stateOf(SHIP, EMITTER, EwarMode.BARRAGE);
        runtime.stateOf(SHIP, SECOND, EwarMode.TARGETED);
        assertEquals(1, runtime.retainOnly(SHIP, Set.of(SECOND)));
        assertEquals(1, runtime.size());
        assertEquals(0, runtime.retainOnly(SHIP, Set.of(SECOND)),
                "a second pass over the same hull reclaims nothing further");
    }

    @Test
    @DisplayName("retaining one hull's emitters does not evict another hull's")
    void retentionIsScopedByShip() {
        EwarEmitterRuntime runtime = new EwarEmitterRuntime();
        runtime.stateOf(SHIP, EMITTER, EwarMode.BARRAGE);
        runtime.stateOf(OTHER_SHIP, SECOND, EwarMode.BARRAGE);
        runtime.retainOnly(SHIP, Set.of());
        assertEquals(1, runtime.size());
        assertEquals(EwarMode.BARRAGE, runtime.stateOf(OTHER_SHIP, SECOND, EwarMode.BARRAGE).mode());
    }

    @Test
    @DisplayName("a hull that is no longer addressable is forgotten whole")
    void aShipIsForgottenWhole() {
        EwarEmitterRuntime runtime = new EwarEmitterRuntime();
        runtime.stateOf(SHIP, EMITTER, EwarMode.BARRAGE);
        runtime.stateOf(SHIP, SECOND, EwarMode.BARRAGE);
        assertEquals(2, runtime.forgetShip(SHIP));
        assertEquals(0, runtime.size());
        assertEquals(0, runtime.forgetShip(SHIP));
    }

    @Test
    @DisplayName("a launcher that has never fired may fire, and then waits out its cooldown")
    void theLaunchCooldownIsHeldLive() {
        EwarEmitterRuntime runtime = new EwarEmitterRuntime();
        EwarEmitterRuntime.EmitterState state = runtime.stateOf(SHIP, EMITTER, EwarMode.BARRAGE);
        assertTrue(state.readyToLaunchAt(new TickStamp(10L), 60));
        EwarEmitterRuntime.EmitterState fired = state.launchedAt(new TickStamp(10L));
        assertFalse(fired.readyToLaunchAt(new TickStamp(69L), 60));
        assertTrue(fired.readyToLaunchAt(new TickStamp(70L), 60));
    }
}
