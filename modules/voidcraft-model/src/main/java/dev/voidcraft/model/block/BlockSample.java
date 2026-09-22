package dev.voidcraft.model.block;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Objects;
import java.util.Optional;

/**
 * What one ship-local cell contains, as of the tick it was sampled in.
 *
 * <p>Four fields on purpose, and the fourth arrived with a reason. Everything a gameplay system
 * wants to know beyond "what is here, does it block, and which way was it put down" — hardness,
 * component identity, capability, health, seal behaviour — belongs to the issue that owns that
 * model, and a Ship API that answered those questions would be deciding them.
 *
 * <p><b>Why facing belongs here and hardness does not.</b> ADR-0006 D5 kept this record to cell,
 * type, and solid "and nothing more", and Issue #130 needed one more: a thruster's ship-local
 * thrust axis comes from the way its block was placed, and the discovery rule that authors the
 * component is handed nothing but a sample. Facing is the same kind of fact as {@code solid} —
 * raw placement geometry the platform already stores on the block, readable without consulting
 * any gameplay model — rather than the kind of gameplay judgement the three-field rule was
 * protecting against. It is {@link Optional} because most blocks have no facing at all, and an
 * absent facing is a real answer a rule is expected to handle rather than a defect: see
 * {@code ThrusterDiscoveryRules}, which refuses to author an actuator whose axis it cannot know.
 *
 * @param cell the cell that was sampled
 * @param type what is in it
 * @param solid whether it blocks movement and seals a compartment boundary
 * @param facing which way the block was placed, empty when the block type has no facing
 */
public record BlockSample(
        BlockCell cell, BlockTypeId type, boolean solid, Optional<BlockFacing> facing) {

    public BlockSample {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(facing, "facing");
    }

    /**
     * A sample of a block with no facing.
     *
     * @param cell the cell that was sampled
     * @param type what is in it
     * @param solid whether it blocks movement and seals a compartment boundary
     */
    public BlockSample(BlockCell cell, BlockTypeId type, boolean solid) {
        this(cell, type, solid, Optional.empty());
    }

    /**
     * An empty cell.
     *
     * @param cell the cell
     * @return a sample reporting air and no occupancy
     */
    public static BlockSample empty(BlockCell cell) {
        return new BlockSample(cell, BlockTypeId.AIR, false, Optional.empty());
    }

    /**
     * A sample of a block placed pointing one way.
     *
     * @param cell the cell that was sampled
     * @param type what is in it
     * @param solid whether it blocks movement and seals a compartment boundary
     * @param facing which way the block was placed
     * @return the sample
     */
    public static BlockSample oriented(
            BlockCell cell, BlockTypeId type, boolean solid, BlockFacing facing) {
        Objects.requireNonNull(facing, "facing");
        return new BlockSample(cell, type, solid, Optional.of(facing));
    }
}
