package dev.voidcraft.model.repair;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Grade-correct repair costs (design spec section 9, Issue #780, ADR-0172).
 *
 * <p>Before this catalog every family had one grade-blind recipe, so destroyed capital armour came back as capital
 * armour for one {@code hull_plating}. The catalog keeps each family's tool and duration and replaces the cost and the
 * crew grade from the block being restored, or from the grade of the component being repaired:
 *
 * <ul>
 *   <li>basic hull ({@code hull_plating}, {@code hull_plate}, {@code wall_panel}, …, markings): LIGHT, 1 plating;
 *   <li>{@code belt_armor}, {@code reactive_plate}: STANDARD, 2 plating;
 *   <li>{@code capital_hull_plate}: CAPITAL, 1 capital_hull_plate; {@code capital_armor}: CAPITAL, 1 capital_armor;
 *   <li>a destroyed graded component block: its grade, 1/2/4 component_parts + 1/1/2 power_conduit;
 *   <li>in-place component repair: its grade, 1/1/2 component_parts;
 *   <li>consoles (every station role): STANDARD, 1 console_parts; conduits, coolant and cable: 1 of themselves;
 *       hazard suppression: any grade, 1 fire_suppressant;
 *   <li>every other block: STANDARD at its family's cost.
 * </ul>
 *
 * <p>Players and drones share it: the same task costs the same whoever does it.
 */
public final class RepairMaterialCatalog {

    private static final String NS = "voidcraft";
    private static final BlockTypeId HULL_PLATING = id("hull_plating");
    private static final BlockTypeId COMPONENT_PARTS = id("component_parts");
    private static final BlockTypeId POWER_CONDUIT = id("power_conduit");

    private static final Set<String> BASIC_HULL = Set.of("hull_plating", "hull_plate", "wall_panel",
            "structural_rib", "light_strip", "bulkhead_plating", "spall_liner", "ablative_plate", "hull_marking",
            "hull_marking_light");
    private static final Set<String> STANDARD_ARMOUR = Set.of("belt_armor", "reactive_plate");
    /** ADR-0174: the supercapital and strategic hull materials, rebuilt from one of themselves as capital work. */
    private static final Set<String> HEAVY_HULL = Set.of("supercapital_hull_plate", "supercapital_armor",
            "strategic_hull_plate", "strategic_armor");
    private static final Set<String> CONSOLES = Set.of("helm_console", "engineering_console", "tactical_console",
            "science_console", "captain_console", "damage_control_console", "viewscreen_console",
            "operations_console", "computer_station", "automation_console", "defense_console",
            "transporter_console");

    private static final RepairMaterialCatalog DEFAULTS = new RepairMaterialCatalog();

    private RepairMaterialCatalog() {
    }

    /**
     * @return the section 9 table
     */
    public static RepairMaterialCatalog defaults() {
        return DEFAULTS;
    }

    /**
     * The repair family a destroyed block is owed: every bridge console is console work, conduits, coolant lines and
     * emergency cable keep their own family, and everything else is a hull rebuild of the same block.
     *
     * @param destroyed the block that stood there
     * @return the family
     */
    public static RepairKind kindFor(BlockTypeId destroyed) {
        Objects.requireNonNull(destroyed, "destroyed");
        String path = destroyed.path();
        if (CONSOLES.contains(path)) {
            return RepairKind.CONSOLE;
        }
        return switch (path) {
            case "power_conduit", "power_conduit_supercapital", "power_conduit_strategic" -> RepairKind.CONDUIT;
            case "emergency_cable" -> RepairKind.EMERGENCY_CABLE;
            case "coolant_conduit" -> RepairKind.COOLANT_PATH;
            default -> RepairKind.HULL_SEAL;
        };
    }

    /**
     * The grade rule: LIGHT repairs LIGHT work, STANDARD repairs LIGHT and STANDARD, CAPITAL repairs all three and,
     * because drones are built only in those three (ADR-0174 D4), supercapital and strategic work as well.
     *
     * @param crew the grade of whoever does the work
     * @param work the grade the recipe needs
     * @return whether the crew may
     */
    public static boolean mayRepair(ComponentGrade crew, ComponentGrade work) {
        return rank(Objects.requireNonNull(crew, "crew")) >= rank(workGrade(Objects.requireNonNull(work, "work")));
    }

    /**
     * Size order LIGHT 0, STANDARD 1, CAPITAL 2, SUPERCAPITAL 3, STRATEGIC 4 (not the wire code).
     *
     * @param grade the grade
     * @return its rank
     */
    public static int rank(ComponentGrade grade) {
        return grade.sizeRank() - 1;
    }

    /**
     * The grade a task's crew must hold to do work on a component or hull of this class (ADR-0174 D4).
     *
     * <p>Repair drones are built only in the original three classes, at the owner's direction, so work on a
     * supercapital or strategic component is capital work for the crew rule: a capital drone may do it. What
     * the work costs in materials is still the component's own class's, which is higher.
     *
     * @param grade the class of what is repaired
     * @return the crew grade the work needs
     */
    public static ComponentGrade workGrade(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT, STANDARD, CAPITAL -> grade;
            case SUPERCAPITAL, STRATEGIC -> ComponentGrade.CAPITAL;
        };
    }

    /**
     * Costs one task.
     *
     * @param base the family's tool, duration and default material
     * @param replacement the block the task restores ({@link BlockTypeId#AIR} for in-place work)
     * @param component the grade of the component the task restores or repairs, when it is one
     * @return the recipe at the right grade and cost
     */
    public RepairRecipe recipeFor(RepairRecipe base, BlockTypeId replacement, Optional<ComponentGrade> component) {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(replacement, "replacement");
        Objects.requireNonNull(component, "component");
        String path = replacement.path();
        return switch (base.kind()) {
            case HULL_SEAL -> {
                if (component.isPresent()) {
                    ComponentGrade grade = component.get();
                    yield base.costing(workGrade(grade), List.of(
                            new RepairMaterial(COMPONENT_PARTS, byGrade(grade, 1, 2, 4, 8, 16)),
                            new RepairMaterial(POWER_CONDUIT, byGrade(grade, 1, 1, 2, 3, 4))));
                }
                if (path.equals("capital_hull_plate") || path.equals("capital_armor")
                        || HEAVY_HULL.contains(path)) {
                    yield base.costing(ComponentGrade.CAPITAL, List.of(new RepairMaterial(replacement, 1)));
                }
                if (STANDARD_ARMOUR.contains(path)) {
                    yield base.costing(ComponentGrade.STANDARD, List.of(new RepairMaterial(HULL_PLATING, 2)));
                }
                if (BASIC_HULL.contains(path)) {
                    yield base.costing(ComponentGrade.LIGHT, List.of(new RepairMaterial(HULL_PLATING, 1)));
                }
                yield base.costing(ComponentGrade.STANDARD, List.of(base.material()));
            }
            case COMPONENT -> {
                ComponentGrade grade = component.orElse(ComponentGrade.STANDARD);
                yield base.costing(workGrade(grade),
                        List.of(new RepairMaterial(COMPONENT_PARTS, byGrade(grade, 1, 1, 2, 4, 8))));
            }
            case COOLANT_PATH -> base.costing(workGrade(component.orElse(ComponentGrade.STANDARD)),
                    List.of(base.material()));
            case SUPPRESS_HAZARD -> base.costing(ComponentGrade.LIGHT, List.of(base.material()));
            case CONDUIT, CONSOLE, EMERGENCY_CABLE, MAINTAIN_EMERGENCY_CABLE ->
                    base.costing(ComponentGrade.STANDARD, List.of(base.material()));
        };
    }

    private static int byGrade(
            ComponentGrade grade, int light, int standard, int capital, int supercapital, int strategic) {
        return switch (grade) {
            case LIGHT -> light;
            case STANDARD -> standard;
            case CAPITAL -> capital;
            case SUPERCAPITAL -> supercapital;
            case STRATEGIC -> strategic;
        };
    }

    private static BlockTypeId id(String path) {
        return new BlockTypeId(NS, path);
    }
}
