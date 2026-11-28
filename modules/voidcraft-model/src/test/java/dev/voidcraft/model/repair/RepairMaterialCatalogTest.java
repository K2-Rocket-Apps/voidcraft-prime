package dev.voidcraft.model.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Design spec section 9: what each restored block or component costs, and which grade of crew may restore it. */
class RepairMaterialCatalogTest {

    private static final RepairMaterialCatalog CATALOG = RepairMaterialCatalog.defaults();

    private static BlockTypeId id(String path) {
        return new BlockTypeId("voidcraft", path);
    }

    private static RepairMaterial m(String path, int count) {
        return new RepairMaterial(id(path), count);
    }

    private static RepairRecipe base(RepairKind kind) {
        return new RepairRecipe(kind, RepairTools.HULL_SEALER, m("hull_plating", 1), 3, id("hull_plating"));
    }

    private static RepairRecipe rebuild(String path) {
        return CATALOG.recipeFor(base(RepairKind.HULL_SEAL), id(path), Optional.empty());
    }

    @Test
    @DisplayName("capital armour is restored from capital armour and capital plate from capital plate, never plating")
    void capitalBlocksCostCapitalMaterials() {
        assertEquals(List.of(m("capital_armor", 1)), rebuild("capital_armor").materials());
        assertEquals(ComponentGrade.CAPITAL, rebuild("capital_armor").grade());
        assertEquals(List.of(m("capital_hull_plate", 1)), rebuild("capital_hull_plate").materials());
        assertEquals(ComponentGrade.CAPITAL, rebuild("capital_hull_plate").grade());
    }

    @Test
    @DisplayName("basic hull is LIGHT work for one plating; belt armour and reactive plate are STANDARD for two")
    void hullFamilies() {
        for (String basic : List.of("hull_plating", "hull_plate", "wall_panel", "structural_rib", "light_strip",
                "bulkhead_plating", "spall_liner", "ablative_plate", "hull_marking", "hull_marking_light")) {
            assertEquals(List.of(m("hull_plating", 1)), rebuild(basic).materials(), basic);
            assertEquals(ComponentGrade.LIGHT, rebuild(basic).grade(), basic);
        }
        for (String armour : List.of("belt_armor", "reactive_plate")) {
            assertEquals(List.of(m("hull_plating", 2)), rebuild(armour).materials(), armour);
            assertEquals(ComponentGrade.STANDARD, rebuild(armour).grade(), armour);
        }
        assertEquals(ComponentGrade.STANDARD, rebuild("grate").grade(), "everything else is STANDARD");
        assertEquals(List.of(m("hull_plating", 1)), rebuild("grate").materials());
    }

    @Test
    @DisplayName("a destroyed graded component block costs 1/2/4 component parts plus 1/1/2 power conduit")
    void destroyedComponentBlocks() {
        RepairRecipe light = CATALOG.recipeFor(base(RepairKind.HULL_SEAL), id("reactor_core_light"),
                Optional.of(ComponentGrade.LIGHT));
        RepairRecipe standard = CATALOG.recipeFor(base(RepairKind.HULL_SEAL), id("reactor_core"),
                Optional.of(ComponentGrade.STANDARD));
        RepairRecipe capital = CATALOG.recipeFor(base(RepairKind.HULL_SEAL), id("reactor_core_capital"),
                Optional.of(ComponentGrade.CAPITAL));
        assertEquals(List.of(m("component_parts", 1), m("power_conduit", 1)), light.materials());
        assertEquals(List.of(m("component_parts", 2), m("power_conduit", 1)), standard.materials());
        assertEquals(List.of(m("component_parts", 4), m("power_conduit", 2)), capital.materials());
        assertEquals(ComponentGrade.CAPITAL, capital.grade());
        assertEquals(ComponentGrade.LIGHT, light.grade());
    }

    @Test
    @DisplayName("in-place component repair costs 1/1/2 component parts at the component's grade")
    void componentHealth() {
        RepairRecipe base = new RepairRecipe(RepairKind.COMPONENT, RepairTools.COMPONENT_KIT,
                m("component_parts", 1), 3, BlockTypeId.AIR);
        assertEquals(List.of(m("component_parts", 1)),
                CATALOG.recipeFor(base, BlockTypeId.AIR, Optional.of(ComponentGrade.LIGHT)).materials());
        assertEquals(List.of(m("component_parts", 2)),
                CATALOG.recipeFor(base, BlockTypeId.AIR, Optional.of(ComponentGrade.CAPITAL)).materials());
        assertEquals(ComponentGrade.CAPITAL,
                CATALOG.recipeFor(base, BlockTypeId.AIR, Optional.of(ComponentGrade.CAPITAL)).grade());
        assertEquals(ComponentGrade.STANDARD,
                CATALOG.recipeFor(base, BlockTypeId.AIR, Optional.empty()).grade());
    }

