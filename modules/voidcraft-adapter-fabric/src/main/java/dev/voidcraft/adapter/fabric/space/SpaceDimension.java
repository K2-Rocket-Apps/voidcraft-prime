package dev.voidcraft.adapter.fabric.space;

import dev.voidcraft.model.space.DimensionKey;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

/**
 * ADR-0025 D1's one space dimension, {@code voidcraft:space}.
 *
 * <p>It is declared as data ({@code data/voidcraft/dimension/space.json}): an empty flat generator
 * over {@code minecraft:the_void}, so nothing generates and nothing spawns. Stars and planets are
 * never blocks in it — they are the celestial registry's, drawn from the sky projection — and the
 * sky renderer that draws them is Issue #38's.
 */
public final class SpaceDimension {

    public static final ResourceLocation ID = new ResourceLocation("voidcraft", "space");

    public static final ResourceKey<Level> LEVEL = ResourceKey.create(Registries.DIMENSION, ID);

    public static final DimensionKey KEY = new DimensionKey(ID.getNamespace(), ID.getPath());

    private SpaceDimension() {
    }
}
