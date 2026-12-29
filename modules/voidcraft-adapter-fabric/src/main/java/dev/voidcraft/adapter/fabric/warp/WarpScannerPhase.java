package dev.voidcraft.adapter.fabric.warp;

import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.properties.EnumProperty;

/**
 * How a warp scanner looks (ADR-0186): the {@code phase} block state the server writes from its own scan, so it
 * replicates with the chunk an observer already has and no client decides it. A runtime projection: a ship copy never
 * carries it (a copied scanner starts idle). The light levels are placeholders until the scanner's look is designed.
 */
public enum WarpScannerPhase implements StringRepresentable {
    /** It works, and holds no forming warp field (or another scanner of hers is the one she reads by). */
    IDLE("idle", 3),
    /** It is the scanner she reads by, and holds at least one forming warp field. */
    READING("reading", 7),
    /** It reads nothing: destroyed, damaged, unpowered, or drowned by her own hot coils. */
    BLIND("blind", 0);

    /** The block-state property every warp scanner carries. */
    public static final EnumProperty<WarpScannerPhase> PROPERTY = EnumProperty.create("phase", WarpScannerPhase.class);

    private final String serialized;
    private final int light;

    WarpScannerPhase(String serialized, int light) {
        this.serialized = serialized;
        this.light = light;
    }

    /** @return the block light the scanner emits in this phase */
    public int light() {
        return light;
    }

    @Override
    public String getSerializedName() {
        return serialized;
    }
}
