package dev.voidcraft.adapter.fabric.warp;

import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;

/**
 * How a warp coil glows (ADR-0171 D9): the {@code glow} and {@code charge} block states the server writes from the
 * ship's committed warp state, so they replicate with the chunk an observer already has and no client decides them.
 * A runtime projection: a ship copy never carries it (a copied coil starts dark).
 */
public enum WarpCoilGlow implements StringRepresentable {
    /** No warp in hand: the coil is dark. */
    IDLE("idle", 2),
    /** Drawing power into the field: blue bands crawl along it, brighter with {@link #CHARGE}. */
    CHARGING("charging", 7),
    /** The field is full and held. */
    READY("ready", 11),
    /** Spin-up and transit: the coil burns white-blue. */
    ENGAGED("engaged", 15),
    /** Cooling down: the coil fades from orange. */
    VENTING("venting", 9),
    /** Damaged, overheated or starved while holding a field: it flickers red. */
    FAULT("fault", 6);

    /** The block-state property every coil carries. */
    public static final EnumProperty<WarpCoilGlow> PROPERTY = EnumProperty.create("glow", WarpCoilGlow.class);

    /** The field's charge in quarters, 0 to 4. */
    public static final IntegerProperty CHARGE = IntegerProperty.create("charge", 0, 4);

    private final String serialized;
    private final int light;

    WarpCoilGlow(String serialized, int light) {
        this.serialized = serialized;
        this.light = light;
    }

    /** @return the block light the coil emits in this state */
    public int light() {
        return light;
    }

    @Override
    public String getSerializedName() {
        return serialized;
    }
}
