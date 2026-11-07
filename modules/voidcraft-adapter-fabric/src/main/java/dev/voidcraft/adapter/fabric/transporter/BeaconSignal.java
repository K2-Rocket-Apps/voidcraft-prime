package dev.voidcraft.adapter.fabric.transporter;

import dev.voidcraft.model.transporter.BeaconState;
import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/**
 * A transport beacon's look on its {@code signal} block state (plan section 5.9), written by the server from the
 * beacon's cell and damage so it replicates with the chunk: grey offline, green transmitting, amber on a low cell, red
 * when damaged.
 */
public enum BeaconSignal implements StringRepresentable {
    /** Dark: its cell is empty, or the server has not written it yet. */
    OFFLINE("offline", 0),
    /** Transmitting: the head turns and the light is green. */
    TRANSMITTING("transmitting", 7),
    /** Transmitting on a low cell: amber. */
    LOW("low", 5),
    /** Hit: it still transmits, red and flickering. */
    DAMAGED("damaged", 4);

    /** The block-state property. */
    public static final EnumProperty<BeaconSignal> PROPERTY = EnumProperty.create("signal", BeaconSignal.class);

    private final String serialized;
    private final int light;

    BeaconSignal(String serialized, int light) {
        this.serialized = serialized;
        this.light = light;
    }

    @Override
    public String getSerializedName() {
        return serialized;
    }

    /** @return the block light it gives off */
    public int light() {
        return light;
    }

    /**
     * @param state a beacon's state
     * @return the look that shows it
     */
    public static BeaconSignal of(BeaconState state) {
        return switch (java.util.Objects.requireNonNull(state, "state")) {
            case TRANSMITTING -> TRANSMITTING;
            case LOW_CELL -> LOW;
            case OFFLINE -> OFFLINE;
            case DAMAGED -> DAMAGED;
        };
    }
}
