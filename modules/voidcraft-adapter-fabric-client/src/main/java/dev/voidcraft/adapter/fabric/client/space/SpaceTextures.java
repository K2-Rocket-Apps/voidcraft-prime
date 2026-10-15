package dev.voidcraft.adapter.fabric.client.space;

import com.mojang.blaze3d.platform.NativeImage;
import dev.voidcraft.client.space.CelestialTextures;
import dev.voidcraft.client.space.GalaxyBackdrop;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SurfaceCategory;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The space sky's GPU textures (ADR-0126 D3, D4): the galaxy backdrop and one face atlas per body.
 *
 * <p>Pictures are painted by the pure classes in {@code voidcraft-client}; this class only uploads them.
 * The backdrop is painted once on a background thread, since it is half a million pixels, and the sky draws
 * no backdrop until it is ready. A body's atlas is small and painted on first sight.
 *
 * <p><b>A resource pack may replace a body's map</b> at {@code voidcraft:textures/space/body/<ns>/<path>.png}, in
 * the {@link CelestialTextures} layout; a file of the wrong size is ignored and named once.
 *
 * <p>Render thread only. {@link #release} frees everything, on disconnect and on resource reload.
 */
final class SpaceTextures {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/space-sky");

    /** The backdrop's size: an equirectangular sky at about a fifth of a degree a pixel. */
    static final int BACKDROP_WIDTH = 2048;
    static final int BACKDROP_HEIGHT = 1024;

    /** The most body atlases kept; a sky holds at most a few dozen stars, planets and moons. */
    private static final int MAX_BODIES = 48;

    private static CompletableFuture<int[]> backdropPainting;
    private static boolean backdropColorSafe;
    private static DynamicTexture backdrop;
    private static final Map<CelestialKey, DynamicTexture> BODIES = new HashMap<>();

    private SpaceTextures() {
    }

    /**
     * @param colorSafe whether the backdrop should use the colour-safe palette
     * @return the backdrop's texture id, once it is painted
     */
    static Optional<Integer> backdrop(boolean colorSafe) {
        if (backdrop != null && backdropColorSafe == colorSafe) {
            return Optional.of(backdrop.getId());
        }
        if (backdropPainting == null || backdropColorSafe != colorSafe) {
            backdropColorSafe = colorSafe;
            backdropPainting = CompletableFuture.supplyAsync(
                    () -> GalaxyBackdrop.paint(BACKDROP_WIDTH, BACKDROP_HEIGHT, colorSafe), Util.backgroundExecutor());
            return backdrop == null ? Optional.empty() : Optional.of(backdrop.getId());
        }
        if (!backdropPainting.isDone()) {
            return backdrop == null ? Optional.empty() : Optional.of(backdrop.getId());
        }
        int[] pixels = backdropPainting.getNow(null);
        backdropPainting = null;
        if (pixels == null) {
            return Optional.empty();
        }
        if (backdrop != null) {
            backdrop.close();
        }
        backdrop = upload(pixels, BACKDROP_WIDTH, BACKDROP_HEIGHT, true);
        return Optional.of(backdrop.getId());
    }

    /**
     * @param key the body
     * @param category its surface
     * @return its face atlas's texture id
     */
    static int body(CelestialKey key, SurfaceCategory category) {
        DynamicTexture texture = BODIES.get(key);
        if (texture == null) {
            if (BODIES.size() >= MAX_BODIES) {
                BODIES.values().forEach(DynamicTexture::close);
                BODIES.clear();
            }
            texture = override(key).orElseGet(() -> upload(CelestialTextures.paint(key, category),
                    CelestialTextures.WIDTH, CelestialTextures.HEIGHT, true));
            BODIES.put(key, texture);
        }
        return texture.getId();
    }

    /** Frees every texture. */
    static void release() {
        BODIES.values().forEach(DynamicTexture::close);
        BODIES.clear();
        if (backdrop != null) {
            backdrop.close();
            backdrop = null;
        }
        backdropPainting = null;
    }

    private static Optional<DynamicTexture> override(CelestialKey key) {
        ResourceLocation location = new ResourceLocation("voidcraft",
                "textures/space/body/" + key.namespace() + "/" + key.path() + ".png");
        Optional<Resource> resource = Minecraft.getInstance().getResourceManager().getResource(location);
        if (resource.isEmpty()) {
            return Optional.empty();
        }
        try (InputStream in = resource.get().open()) {
            NativeImage image = NativeImage.read(in);
            if (image.getWidth() * 2 != image.getHeight() * 3) {
                LOGGER.warn("{} is {} x {}, not a 3 x 2 atlas of square faces; the generated map is used", location,
                        image.getWidth(), image.getHeight());
                image.close();
                return Optional.empty();
            }
            DynamicTexture texture = new DynamicTexture(image);
            texture.setFilter(true, false);
            return Optional.of(texture);
        } catch (IOException unreadable) {
            LOGGER.warn("{} could not be read; the generated map is used", location, unreadable);
            return Optional.empty();
        }
    }

    private static DynamicTexture upload(int[] argb, int width, int height, boolean linear) {
        NativeImage image = new NativeImage(NativeImage.Format.RGBA, width, height, false);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int pixel = argb[y * width + x];
                // NativeImage holds ABGR.
                int abgr = (pixel & 0xFF00FF00) | ((pixel >> 16) & 0xFF) | ((pixel & 0xFF) << 16);
                image.setPixelRGBA(x, y, abgr);
            }
        }
        DynamicTexture texture = new DynamicTexture(image);
        texture.setFilter(linear, false);
        return texture;
    }
}
