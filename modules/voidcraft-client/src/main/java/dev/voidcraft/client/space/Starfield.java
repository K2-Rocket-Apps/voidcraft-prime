package dev.voidcraft.client.space;

import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.content.ContentRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The client's own background stars (ADR-0109 D14).
 *
 * <p>The sky projection carries no star field and is empty past the envelope, so the stars cannot come
 * from the server. They are generated here from a fixed seed, so every client and every world sees the
 * same sky and nothing about them needs to be sent. A smaller field is a prefix of a larger one, so
 * lowering the graphics setting removes stars and never rearranges them.
 */
public final class Starfield {

    /** The fixed seed: the same stars for everyone. */
    public static final long SEED = 0x5EED0F5BACEL;

    /** The smallest star, in radians: about 0.02 degrees. */
    public static final double MIN_RADIUS_RADIANS = 0.0004;

    /** The largest star, in radians: about 0.06 degrees. */
    public static final double MAX_RADIUS_RADIANS = 0.0010;

    private static final Map<Field, List<SkyDraw.Point>> CACHE = new ConcurrentHashMap<>();

    private record Field(int count, boolean colorSafe, GalaxyBackdrop.Sky sky) {
    }

    private Starfield() {
    }

    /**
     * @param count how many stars
     * @return that many stars in the default palette, the same list every time
     * @throws IllegalArgumentException when {@code count} is negative
     */
    public static List<SkyDraw.Point> generate(int count) {
        return generate(count, false);
    }

    /**
     * @param count how many stars
     * @param colorSafe whether to tint them from the colour-blind-safe palette
     * @return that many stars, the same list every time for the same arguments
     * @throws IllegalArgumentException when {@code count} is negative
     */
    public static List<SkyDraw.Point> generate(int count, boolean colorSafe) {
        return generate(count, colorSafe, GalaxyBackdrop.Sky.MILKY_WAY);
    }

    /**
     * @param count how many stars
     * @param colorSafe whether to tint them from the colour-blind-safe palette
     * @param sky the galaxy the viewer stands in, which has stars of its own (ADR-0194)
     * @return that many stars, the same list every time for the same arguments
     * @throws IllegalArgumentException when {@code count} is negative
     */
    public static List<SkyDraw.Point> generate(int count, boolean colorSafe, GalaxyBackdrop.Sky sky) {
        if (count < 0) {
            throw new IllegalArgumentException("count must not be negative, got " + count);
        }
        return CACHE.computeIfAbsent(new Field(count, colorSafe, sky), Starfield::build);
    }

    private static List<SkyDraw.Point> build(Field field) {
        int count = field.count();
        long seed = field.sky() == GalaxyBackdrop.Sky.MILKY_WAY ? SEED
                : ContentRandom.mix(SEED + field.sky().ordinal());
        List<SkyDraw.Point> stars = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            long h = ContentRandom.mix(seed ^ ((long) i << 20));
            double y = 2.0 * ContentRandom.unit(ContentRandom.mix(h + 1)) - 1.0;
            double angle = 2.0 * Math.PI * ContentRandom.unit(ContentRandom.mix(h + 2));
            // ADR-0126 D3: the field is denser along the galaxy's band, so the stars and the backdrop agree. Each star
            // is still drawn from its own index's stream alone, so a smaller field stays a prefix of a larger one.
            for (int attempt = 1; attempt < 8; attempt++) {
                double ringTry = Math.sqrt(Math.max(0.0, 1.0 - y * y));
                WorldVector candidate = new WorldVector(ringTry * Math.cos(angle), y, ringTry * Math.sin(angle));
                double keep = GalaxyBackdrop.starDensity(field.sky(), candidate) / 3.6;
                if (ContentRandom.unit(ContentRandom.mix(h + 100 + attempt)) < keep) {
                    break;
                }
                y = 2.0 * ContentRandom.unit(ContentRandom.mix(h + 200 + attempt)) - 1.0;
                angle = 2.0 * Math.PI * ContentRandom.unit(ContentRandom.mix(h + 300 + attempt));
            }
            double ring = Math.sqrt(Math.max(0.0, 1.0 - y * y));
            double brightness = ContentRandom.unit(ContentRandom.mix(h + 3));
            double size = ContentRandom.unit(ContentRandom.mix(h + 4));
            stars.add(new SkyDraw.Point(
                    new WorldVector(ring * Math.cos(angle), y, ring * Math.sin(angle)),
                    MIN_RADIUS_RADIANS + (MAX_RADIUS_RADIANS - MIN_RADIUS_RADIANS) * size * size,
                    SkyPalette.starTint(h + 5, field.colorSafe()),
                    (float) (0.2 + 0.8 * brightness * brightness * brightness),
                    ContentRandom.unit(ContentRandom.mix(h + 6)) < 0.3));
        }
        return List.copyOf(stars);
    }
}
