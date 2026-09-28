package dev.voidcraft.adapter.fabric.transit;

import dev.voidcraft.model.transit.TurboliftStop;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What a turbolift pad keeps in the level: the name a builder gave it, if any, so the stop it is
 * keeps that name across restarts. Nothing else about a pad is stored here; whether it is in
 * service is its component's, and where it goes is the gateway's.
 */
public final class TurboliftPadBlockEntity extends BlockEntity {

    static final String LABEL = "Label";

    private String label = "";

    /**
     * @param pos where the level stores the pad
     * @param state its block state
     */
    public TurboliftPadBlockEntity(BlockPos pos, BlockState state) {
        super(TurboliftRegistrations.padBlockEntityType(), pos, state);
    }

    /** @return the pad's given name, empty when it has none */
    public Optional<String> label() {
        return label.isBlank() ? Optional.empty() : Optional.of(label);
    }

    /**
     * Names the pad. A name longer than a stop's label is cut rather than refused.
     *
     * @param name the name, blank to clear it
     */
    public void setLabel(String name) {
        String stripped = name == null ? "" : name.strip();
        label = stripped.length() > TurboliftStop.MAX_LABEL_LENGTH
                ? stripped.substring(0, TurboliftStop.MAX_LABEL_LENGTH) : stripped;
        setChanged();
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        setLabelQuietly(tag.getString(LABEL));
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        if (!label.isBlank()) {
            tag.putString(LABEL, label);
        }
    }

    private void setLabelQuietly(String name) {
        String stripped = name.strip();
        label = stripped.length() > TurboliftStop.MAX_LABEL_LENGTH
                ? stripped.substring(0, TurboliftStop.MAX_LABEL_LENGTH) : stripped;
    }
}
