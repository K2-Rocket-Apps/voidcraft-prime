package dev.voidcraft.adapter.fabric.client.space;

import net.fabricmc.fabric.api.client.rendering.v1.DimensionRenderingRegistry;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * How the space dimension's air looks (ADR-0126 D3): there is none.
 *
 * <p>Until this, {@code voidcraft:space} borrowed the End's effects, so its clear colour and fog were the
 * End's dim blue-grey and the stars sat on a murky wash. Space here is black: no fog colour, no sunrise
 * fan, no clouds. The lightmap stays forced bright, as it was, so hulls stay readable in a dimension with
 * no sky light; the directional light that gives them a lit side and a shadowed one is the sunlight pass's
 * ({@link SpaceSunlightPass}).
 *
 * <p>Registered under {@code voidcraft:space}, the id the dimension type's {@code effects} names.
 */
public final class SpaceDimensionEffects extends DimensionSpecialEffects {

    /** The id the dimension type names in its {@code effects} field. */
    public static final ResourceLocation ID = new ResourceLocation("voidcraft", "space");

    private SpaceDimensionEffects() {
        super(Float.NaN, false, SkyType.NONE, true, false);
    }

    /** Registers the effects. Called once at client start. */
    public static void registerAll() {
        DimensionRenderingRegistry.registerDimensionEffects(ID, new SpaceDimensionEffects());
    }

    @Override
    public Vec3 getBrightnessDependentFogColor(Vec3 color, float brightness) {
        return Vec3.ZERO;
    }

    @Override
    public boolean isFoggyAt(int x, int z) {
        return false;
    }

    @Override
    public float @Nullable [] getSunriseColor(float timeOfDay, float partialTick) {
        return null;
    }
}
