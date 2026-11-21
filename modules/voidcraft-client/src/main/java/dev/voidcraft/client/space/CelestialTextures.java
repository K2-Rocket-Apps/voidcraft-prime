package dev.voidcraft.client.space;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SurfaceCategory;
import dev.voidcraft.model.content.ContentRandom;
import java.util.Objects;

/**
 * Each body's surface as six pixel-art faces of a cube (ADR-0126 D4).
 *
 * <p>Voidcraft draws its planets as cubes, a deliberate Minecraft look. The faces come from one
 * seeded 3D field evaluated on the unit sphere under each texel, so continents run over the cube's
 * edges without a seam, and two bodies of one category are different worlds: the seed is a hash of
 * the body's key, never sent.
 *
 * <p><b>Layout</b>, shared with the {@code space_body} shader: a 3 x 2 atlas of square faces, face
 * {@code f} at column {@code f % 3} and row {@code f / 3}, in the order +X, -X, +Y, -Y, +Z, -Z. On a
 * face whose normal is axis {@code k}, the texel at {@code (u, v)} is the point whose other two axes,
 * taken in the order (Z, Y) for X, (X, Z) for Y and (X, Y) for Z, are {@code 2u - 1} and {@code 2v - 1},
 * with {@code v} measured from the bottom row of the face upward.
 *
 * <p><b>Pixels</b> are {@code 0xAARRGGBB} with alpha meaning <i>emitted light</i>, not opacity: 0 is a
 * surface lit only by its star, 255 glows on its own (lava, a star's photosphere).
 *
 * <p>Body-local +Y is the spin axis, so ice caps sit at the poles a body turns about.
 */
public final class CelestialTextures {

    /** Texels along one face's edge. */
    public static final int FACE = 128;

    /** The atlas's width: three faces. */
    public static final int WIDTH = FACE * 3;

    /** The atlas's height: two faces. */
    public static final int HEIGHT = FACE * 2;

    private CelestialTextures() {
    }

