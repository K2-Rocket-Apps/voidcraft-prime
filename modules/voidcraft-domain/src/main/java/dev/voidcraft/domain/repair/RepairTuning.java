package dev.voidcraft.domain.repair;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairMaterialCatalog;
import dev.voidcraft.model.repair.RepairRecipe;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.repair.RepairTools;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;

/** Server-owned limits and recipes for the bounded repair loop. */
public record RepairTuning(
        Map<RepairKind, RepairRecipe> recipes,
        int maxTasksPerShip,
        int maxActiveActions,
        int maxCommitsPerTick,
        int retainedResults) {

    public RepairTuning {
        Objects.requireNonNull(recipes, "recipes");
        EnumMap<RepairKind, RepairRecipe> copy = new EnumMap<>(RepairKind.class);
        copy.putAll(recipes);
        for (RepairKind kind : RepairKind.values()) {
            RepairRecipe recipe = copy.get(kind);
            if (recipe == null || recipe.kind() != kind) {
                throw new IllegalArgumentException("repair tuning requires a recipe for " + kind);
            }
        }
        recipes = Map.copyOf(copy);
        if (maxTasksPerShip <= 0 || maxActiveActions <= 0 || maxCommitsPerTick <= 0 || retainedResults <= 0) {
            throw new IllegalArgumentException("repair tuning bounds must be positive");
        }
    }

    /**
     * The grade-correct cost table (design spec section 9). Each family's recipe above supplies the tool and duration;
     * the catalog supplies the grade and materials from what the task restores.
     *
     * @return the catalog
     */
    public RepairMaterialCatalog catalog() {
        return RepairMaterialCatalog.defaults();
    }

    /** Conservative server defaults; content balancing remains configuration-owned. */
    public static RepairTuning defaults() {
        BlockTypeId hullPlate = new BlockTypeId("voidcraft", "hull_plating");
        BlockTypeId conduit = new BlockTypeId("voidcraft", "power_conduit");
        BlockTypeId componentParts = new BlockTypeId("voidcraft", "component_parts");
        BlockTypeId consoleParts = new BlockTypeId("voidcraft", "console_parts");
        BlockTypeId coolant = new BlockTypeId("voidcraft", "coolant_conduit");
        BlockTypeId suppressant = new BlockTypeId("voidcraft", "fire_suppressant");
        BlockTypeId cable = new BlockTypeId("voidcraft", "emergency_cable");
        EnumMap<RepairKind, RepairRecipe> recipes = new EnumMap<>(RepairKind.class);
        recipes.put(RepairKind.HULL_SEAL, recipe(RepairKind.HULL_SEAL, RepairTools.HULL_SEALER, hullPlate, hullPlate));
        recipes.put(RepairKind.CONDUIT, recipe(RepairKind.CONDUIT, RepairTools.CONDUIT_SPLICER, conduit, conduit));
        recipes.put(RepairKind.COMPONENT,
                recipe(RepairKind.COMPONENT, RepairTools.COMPONENT_KIT, componentParts, BlockTypeId.AIR));
        recipes.put(RepairKind.CONSOLE,
                recipe(RepairKind.CONSOLE, RepairTools.CONSOLE_KIT, consoleParts, BlockTypeId.AIR));
        recipes.put(RepairKind.COOLANT_PATH,
                recipe(RepairKind.COOLANT_PATH, RepairTools.COOLANT_PATCH, coolant, coolant));
        recipes.put(RepairKind.SUPPRESS_HAZARD,
                recipe(RepairKind.SUPPRESS_HAZARD, RepairTools.FIRE_SUPPRESSION, suppressant, BlockTypeId.AIR));
        recipes.put(RepairKind.EMERGENCY_CABLE,
                recipe(RepairKind.EMERGENCY_CABLE, RepairTools.CABLE_SPOOL, cable, cable));
        recipes.put(RepairKind.MAINTAIN_EMERGENCY_CABLE,
                recipe(RepairKind.MAINTAIN_EMERGENCY_CABLE, RepairTools.CABLE_SPOOL, cable, cable));
        return new RepairTuning(recipes, 128, 64, 16, 512);
    }

    private static RepairRecipe recipe(
            RepairKind kind, RepairToolId tool, BlockTypeId material, BlockTypeId replacement) {
        return new RepairRecipe(kind, tool, new RepairMaterial(material, 1), 3, replacement);
    }
}
