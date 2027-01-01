package dev.voidcraft.client.space;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.content.ContentRandom;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The sky as pure data (ADR-0109 D14): a projection and some settings become a list of draw
 * primitives.
 *
 * <p>Nothing here knows about Minecraft, so the level-of-detail ladder, the pixel floor, the dust and
 * the accessibility rules are all tested without a game. The Fabric renderer only emits what this
 * returns, camera-relative and in {@code float}, which is safe because every entry is a unit direction
 * and an angle: a body 1e13 m away has no representable {@code float} position but has both of those.
 *
 * <p>The output is a pure function of its two arguments and is identical on every call. Draws are
 * ordered stars, then dust, then bodies, so a body is never hidden by the dust of a region behind it.
 * A frame never exceeds {@link #MAX_DRAWS}.
 *
 * <p><b>An anomaly</b> (Issue #38 slice 3) is drawn as a translucent glowing disc with no lit side that pulses unless
 * the player asked for less motion or less flashing; a vessel is an ordinary lit disc, and either is a point at the
 * impostor level.
 *
 * <p><b>A region (a {@code FIELD} entry) is drawn as dust.</b> Every point in a horizontal disc is
 * {@code normalize(u + tan(a) * r * (cos t, 0, sin t))}, with {@code u} the direction to its centre
 * and {@code a} its angular radius, so the grains are placed from those two numbers and the region's
 * key alone. A region draws no body of its own: a circular glow would be the wrong shape for a flat
 * disc.
 */
public final class SkyScene {

    /** The most draws one frame holds: 2,400 stars, 600 grains of dust and 200 bodies, with room to trade. */
    public static final int MAX_DRAWS = 3_200;

    /** The most grains of dust one frame holds. */
    static final int MAX_DUST = 600;

    /** Stars in the fancy sky; the fast sky and a secondary pass draw {@link #FAST_STARS}. */
    static final int FANCY_STARS = 2_400;

    /** Stars in the fast sky and in the viewscreen's nested pass. */
    static final int FAST_STARS = 800;

    /**
     * Below this an entry is not drawn at all. The server already omits anything under 2e-5 rad, so this
     * is a defensive floor far beneath it: the pixel-size clamp must not resurrect what the server
     * decided was invisible.
     */
    static final double MIN_DRAWN_RADIANS = 1.0e-6;

    /**
     * An anomaly's field is a faint translucent glow, not a body: bright enough to find against black, faint enough
     * that a star behind it still shows. (Issue #38 slice 3, a GAMEPLAY-VALUE look ruling.)
     */
    static final float ANOMALY_ALPHA = 0.30f;

    private static final double GRAIN_PER_RADIAN = 1.0 / 0.0004;
    private static final int MIN_GRAINS = 24;

    /**
     * One frame's draws.
     *
     * @param draws everything to draw, back to front: stars, dust, bodies
     * @param starCount how many of {@code draws} are stars
     * @param dustCount how many follow as dust
     * @param bodyCount how many projection entries were drawn, a region counting as one although it is
     *     drawn as {@code dustCount} grains
     */
    public record Frame(List<SkyDraw> draws, int starCount, int dustCount, int bodyCount) {

        public Frame {
            draws = List.copyOf(draws);
        }
    }

    private SkyScene() {
    }

    /**
     * @param sky what the server last sent, possibly omitted
     * @param settings this frame's settings
     * @return the draws
     */
    public static Frame build(SkyProjection sky, SkySettings settings) {
        Objects.requireNonNull(sky, "sky");
        Objects.requireNonNull(settings, "settings");
        boolean rich = settings.fancy() && !settings.secondaryPass();
        double minRadius = 0.75 * settings.pixelAngleRadians();
        boolean twinkles = !settings.motionReduced() && !settings.flashReduced();

        List<SkyDraw> draws = new ArrayList<>();
        List<SkyDraw.Point> stars = Starfield.generate(rich ? FANCY_STARS : FAST_STARS, settings.colorSafePalette(),
                GalaxyBackdrop.Sky.of(sky));
        for (SkyDraw.Point star : stars) {
            draws.add(adjusted(star, minRadius, twinkles));
        }

        List<CelestialProjection> drawable = new ArrayList<>();
        if (sky.available()) {
            for (CelestialProjection body : sky.bodies()) {
                // A SIMULATED object is real blocks near the observer: the world draws it, so the sky draws no
                // glyph (ADR-0109 D6).
                if (body.angularRadiusRadians() >= MIN_DRAWN_RADIANS && body.lod() != SpaceLod.SIMULATED) {
                    drawable.add(body);
                }
            }
        }
        int bodyDraws = 0;
        Optional<WorldVector> light = Optional.empty();
        for (CelestialProjection body : drawable) {
            if (body.kind() != CelestialKind.FIELD) {
                bodyDraws++;
            }
            if (light.isEmpty() && body.kind() == CelestialKind.STAR) {
                light = Optional.of(body.direction());
            }
        }

        int dustBudget = Math.max(0, Math.min(MAX_DUST, MAX_DRAWS - stars.size() - bodyDraws));
        int grainCeiling = rich ? MAX_DUST : 200;
        int dustCount = 0;
        for (CelestialProjection body : drawable) {
            if (body.kind() == CelestialKind.FIELD && dustCount < dustBudget) {
                int wanted = Math.max(MIN_GRAINS, Math.min(grainCeiling,
                        (int) Math.round(body.angularRadiusRadians() * GRAIN_PER_RADIAN)));
                int grains = Math.min(wanted, dustBudget - dustCount);
                dust(body, grains, minRadius, settings, draws);
                dustCount += grains;
            }
        }

        // ADR-0126 D4: stars, planets and moons with a presentation are drawn as themselves, farthest first, so a
        // near moon passes in front of a far planet. A star, planet or moon the sky did not present (it keeps its
        // seven largest) is a plain disc drawn before them, behind every presented body: it has no depth rank, and a
        // small body drawn over a planet it is really behind (a moon beside its planet, Issue #40's review) is a black
        // hole in that planet, where one hidden behind a planet it is really in front of is only a missed speck.
        // Every other glyph (a station, a wreck, a rock, an anomaly, a waypoint) is drawn after them, as before.
        List<SkyDraw> behind = new ArrayList<>();
        List<SkyDraw> glyphs = new ArrayList<>();
        List<SkyDraw.Celestial> celestials = new ArrayList<>();
        for (CelestialProjection body : drawable) {
            if (body.kind() != CelestialKind.FIELD) {
                SkyDraw draw = drawBody(body, minRadius, settings, light);
                if (draw instanceof SkyDraw.Disc disc && body.presentation().isPresent()) {
                    celestials.add(new SkyDraw.Celestial(body.key(), body.kind(), body.direction(),
                            body.angularRadiusRadians(), disc.rgb(), body.presentation().get(), disc));
                } else if (natural(body.kind())) {
                    behind.add(draw);
                } else {
                    glyphs.add(draw);
                }
            }
        }
        celestials.sort(Comparator.comparingInt((SkyDraw.Celestial celestial) -> celestial.presentation().depthRank())
                .thenComparing(celestial -> celestial.key().toString()));
        draws.addAll(behind);
        draws.addAll(celestials);
        draws.addAll(glyphs);
        return new Frame(draws, stars.size(), dustCount, drawable.size());
    }

    /** Whether a body is a star, a planet or a moon: one a presented body may stand in front of. */
    private static boolean natural(CelestialKind kind) {
        return kind == CelestialKind.STAR || kind == CelestialKind.PLANET || kind == CelestialKind.MOON;
    }

    private static SkyDraw.Point adjusted(SkyDraw.Point star, double minRadius, boolean twinkles) {
        double radius = Math.max(star.radiusRadians(), minRadius);
        boolean twinkle = star.twinkle() && twinkles;
        if (radius == star.radiusRadians() && twinkle == star.twinkle()) {
            return star;
        }
        return new SkyDraw.Point(star.direction(), radius, star.rgb(), star.alpha(), twinkle);
    }

    private static SkyDraw drawBody(CelestialProjection body, double minRadius, SkySettings settings,
            Optional<WorldVector> light) {
        double radius = Math.max(body.angularRadiusRadians(), minRadius);
        int rgb = SkyPalette.rgbOf(body.appearance(), settings.colorSafePalette());
        if (body.lod() == SpaceLod.IMPOSTOR) {
            return new SkyDraw.Point(body.direction(), radius, rgb, 1.0f, false);
        }
        if (body.kind() == CelestialKind.ANOMALY) {
            // A field, not a sphere: translucent, glowing, with no lit side, and it breathes unless the player asked
            // for less motion or less flashing.
            boolean pulses = !settings.motionReduced() && !settings.flashReduced();
            return new SkyDraw.Disc(body.direction(), radius, rgb, ANOMALY_ALPHA, true, Optional.empty(), pulses);
        }
        boolean star = body.kind() == CelestialKind.STAR;
        return new SkyDraw.Disc(body.direction(), radius, rgb, 1.0f, star, star ? Optional.empty() : light, false);
    }

    private static void dust(CelestialProjection region, int grains, double minRadius, SkySettings settings,
            List<SkyDraw> out) {
        WorldVector u = region.direction();
        // The disc is at distance d and radius R, so R / d = tan(a). The angle is clamped well short of
        // a right angle only so that a hand-built projection cannot make the tangent explode.
        double t = Math.tan(Math.min(region.angularRadiusRadians(), 1.55));
        long seed = ContentRandom.fnv1a(region.key().toString());
        int rgb = SkyPalette.rgbOf(region.appearance(), settings.colorSafePalette());
        for (int i = 0; i < grains; i++) {
            long h = ContentRandom.mix(seed + i * 0x9E3779B97F4A7C15L);
            double r = Math.sqrt(ContentRandom.unit(ContentRandom.mix(h + 1)));
            double theta = 2.0 * Math.PI * ContentRandom.unit(ContentRandom.mix(h + 2));
            double x = u.x() + t * r * Math.cos(theta);
            double y = u.y();
            double z = u.z() + t * r * Math.sin(theta);
            double length = Math.sqrt(x * x + y * y + z * z);
            if (!(length > 1.0e-12)) {
                // A horizon-level region's grain landed exactly opposite its centre: fall back to the
                // centre rather than divide by zero. It has measure zero, and must still not be a NaN.
                x = u.x();
                y = u.y();
                z = u.z();
                length = Math.sqrt(x * x + y * y + z * z);
            }
            float alpha = (float) (0.3 + 0.5 * ContentRandom.unit(ContentRandom.mix(h + 3)));
            out.add(new SkyDraw.Point(new WorldVector(x / length, y / length, z / length), minRadius, rgb, alpha,
                    false));
        }
    }
}
