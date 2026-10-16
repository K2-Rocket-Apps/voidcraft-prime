package dev.voidcraft.model.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@link ShieldRegionState#withEnabled}: what standing a region down and raising it again keeps and vents. */
class ShieldRegionStateEnabledTest {

    private static ShieldRegionState overcharged() {
        return new ShieldRegionState(
                ShieldRegion.FORWARD, 1000.0, 900.0, true, false, 12.5, List.of(),
                40, 200, 800, 0, 0, 1300);
    }

    @Test
    @DisplayName("standing down vents overcharge, its stress and its target, and keeps base charge and heat")
    void standDownVentsWhatIsAboveNominal() {
        ShieldRegionState down = overcharged().withEnabled(false);
        assertFalse(down.enabled());
        assertEquals(0, down.overcharge());
        assertEquals(0, down.overchargeStress());
        assertEquals(ShieldRegionState.NOMINAL_OVERCHARGE_PERMILLE, down.overchargeTargetPermille());
        assertEquals(900.0, down.charge());
        assertEquals(40, down.heat());
        assertFalse(down.collapsed());
    }

    @Test
    @DisplayName("raising a region again changes only the flag")
    void raisingChangesOnlyTheFlag() {
        ShieldRegionState down = overcharged().withEnabled(false);
        assertEquals(down.withEnabled(true), new ShieldRegionState(
                ShieldRegion.FORWARD, 1000.0, 900.0, true, false, 12.5, List.of(),
                40, 0, 0, 0, 0, 1000));
        assertTrue(overcharged().withEnabled(true).equals(overcharged()),
                "raising an already-raised region changes nothing");
    }

    @Test
    @DisplayName("with emitters up, a vented stand-down gains no stress where an overcharged OFF region would")
    void aStoodDownRegionGainsNoOverchargeStress() {
        ShieldTuning tuning = ShieldTuning.defaults();
        ShieldEmitterSupport support = ShieldEmitterSupport.standard(2);
        ShieldRegionState overcharged = overcharged();
        // What stand-down used to leave behind: the flag cleared and the overcharge kept.
        ShieldRegionState disabledButOvercharged = new ShieldRegionState(
                ShieldRegion.FORWARD, 1000.0, 900.0, false, false, 12.5, List.of(),
                40, 200, 800, 0, 0, 1300);
        assertTrue(ShieldPowerMath.tick(disabledButOvercharged, tuning, support, 0, 0).next().overchargeStress() > 800,
                "the simulation still stresses a disabled region that holds overcharge");

        ShieldRegionState standDown = overcharged.withEnabled(false);
        for (int step = 0; step < 20; step++) {
            ShieldQuadrantTick tick = ShieldPowerMath.tick(standDown, tuning, support, 0, 0);
            assertEquals(0, tick.next().overcharge(), "nothing above nominal to hold at step " + step);
            assertEquals(0, tick.next().overchargeStress(), "no stress at step " + step);
            assertFalse(tick.collapsedThisTick() || tick.trippedThisTick(), "an OFF shield does not trip or collapse");
            standDown = tick.next();
        }
    }
}
