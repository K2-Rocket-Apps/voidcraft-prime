package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.condition.ShipCondition;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EnvironmentConditionTest {

    @Test
    @DisplayName("heat and radiation warnings do not count as damage for the warp gate, so a hot ship can flee")
    void environmentIsNotDamage() {
        ShipAlertCondition heat =
                new ShipAlertCondition(ShipAlertKind.HULL_HEAT, Optional.empty(), AlertLevel.CRITICAL);
        ShipAlertCondition radiation =
                new ShipAlertCondition(ShipAlertKind.RADIATION_EXPOSURE, Optional.empty(), AlertLevel.CRITICAL);
        assertEquals(AlertLevel.NOMINAL, ShipCondition.levelIgnoringEnvironment(List.of(heat, radiation)));
        ShipAlertCondition breach =
                new ShipAlertCondition(ShipAlertKind.HULL_BREACH, Optional.empty(), AlertLevel.CRITICAL);
        assertEquals(AlertLevel.CRITICAL, ShipCondition.levelIgnoringEnvironment(List.of(heat, breach)));
    }
}
