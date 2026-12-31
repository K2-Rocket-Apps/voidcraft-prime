package dev.voidcraft.adapter.fabric.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.audio.EngineSort;
import dev.voidcraft.model.propulsion.ActuatorClass;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0189: an engine sounds as the sort its fire is drawn as, so the two rules must not drift apart. */
class EngineSortMatchesLookTest {

    private static final Map<EngineSort, EngineLook> LOOKS = Map.of(
            EngineSort.THRUSTER, EngineLook.THRUSTER,
            EngineSort.MANEUVERING, EngineLook.MANEUVERING,
            EngineSort.MAIN, EngineLook.MAIN,
            EngineSort.LIFT, EngineLook.LIFT);

    @Test
    @DisplayName("every block and class names the same sort for the ear as for the eye")
    void theEarAndTheEyeAgree() {
        String[] names = {"thruster", "maneuvering_engine", "main_engine", "lift_engine", "stone", "reactor_core"};
        String[] classes = {"", "_light", "_capital", "_supercapital", "_strategic"};
        for (ActuatorClass type : ActuatorClass.values()) {
            for (String namespace : new String[] {"voidcraft", "minecraft", ""}) {
                for (String name : names) {
                    for (String suffix : classes) {
                        String path = name + suffix;
                        assertEquals(EngineLook.of(namespace, path, type).spread(),
                                LOOKS.get(EngineSort.of(namespace, path, type)).spread(),
                                namespace + ":" + path + " as " + type);
                    }
                }
                assertEquals(EngineLook.of(namespace, null, type).spread(),
                        LOOKS.get(EngineSort.of(namespace, null, type)).spread(), "an unknown block as " + type);
            }
        }
    }
}
