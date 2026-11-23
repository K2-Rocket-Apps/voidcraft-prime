package dev.voidcraft.persistence.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairRecipe;
import dev.voidcraft.model.repair.RepairShipSnapshot;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.repair.RepairTaskPersistEntry;
import dev.voidcraft.model.repair.RepairTools;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #780: a pre-section-9 save (schema 2, one grade-blind material per task, frozen in
 * {@code repair-tasks-v2.hex} by the build before this change) loads with section 9's costs.
 */
class RepairTaskCodecMigrationTest {

    private static BlockTypeId id(String path) {
        return new BlockTypeId("voidcraft", path);
    }

    @Test
    @DisplayName("a schema-2 save loads with grade-correct costs: capital armour costs capital armour, consoles parts")
    void schemaTwoTasksAreRecostedOnLoad() throws IOException {
        RepairShipSnapshot loaded = new RepairTaskCodec().decode(frozen("repair-tasks-v2.hex"));

        assertEquals(new ShipKey(77L), loaded.ship());
        assertEquals(5L, loaded.version());
        List<RepairTaskPersistEntry> tasks = loaded.tasks();
        assertEquals(4, tasks.size());

        RepairTaskPersistEntry armour = tasks.get(0);
        assertEquals(id("capital_armor"), armour.replacement());
        assertEquals(List.of(new RepairMaterial(id("capital_armor"), 1)), armour.recipe().materials());
        assertEquals(ComponentGrade.CAPITAL, armour.recipe().grade());
        assertEquals(RepairTools.HULL_SEALER, armour.recipe().tool(), "the family's tool is kept");

        RepairTaskPersistEntry console = tasks.get(1);
        assertEquals(RepairKind.CONSOLE, console.kind(), "a captain console saved as a hull seal becomes console work");
        assertEquals(RepairTools.CONSOLE_KIT, console.recipe().tool());
        assertEquals(List.of(new RepairMaterial(id("console_parts"), 1)), console.recipe().materials());
        assertEquals(id("captain_console"), console.replacement());

        RepairTaskPersistEntry plating = tasks.get(2);
        assertEquals(List.of(new RepairMaterial(id("hull_plating"), 1)), plating.recipe().materials());
        assertEquals(ComponentGrade.LIGHT, plating.recipe().grade());

        RepairTaskPersistEntry component = tasks.get(3);
        assertEquals(RepairKind.COMPONENT, component.kind());
        assertEquals(List.of(new RepairMaterial(id("component_parts"), 1)), component.recipe().materials());
    }

    @Test
    @DisplayName("schema 3 round-trips a grade and every material")
    void schemaThreeRoundTrip() {
        RepairRecipe capital = new RepairRecipe(RepairKind.HULL_SEAL, RepairTools.HULL_SEALER, 3,
                id("hull_plating"), ComponentGrade.CAPITAL,
                List.of(new RepairMaterial(id("component_parts"), 4), new RepairMaterial(id("power_conduit"), 2)));
        RepairShipSnapshot snapshot = new RepairShipSnapshot(new ShipKey(3L), 2L, List.of(new RepairTaskPersistEntry(
                new RepairTaskId(1L), RepairKind.HULL_SEAL, new RepairTarget.Block(new BlockCell(1, 2, 3)), capital,
                id("power_storage_capital"), "damage:torpedo")));
        RepairTaskCodec codec = new RepairTaskCodec();

        assertEquals(snapshot, codec.decode(codec.encode(snapshot)));
    }

    private static byte[] frozen(String name) throws IOException {
        try (InputStream in = RepairTaskCodecMigrationTest.class.getResourceAsStream(name)) {
            return HexFormat.of().parseHex(new String(in.readAllBytes(), StandardCharsets.UTF_8).strip());
        }
    }
}
