package dev.voidcraft.adapter.fabric.assembly;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** The core has no ship-system role or tick loop. */
public final class AssemblyCoreEntity extends BlockEntity {
    private dev.voidcraft.model.assembly.AssemblySummary summary = AssemblyMenu.scan("New Ship");

    public dev.voidcraft.model.assembly.AssemblySummary summary() { return summary; }
    public void summary(dev.voidcraft.model.assembly.AssemblySummary value) { summary = value; }
    public AssemblyCoreEntity(BlockPos pos, BlockState state) {
        super(AssemblyRegistrations.entityType, pos, state);
    }
}
