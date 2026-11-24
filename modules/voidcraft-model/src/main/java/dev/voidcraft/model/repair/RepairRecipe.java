package dev.voidcraft.model.repair;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A server-owned repair recipe; requests refer to a task and cannot nominate its outcome.
 *
 * <p>Design spec section 9 (Issue #780): a recipe names the {@link ComponentGrade} of crew it needs — LIGHT for basic
 * hull, CAPITAL for capital armour and capital equipment — and every material its escrow takes, primary first.
 * {@link #material()} is that primary material, so a single-material recipe reads exactly as it did before.
 *
 * @param kind the repair family
 * @param tool the tool the work needs
 * @param requiredTicks how long the work takes
 * @param replacement the block a rebuild places
 * @param grade the lowest crew grade allowed to do the work
 * @param materials every material the escrow takes, primary first, each block type at most once
 */
public record RepairRecipe(
        RepairKind kind,
        RepairToolId tool,
        int requiredTicks,
        BlockTypeId replacement,
        ComponentGrade grade,
        List<RepairMaterial> materials) {

    /** The most distinct materials one recipe may name. */
    public static final int MAX_MATERIALS = 4;

    public RepairRecipe {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(tool, "tool");
        Objects.requireNonNull(replacement, "replacement");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(materials, "materials");
        if (requiredTicks <= 0) {
            throw new IllegalArgumentException("repair work duration must be positive");
        }
        materials = List.copyOf(materials);
        if (materials.isEmpty() || materials.size() > MAX_MATERIALS) {
            throw new IllegalArgumentException("a repair recipe names 1.." + MAX_MATERIALS + " materials");
        }
        Set<BlockTypeId> seen = new HashSet<>();
        for (RepairMaterial each : materials) {
            if (!seen.add(each.type())) {
                throw new IllegalArgumentException("a repair recipe names " + each.type() + " twice");
            }
        }
    }

    /**
     * The shape every recipe had before section 9: one material, {@link ComponentGrade#STANDARD} crew.
     *
     * @param kind the repair family
     * @param tool the tool
     * @param material the one material
     * @param requiredTicks the duration
     * @param replacement the block a rebuild places
     */
    public RepairRecipe(
            RepairKind kind, RepairToolId tool, RepairMaterial material, int requiredTicks, BlockTypeId replacement) {
        this(kind, tool, requiredTicks, replacement, ComponentGrade.STANDARD,
                List.of(Objects.requireNonNull(material, "material")));
    }

    /**
     * @return the primary material: the first one listed
     */
    public RepairMaterial material() {
        return materials.get(0);
    }

    /**
     * The same work at another grade and cost.
     *
     * @param nextGrade the grade
     * @param nextMaterials the materials, primary first
     * @return the recipe
     */
    public RepairRecipe costing(ComponentGrade nextGrade, List<RepairMaterial> nextMaterials) {
        return new RepairRecipe(kind, tool, requiredTicks, replacement, nextGrade, nextMaterials);
    }
}