    /**
     * @param key the body, whose name seeds its map
     * @param category what its surface is
     * @return the atlas, {@link #WIDTH} x {@link #HEIGHT} pixels, row 0 at the top
     */
    public static int[] paint(CelestialKey key, SurfaceCategory category) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(category, "category");
        long seed = ContentRandom.mix(ContentRandom.fnv1a(key.toString()) ^ 0x51A7E7C0FFEEL);
        Craters craters = new Craters(seed);
        int[] pixels = new int[WIDTH * HEIGHT];
        for (int face = 0; face < 6; face++) {
            int left = (face % 3) * FACE;
            int top = (face / 3) * FACE;
            for (int ty = 0; ty < FACE; ty++) {
                double v = (FACE - 1 - ty + 0.5) / FACE;
                for (int tx = 0; tx < FACE; tx++) {
                    double u = (tx + 0.5) / FACE;
                    double[] p = pointOn(face, 2.0 * u - 1.0, 2.0 * v - 1.0);
                    double length = Math.sqrt(p[0] * p[0] + p[1] * p[1] + p[2] * p[2]);
                    pixels[(top + ty) * WIDTH + left + tx] =
                            texel(category, seed, craters, p[0] / length, p[1] / length, p[2] / length);
                }
            }
        }
        return pixels;
    }

    /**
     * The point on the cube under a face's {@code (a, b)} coordinates, each in {@code [-1, 1]}.
     *
     * @param face 0 to 5: +X, -X, +Y, -Y, +Z, -Z
     * @param a the first in-face axis
     * @param b the second
     * @return {@code {x, y, z}}
     */
    static double[] pointOn(int face, double a, double b) {
        return switch (face) {
            case 0 -> new double[] {1.0, b, a};
            case 1 -> new double[] {-1.0, b, a};
            case 2 -> new double[] {a, 1.0, b};
            case 3 -> new double[] {a, -1.0, b};
            case 4 -> new double[] {a, b, 1.0};
            case 5 -> new double[] {a, b, -1.0};
            default -> throw new IllegalArgumentException("a cube has six faces, got " + face);
        };
    }

    private static int texel(SurfaceCategory category, long seed, Craters craters, double x, double y, double z) {
        double elevation = SkyNoise.fbm(seed, x * 2.2 + 3.0, y * 2.2 + 5.0, z * 2.2 + 7.0, 5);
        double detail = SkyNoise.fbm(seed + 3, x * 8.0, y * 8.0, z * 8.0, 3);
        double moisture = SkyNoise.fbm(seed + 9, x * 3.0 + 1.0, y * 3.0, z * 3.0 + 2.0, 4);
        double latitude = Math.abs(y);
        return switch (category) {
            case TERRAN -> terran(elevation, detail, moisture, latitude, 0.53);
            case OCEANIC -> terran(elevation, detail, moisture, latitude, 0.66);
            case DESERT -> desert(elevation, detail, latitude);
            case FROZEN -> frozen(elevation, detail, seed, x, y, z);
            case VOLCANIC -> volcanic(elevation, detail, seed, x, y, z);
            case BARREN -> barren(elevation, detail, craters.depth(x, y, z));
            case IRRADIATED -> irradiated(elevation, detail, seed, x, y, z);
            case GAS_GIANT -> gasGiant(seed, x, y, z);
            case STELLAR -> stellar(seed, x, y, z);
        };
    }

    private static int terran(double e, double detail, double moisture, double latitude, double sea) {
        if (latitude + 0.16 * (detail - 0.5) + 0.10 * (moisture - 0.5) > 0.91) {
            return detail > 0.5 ? 0x00F2F6FA : 0x00DCE8F2;
        }
        if (e < sea) {
            double depth = (sea - e) / sea;
            return depth > 0.18 ? 0x00173A86 : depth > 0.07 ? 0x001F4FA8 : 0x002E6BC9;
        }
        double height = (e - sea) / (1.0 - sea);
        if (height < 0.04) {
            return 0x00D8C78C;
        }
        if (height > 0.42) {
            return height > 0.55 ? 0x00ECEFF2 : 0x008E8A82;
        }
        if (moisture < 0.38) {
            return detail > 0.5 ? 0x00C9AE6A : 0x00B79A58;
        }
        if (height > 0.26) {
            return 0x00766A44;
        }
        return detail > 0.55 ? 0x00357A33 : detail > 0.42 ? 0x003F8B3A : 0x004E9A45;
    }

    private static int desert(double e, double detail, double latitude) {
        if (latitude + 0.14 * (detail - 0.5) > 0.94) {
            return 0x00F0ECE6;
        }
        if (e > 0.62) {
            return 0x007E4B2C;
        }
        if (e > 0.52) {
            return detail > 0.5 ? 0x00A4643A : 0x00995B33;
        }
        if (e < 0.38) {
            return 0x00C98A55;
        }
        return detail > 0.55 ? 0x00D9A066 : detail > 0.40 ? 0x00CF955C : 0x00BF844E;
    }

    private static int frozen(double e, double detail, long seed, double x, double y, double z) {
        double cracks = Math.abs(SkyNoise.fbm(seed + 21, x * 5.0, y * 5.0, z * 5.0, 3) - 0.5);
        if (cracks < 0.018) {
            return 0x005B86B0;
        }
        if (e > 0.6) {
            return 0x00F4F9FC;
        }
        return detail > 0.5 ? 0x00DDECF5 : e < 0.4 ? 0x00B9D6E8 : 0x00CBE1EE;
    }

    private static int volcanic(double e, double detail, long seed, double x, double y, double z) {
        double ridge = Math.abs(SkyNoise.fbm(seed + 33, x * 4.0, y * 4.0, z * 4.0, 4) - 0.5);
        if (ridge < 0.022) {
            // Lava: glows on its own.
            return ridge < 0.010 ? 0xFFFFB347 : 0xC8FF6A1A;
        }
        if (e > 0.62) {
            return 0x004A3F38;
        }
        return detail > 0.5 ? 0x002E2724 : 0x00383029;
    }

    /** The barren palette, darkest first: the ground's four tones and a floor and a rim either side of them. */
    private static final int[] BARREN = {0x00524F4B, 0x005E5B57, 0x006B6863, 0x007C7974, 0x008E8B85, 0x00A3A099,
        0x00B4B1AA};

    private static int barren(double e, double detail, double crater) {
        double tone = 0.55 * e + 0.45 * detail;
        int step = tone > 0.6 ? 5 : tone > 0.5 ? 4 : tone > 0.42 ? 3 : 2;
        if (crater > 0.0 && crater < 1.0) {
            // A crater is the ground it was dug in, a little darker on its floor and a little brighter on its rim,
            // not a stamped grey disc: its floor keeps the ground's own mottling, and its rim is broken where the
            // detail is low, so no two read the same.
            if (crater > 0.8) {
                step += detail > 0.42 ? 1 : 0;
            } else {
                step -= crater < 0.45 || detail < 0.5 ? 2 : 1;
            }
        } else if (crater >= 1.0 && detail > 0.55) {
            // Ejecta just outside the larger rims: brighter flecks, not a ring.
            step += 1;
        }
        return BARREN[Math.max(0, Math.min(BARREN.length - 1, step))];
    }

    private static int irradiated(double e, double detail, long seed, double x, double y, double z) {
        double spot = SkyNoise.fbm(seed + 41, x * 6.0, y * 6.0, z * 6.0, 3);
        if (spot > 0.72) {
            return 0x90B8FF5A;
        }
        if (e > 0.6) {
            return 0x005A6420;
        }
        return detail > 0.5 ? 0x009DAF3A : 0x007E8C2C;
    }

    private static int gasGiant(long seed, double x, double y, double z) {
        double turbulence = SkyNoise.fbm(seed + 51, x * 3.0, y * 3.0, z * 3.0, 4);
        // StrictMath, here and in the craters: two players on different platforms must paint the same map from the
        // same key, and Math's trigonometry may differ in its last bit between them.
        double band = StrictMath.sin((y + 0.18 * (turbulence - 0.5)) * 11.0);
        // One great storm, an oval in the southern bands.
        double sx = x - 0.62;
        double sy = (y + 0.32) * 2.2;
        double sz = z - 0.55;
        if (sx * sx + sy * sy + sz * sz < 0.035) {
            return 0x00C0603A;
        }
        if (band > 0.55) {
            return 0x00E9D6B5;
        }
        if (band > 0.1) {
            return turbulence > 0.5 ? 0x00D8B98A : 0x00CDAA78;
        }
        if (band > -0.45) {
            return 0x00B98A5A;
        }
        return 0x009E6E45;
    }

    private static int stellar(long seed, double x, double y, double z) {
        double cells = SkyNoise.fbm(seed + 61, x * 9.0, y * 9.0, z * 9.0, 3);
        return cells > 0.58 ? 0xFFFFF6DC : cells > 0.46 ? 0xFFFFE7A8 : 0xFFFFD27A;
    }

    /** A few dozen craters at seeded places on the sphere. */
    private static final class Craters {

        private static final int COUNT = 46;
        private final double[] cx = new double[COUNT];
        private final double[] cy = new double[COUNT];
        private final double[] cz = new double[COUNT];
        private final double[] size = new double[COUNT];

        Craters(long seed) {
            for (int i = 0; i < COUNT; i++) {
                long h = ContentRandom.mix(seed + 977L * (i + 1));
                double y = 2.0 * ContentRandom.unit(ContentRandom.mix(h + 1)) - 1.0;
                double angle = 2.0 * Math.PI * ContentRandom.unit(ContentRandom.mix(h + 2));
                double ring = Math.sqrt(Math.max(0.0, 1.0 - y * y));
                cx[i] = ring * StrictMath.cos(angle);
                cy[i] = y;
                cz[i] = ring * StrictMath.sin(angle);
                double r = ContentRandom.unit(ContentRandom.mix(h + 3));
                size[i] = 0.04 + 0.18 * r * r * r;
            }
        }

        /** How far out a large crater's ejecta reach, in crater radii. */
        private static final double EJECTA = 1.3;

        /**
         * 0 outside every crater; inside one, how far toward its rim (under 1), so a rim reads brighter than a floor;
         * from 1 to {@link #EJECTA} in the ejecta of a larger one. The crater a point is nearest the centre of
         * decides, so a small crater dug into a larger one's floor keeps its own rim.
         */
        double depth(double x, double y, double z) {
            double inside = 2.0;
            double ejecta = 0.0;
            for (int i = 0; i < COUNT; i++) {
                double dot = x * cx[i] + y * cy[i] + z * cz[i];
                double angle = StrictMath.acos(Math.max(-1.0, Math.min(1.0, dot)));
                double ratio = angle / size[i];
                if (ratio < 1.0) {
                    inside = Math.min(inside, Math.max(0.01, ratio));
                } else if (ratio < EJECTA && size[i] > 0.09) {
                    ejecta = Math.max(ejecta, ratio);
                }
            }
            return inside < 2.0 ? inside : ejecta;
        }
    }
}
