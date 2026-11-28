package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #271: {@code inspect component} names a component's class only when it is not standard, so
 * every line a smoke script already matches — all of them standard — reads exactly as before.
 */
class DevInspectionsClassTest {

    private final DevCommandFixtureHarness harness = new DevCommandFixtureHarness();

    @Test
    @DisplayName("a light or capital component's line carries class=, a standard one's does not")
    void classIsPrintedOnlyWhenNotStandard() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            ComponentRecord emitter = harness.context().registry().registerGraded(harness.ship(),
                    ShieldEmitterTypes.EMITTER, grade,
                    new ComponentPlacement(new BlockCell(grade.wireCode(), 3, 7), new ModelVector(0, 0, 1)),
                    grade.freshHealth(), ComponentOperatingState.OPERATIONAL, Optional.empty(),
                    ComponentCause.FIXTURE, new TickStamp(1)).orElseThrow();
            assertEquals(grade, emitter.grade());
        }

        List<String> lines = DevInspections.componentsOfType(
                harness.context(), harness.ship(), ShieldEmitterTypes.EMITTER.toString());

        assertEquals("components of voidcraft:shield/emitter: live=5 shown=5 truncated=false", lines.get(0));
        String light = line(lines, ComponentGrade.LIGHT);
        String standard = line(lines, ComponentGrade.STANDARD);
        String capital = line(lines, ComponentGrade.CAPITAL);
        assertTrue(light.contains(" voidcraft:shield/emitter class=LIGHT health="), light);
        assertTrue(capital.contains(" voidcraft:shield/emitter class=CAPITAL health="), capital);
        // ADR-0174: the two larger classes print their names the same way.
        assertTrue(line(lines, ComponentGrade.SUPERCAPITAL).contains(" class=SUPERCAPITAL health="));
        assertTrue(line(lines, ComponentGrade.STRATEGIC).contains(" class=STRATEGIC health="));
        assertFalse(standard.contains("class="), standard);
        assertTrue(standard.contains(" voidcraft:shield/emitter health="), standard);
    }

    private static String line(List<String> lines, ComponentGrade grade) {
        String health = "health=" + grade.freshHealth() + " ";
        return lines.stream().filter(line -> line.contains(health)).findFirst()
                .orElseThrow(() -> new AssertionError(health + " in " + lines));
    }
}
