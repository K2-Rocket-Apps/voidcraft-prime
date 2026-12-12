package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Condition;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.space.BlockCell;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** ADR-0174: the systems display names a weapon's class when it is not standard, and only then. */
class SystemsWeaponClassLabelTest {

    private static final ShipSystemsProjection SHIP = new SystemsFixtures.Builder().build();

    private static SystemsComponentRow beam(ComponentGrade grade) {
        return new SystemsComponentRow(0, new BlockCell(0, 0, 0), 1_000, ComponentOperatingState.OPERATIONAL,
                Optional.empty(), grade);
    }

    @Test
    void aStandardWeaponReadsAsItAlwaysDid() {
        ConsoleText label = SystemsDisplayPresentation.weaponLabel(SHIP, beam(ComponentGrade.STANDARD),
                Condition.NOMINAL);
        assertEquals("voidcraft.systems.weapons.row", label.key());
        assertEquals(2, label.args().size());
    }

    @Test
    void everyOtherClassIsNamedAndEveryKeyIsInTheLangFile() throws IOException {
        JsonObject lang = SystemsFixtures.lang();
        for (ComponentGrade grade : ComponentGrade.values()) {
            if (grade == ComponentGrade.STANDARD) {
                continue;
            }
            ConsoleText label = SystemsDisplayPresentation.weaponLabel(SHIP, beam(grade), Condition.DEGRADED);
            assertEquals("voidcraft.systems.weapons.row_classed", label.key());
            assertEquals(new ConsoleText("voidcraft.component_class." + grade.id(), List.of()), label.args().get(0));
            Set<String> missing = new HashSet<>();
            SystemsFixtures.collectMissing(label, lang, missing);
            assertTrue(missing.isEmpty(), grade + " label keys missing from en_us.json: " + missing);
        }
    }
}
