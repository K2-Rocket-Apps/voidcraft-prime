package dev.voidcraft.client.audio;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.propulsion.ActuatorClass;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EngineSortTest {

    @Test
    @DisplayName("the block names the sort, whatever its class suffix")
    void theBlockNamesTheSort() {
        assertEquals(EngineSort.THRUSTER, EngineSort.of("voidcraft", "thruster", ActuatorClass.MAIN_ENGINE));
        assertEquals(EngineSort.THRUSTER, EngineSort.of("voidcraft", "thruster_capital", ActuatorClass.MAIN_ENGINE));
        assertEquals(EngineSort.MANEUVERING,
                EngineSort.of("voidcraft", "maneuvering_engine_light", ActuatorClass.MANEUVERING_THRUSTER));
        assertEquals(EngineSort.MAIN, EngineSort.of("voidcraft", "main_engine", ActuatorClass.MANEUVERING_THRUSTER));
        assertEquals(EngineSort.MAIN, EngineSort.of("voidcraft", "main_engine_strategic", ActuatorClass.MAIN_ENGINE));
        assertEquals(EngineSort.LIFT, EngineSort.of("voidcraft", "lift_engine_supercapital",
                ActuatorClass.MANEUVERING_THRUSTER));
    }

    @Test
    @DisplayName("while the block is unknown the actuator class decides: a main engine or a thruster")
    void theClassDecidesWhileTheBlockIsUnknown() {
        assertEquals(EngineSort.MAIN, EngineSort.of("", null, ActuatorClass.MAIN_ENGINE));
        assertEquals(EngineSort.THRUSTER, EngineSort.of("", null, ActuatorClass.MANEUVERING_THRUSTER));
        assertEquals(EngineSort.MAIN, EngineSort.of("minecraft", "stone", ActuatorClass.MAIN_ENGINE));
        assertEquals(EngineSort.THRUSTER, EngineSort.of("othermod", "main_engine", ActuatorClass.MANEUVERING_THRUSTER));
        assertEquals(EngineSort.THRUSTER, EngineSort.of(null, null, ActuatorClass.MANEUVERING_THRUSTER));
    }

    @Test
    @DisplayName("each sort has its own loop; the thruster has puffs instead of an ignite and a cut")
    void eachSortHasItsSounds() {
        Set<CombatCue> loops = EnumSet.noneOf(CombatCue.class);
        for (EngineSort sort : EngineSort.values()) {
            assertTrue(sort.loop().looping(), sort + "'s loop loops");
            assertTrue(loops.add(sort.loop()), sort + " shares a loop");
            sort.ignite().ifPresent(cue -> assertTrue(!cue.looping(), cue.toString()));
            sort.cut().ifPresent(cue -> assertTrue(!cue.looping(), cue.toString()));
            assertTrue(sort.loopVolume() > 0.0 && sort.loopVolume() <= 1.0, sort.toString());
        }
        assertEquals(Optional.empty(), EngineSort.THRUSTER.ignite());
        assertEquals(Optional.empty(), EngineSort.THRUSTER.cut());
        assertEquals(Optional.of(CombatCue.ENGINE_MAIN_IGNITE), EngineSort.MAIN.ignite());
        assertEquals(Optional.of(CombatCue.ENGINE_LIFT_CUT), EngineSort.LIFT.cut());
        assertEquals(Optional.of(CombatCue.ENGINE_MANEUVER_IGNITE), EngineSort.MANEUVERING.ignite());
    }

    @Test
    @DisplayName("main and lift engines are heard to 96 m, the others to 48 m")
    void ranges() {
        assertEquals(96, EngineSort.MAIN.audibleBlocks());
        assertEquals(96, EngineSort.LIFT.audibleBlocks());
        assertEquals(48, EngineSort.MANEUVERING.audibleBlocks());
        assertEquals(48, EngineSort.THRUSTER.audibleBlocks());
        for (EngineSort sort : EngineSort.values()) {
            sort.ignite().ifPresent(cue -> assertEquals(sort.audibleBlocks(), CombatCueProfile.audibleBlocks(cue)));
            sort.cut().ifPresent(cue -> assertEquals(sort.audibleBlocks(), CombatCueProfile.audibleBlocks(cue)));
        }
        assertEquals(96, CombatCueProfile.audibleBlocks(CombatCue.ENGINE_MAIN_SURGE));
        for (CombatCue cue : EngineSoundController.PUFFS) {
            assertEquals(48, CombatCueProfile.audibleBlocks(cue));
        }
        for (CombatCue cue : EngineSoundController.COUGHS) {
            assertEquals(48, CombatCueProfile.audibleBlocks(cue));
        }
    }
}
