package dev.voidcraft.adapter.fabric.client.space;

import dev.voidcraft.model.planet.PlanetProfile;
import dev.voidcraft.model.planet.PlanetProfiles;
import net.fabricmc.fabric.api.client.rendering.v1.DimensionRenderingRegistry;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * How the air over a planet surface looks (ADR-0176 D7): Earth's, without Earth's clouds or the orange fan it draws at
 * sunrise and sunset. The day, the fog and the light are as before: their colours are each surface's own biome's, which
 * is what gives Mars its tan dust haze and Luna its black sky.
 *
 * <p>Registered for every shipped profile under its surface's own id, the one its dimension type's {@code effects}
 * names.
 */
public final class PlanetSurfaceEffects extends DimensionSpecialEffects.OverworldEffects {

    /** Registers the effects of every planet surface. Called once at client start. */
    public static void registerAll() {
        for (PlanetProfile planet : PlanetProfiles.all()) {
            DimensionRenderingRegistry.registerDimensionEffects(
                    new ResourceLocation(planet.surface().namespace(), planet.surface().path()),
                    new PlanetSurfaceEffects());
        }
    }

    @Override
    public float getCloudHeight() {
        return Float.NaN;
    }

    @Override
    public float @Nullable [] getSunriseColor(float timeOfDay, float partialTick) {
        return null;
    }
}
