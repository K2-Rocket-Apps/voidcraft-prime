package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.tractor.TractorEmitterClientState;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.tractor.TractorEmitterStates;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * The logic's side of the Graviton model (tractor v2, join item E): what the server last said of the emitter at one
 * block, as {@link EmitterMotion} takes it. It decides nothing; an emitter the server has not spoken of is COLD.
 */
public final class EmitterTold {

    private static final EmitterMotion.Told COLD = new EmitterMotion.Told(TractorEmitterPhase.COLD, 0.0, false, 0.0,
            0.0);

    private EmitterTold() {
    }

    /** The watch the emitter's block entity renderer is made with. */
    public static EmitterRenderer.Watch watch() {
        return EmitterTold::told;
    }

    private static EmitterMotion.Told told(BlockEntity emitter, float partialTick) {
        if (emitter.getLevel() == null) {
            return COLD;
        }
        BlockPos pos = emitter.getBlockPos();
        // On a ship the block entity stands in the shipyard, so its position is the cell the server names.
        Optional<Long> ship = VsClientShipTransforms.shipOwningPlacedBlock(emitter.getLevel(), pos);
        if (ship.isEmpty()) {
            return COLD;
        }
        return of(TractorEmitterClientState.emitters(), ship.get(), new BlockCell(pos.getX(), pos.getY(),
                pos.getZ()), TractorEmitterClientState.tick(), partialTick);
    }

    /**
     * @param states what the client was told
     * @param ship the emitter's ship, its Valkyrien Skies id
     * @param cell the emitter's cell on her
     * @param tick the client's tractor clock
     * @param partialTick the frame's part of a tick
     * @return what the model is told
     */
    static EmitterMotion.Told of(TractorEmitterStates states, long ship, BlockCell cell, long tick,
            float partialTick) {
        Optional<TractorEmitterStates.View> view = states.find(ship, cell);
        if (view.isEmpty()) {
            return COLD;
        }
        TractorEmitterSample sample = view.get().sample();
        return new EmitterMotion.Told(sample.phase(), view.get().progress(tick, partialTick),
                sample.has(TractorEmitterSample.QUICK), sample.strainFraction(), sample.heat());
    }
}
