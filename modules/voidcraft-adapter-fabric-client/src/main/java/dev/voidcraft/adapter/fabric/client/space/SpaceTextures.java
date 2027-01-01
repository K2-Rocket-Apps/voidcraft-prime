package dev.voidcraft.adapter.fabric.client.space;

import com.mojang.blaze3d.platform.NativeImage;
import dev.voidcraft.client.space.CelestialTextures;
import dev.voidcraft.client.space.GalaxyBackdrop;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SurfaceCategory;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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
 * Both are painted on a background thread: the backdrop is two million pixels and a body's atlas a hundred thousand
 * (six faces of {@link CelestialTextures#FACE} squared), each taking far longer than a frame. Until a picture is
 * ready the sky draws no backdrop, and the body as its plain disc.
 *
 * <p><b>A resource pack may replace a body's map</b> at {@code voidcraft:textures/space/body/<ns>/<path>.png}, in
 * the {@link CelestialTextures} layout; a file of the wrong size is ignored and named once.
 *
 * <p>Render thread only. {@link #release} frees everything, on disconnect and on resource reload
 * ({@link SpaceShaders} calls it from the reload's shader registration).
 */
final class SpaceTextures {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/space-sky");

    /** The backdrop's size: an equirectangular sky at about a fifth of a degree a pixel. */
    static final int BACKDROP_WIDTH = 2048;
    static final int BACKDROP_HEIGHT = 1024;

    /** Painted by this many threads: whole it takes one thread three seconds, too long after an arrival. */
    private static final int BACKDROP_STRIPS = 4;

    /** The most body atlases kept; a sky holds at most a few dozen stars, planets and moons. */
    private static final int MAX_BODIES = 48;

    private static CompletableFuture<int[]> backdropPainting;
    private static boolean paintingColorSafe;
    private static GalaxyBackdrop.Sky paintingSky;
    private static DynamicTexture backdrop;
    private static boolean backdropColorSafe;
    private static GalaxyBackdrop.Sky backdropSky;
    private static boolean backdropFailed;
    private static final Map<CelestialKey, Atlas> BODIES = new HashMap<>();
    private static final Map<CelestialKey, CompletableFuture<int[]>> PAINTING = new HashMap<>();
    private static final Set<CelestialKey> FAILED = new HashSet<>();

    /**
     * One body's face atlas on the GPU and its size, which the shader needs to draw whole texels.
     *
     * @param id the texture id
     * @param width its width in texels
     * @param height its height in texels
     */
    record Atlas(int id, int width, int height) {
    }

    private static final Map<CelestialKey, DynamicTexture> TEXTURES = new HashMap<>();

    private SpaceTextures() {
    }

    /**
     * @param sky the galaxy the viewer stands in (ADR-0194)
     * @param colorSafe whether the backdrop should use the colour-safe palette
     * @return the backdrop's texture id, once a painting is ready; the previous galaxy's or palette's picture is
     *     shown while the new one paints
     */
    static Optional<Integer> backdrop(GalaxyBackdrop.Sky sky, boolean colorSafe) {
        if (backdropFailed) {
            return Optional.empty();
        }
        boolean current = backdrop != null && backdropColorSafe == colorSafe && backdropSky == sky;
        if (!current && (backdropPainting == null || paintingColorSafe != colorSafe || paintingSky != sky)) {
            paintingColorSafe = colorSafe;
            paintingSky = sky;
            int[] pixels = new int[BACKDROP_WIDTH * BACKDROP_HEIGHT];
            CompletableFuture<?>[] strips = new CompletableFuture<?>[BACKDROP_STRIPS];
            for (int i = 0; i < BACKDROP_STRIPS; i++) {
                int part = i;
                strips[i] = CompletableFuture.runAsync(() -> GalaxyBackdrop.paintStrip(sky, BACKDROP_WIDTH,
                        BACKDROP_HEIGHT, colorSafe, part, BACKDROP_STRIPS, pixels), Util.backgroundExecutor());
            }
            backdropPainting = CompletableFuture.allOf(strips).thenApply(ignored -> pixels);
        }
        if (backdropPainting != null && backdropPainting.isDone()) {
            CompletableFuture<int[]> done = backdropPainting;
            backdropPainting = null;
            if (done.isCompletedExceptionally() || done.isCancelled()) {
                backdropFailed = true;
                LOGGER.warn("The galaxy backdrop could not be painted; space is drawn without it",
                        done.handle((pixels, failure) -> failure).join());
                return Optional.empty();
            }
            if (paintingSky != sky || paintingColorSafe != colorSafe) {
                // She has gone back since it was begun: the picture held is the right one, or its own is next.
                return backdrop == null ? Optional.empty() : Optional.of(backdrop.getId());
            }
            if (backdrop != null) {
                backdrop.close();
            }
            backdrop = upload(done.join(), BACKDROP_WIDTH, BACKDROP_HEIGHT, true);
            backdropColorSafe = paintingColorSafe;
            backdropSky = paintingSky;
        }
        return backdrop == null ? Optional.empty() : Optional.of(backdrop.getId());
    }

    /**
     * @param key the body
     * @param category its surface
     * @return its face atlas, or empty while it is being painted (the sky then draws the body's plain disc)
     */
    static Optional<Atlas> body(CelestialKey key, SurfaceCategory category) {
        Atlas atlas = BODIES.get(key);
        if (atlas != null) {
            return Optional.of(atlas);
        }
        if (FAILED.contains(key)) {
            return Optional.empty();
        }
        if (BODIES.size() >= MAX_BODIES) {
            releaseBodies();
        }
        Optional<DynamicTexture> override = PAINTING.containsKey(key) ? Optional.empty() : override(key);
        DynamicTexture texture;
        if (override.isPresent()) {
            texture = override.get();
        } else {
            CompletableFuture<int[]> painting = PAINTING.computeIfAbsent(key, ignored -> CompletableFuture
                    .supplyAsync(() -> CelestialTextures.paint(key, category), Util.backgroundExecutor()));
            if (!painting.isDone()) {
                return Optional.empty();
            }
            PAINTING.remove(key);
            if (painting.isCompletedExceptionally() || painting.isCancelled()) {
                LOGGER.warn("{}'s map could not be painted; it is drawn as a disc", key,
                        painting.handle((pixels, failure) -> failure).join());
                // Remembered, so a failing painter is not restarted every frame.
                FAILED.add(key);
                return Optional.empty();
            }
            texture = upload(painting.join(), CelestialTextures.WIDTH, CelestialTextures.HEIGHT, true);
        }
        NativeImage pixels = texture.getPixels();
        atlas = new Atlas(texture.getId(), pixels == null ? CelestialTextures.WIDTH : pixels.getWidth(),
                pixels == null ? CelestialTextures.HEIGHT : pixels.getHeight());
        TEXTURES.put(key, texture);
        BODIES.put(key, atlas);
        return Optional.of(atlas);
    }

    /** @return what the sky's textures hold, as display lines */
    static java.util.List<String> report() {
        long bytes = 0L;
        for (Atlas atlas : BODIES.values()) {
            bytes += (long) atlas.width() * atlas.height() * 4L;
        }
        return java.util.List.of(String.format(java.util.Locale.ROOT,
                "textures: %d body maps held (%.2f MiB of at most %d), %d painting, %d failed, backdrop %s",
                BODIES.size(), bytes / (1024.0 * 1024.0), MAX_BODIES, PAINTING.size(), FAILED.size(),
                backdropFailed ? "failed" : backdrop != null ? "held" : "not yet"));
    }

    /**
     * @param key a body
     * @return whether its map could not be painted, so it stays a disc until the next reload
     */
    static boolean failed(CelestialKey key) {
        return FAILED.contains(key);
    }

    private static void releaseBodies() {
        TEXTURES.values().forEach(DynamicTexture::close);
        TEXTURES.clear();
        BODIES.clear();
        // A painting still running finishes into nothing: its future is dropped with the map.
        PAINTING.clear();
        FAILED.clear();
    }

    /**
     * Frees every texture: on disconnect, and on every resource reload (a resource pack may have added or removed a
     * body's map, and a body's category may have changed with new content).
     */
    static void release() {
        releaseBodies();
        if (backdrop != null) {
            backdrop.close();
            backdrop = null;
        }
        backdropPainting = null;
        backdropFailed = false;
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