    @Test
    @DisplayName("consoles, conduits, cable and suppression keep their material; consoles are STANDARD")
    void otherFamilies() {
        RepairRecipe console = CATALOG.recipeFor(new RepairRecipe(RepairKind.CONSOLE, RepairTools.CONSOLE_KIT,
                m("console_parts", 1), 3, BlockTypeId.AIR), id("captain_console"), Optional.empty());
        assertEquals(List.of(m("console_parts", 1)), console.materials());
        assertEquals(ComponentGrade.STANDARD, console.grade());
        RepairRecipe conduit = CATALOG.recipeFor(new RepairRecipe(RepairKind.CONDUIT, RepairTools.CONDUIT_SPLICER,
                m("power_conduit", 1), 3, id("power_conduit")), id("power_conduit"), Optional.empty());
        assertEquals(List.of(m("power_conduit", 1)), conduit.materials());
        RepairRecipe suppress = CATALOG.recipeFor(new RepairRecipe(RepairKind.SUPPRESS_HAZARD,
                RepairTools.FIRE_SUPPRESSION, m("fire_suppressant", 1), 3, BlockTypeId.AIR), BlockTypeId.AIR,
                Optional.empty());
        assertEquals(ComponentGrade.LIGHT, suppress.grade());
        assertEquals(List.of(m("fire_suppressant", 1)), suppress.materials());
    }

    @Test
    @DisplayName("every bridge console is console work; conduits and cable keep their family; the rest is hull")
    void kindForEveryConsole() {
        for (String console : List.of("helm_console", "engineering_console", "tactical_console", "science_console",
                "captain_console", "damage_control_console", "viewscreen_console", "operations_console",
                "computer_station", "automation_console", "defense_console", "transporter_console")) {
            assertEquals(RepairKind.CONSOLE, RepairMaterialCatalog.kindFor(id(console)), console);
        }
        assertEquals(RepairKind.CONDUIT, RepairMaterialCatalog.kindFor(id("power_conduit")));
        assertEquals(RepairKind.EMERGENCY_CABLE, RepairMaterialCatalog.kindFor(id("emergency_cable")));
        assertEquals(RepairKind.COOLANT_PATH, RepairMaterialCatalog.kindFor(id("coolant_conduit")));
        assertEquals(RepairKind.HULL_SEAL, RepairMaterialCatalog.kindFor(id("capital_armor")));
    }

    @Test
    @DisplayName("grade rule: LIGHT does LIGHT, STANDARD does LIGHT+STANDARD, CAPITAL does all three")
    void gradeRule() {
        assertEquals(true, RepairMaterialCatalog.mayRepair(ComponentGrade.LIGHT, ComponentGrade.LIGHT));
        assertEquals(false, RepairMaterialCatalog.mayRepair(ComponentGrade.LIGHT, ComponentGrade.STANDARD));
        assertEquals(false, RepairMaterialCatalog.mayRepair(ComponentGrade.LIGHT, ComponentGrade.CAPITAL));
        assertEquals(true, RepairMaterialCatalog.mayRepair(ComponentGrade.STANDARD, ComponentGrade.LIGHT));
        assertEquals(true, RepairMaterialCatalog.mayRepair(ComponentGrade.STANDARD, ComponentGrade.STANDARD));
        assertEquals(false, RepairMaterialCatalog.mayRepair(ComponentGrade.STANDARD, ComponentGrade.CAPITAL));
        for (ComponentGrade grade : ComponentGrade.values()) {
            assertEquals(true, RepairMaterialCatalog.mayRepair(ComponentGrade.CAPITAL, grade));
        }
        // ADR-0174 D4: drones stay three-class, so supercapital and strategic work is capital work for the crew rule.
        assertEquals(false, RepairMaterialCatalog.mayRepair(ComponentGrade.STANDARD, ComponentGrade.SUPERCAPITAL));
        assertEquals(false, RepairMaterialCatalog.mayRepair(ComponentGrade.STANDARD, ComponentGrade.STRATEGIC));
        assertEquals(ComponentGrade.CAPITAL, RepairMaterialCatalog.workGrade(ComponentGrade.STRATEGIC));
    }

    @Test
    @DisplayName("a recipe lists its primary material first and refuses duplicate or empty material lists")
    void recipeMaterials() {
        RepairRecipe legacy = base(RepairKind.HULL_SEAL);
        assertEquals(List.of(m("hull_plating", 1)), legacy.materials());
        assertEquals(ComponentGrade.STANDARD, legacy.grade());
        RepairRecipe both = new RepairRecipe(RepairKind.HULL_SEAL, RepairTools.HULL_SEALER, 3, id("x"),
                ComponentGrade.CAPITAL, List.of(m("component_parts", 4), m("power_conduit", 2)));
        assertEquals(m("component_parts", 4), both.material());
        assertThrows(IllegalArgumentException.class, () -> new RepairRecipe(RepairKind.HULL_SEAL,
                RepairTools.HULL_SEALER, 3, id("x"), ComponentGrade.LIGHT, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new RepairRecipe(RepairKind.HULL_SEAL,
                RepairTools.HULL_SEALER, 3, id("x"), ComponentGrade.LIGHT,
                List.of(m("hull_plating", 1), m("hull_plating", 2))));
    }
}
