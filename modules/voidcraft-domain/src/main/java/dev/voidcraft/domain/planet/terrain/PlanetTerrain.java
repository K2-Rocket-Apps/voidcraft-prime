package dev.voidcraft.domain.planet.terrain;

import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetAddress;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetProfile;
import dev.voidcraft.model.planet.SurfaceSource;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * ADR-0176 D4: the surface of one body, column by column. Pure over (profile, height field, x, z): the same column
 * is the same on every server, every run.
 *
 * <p>World (x, z) maps to a chart through the generated world's layout: the binding's own geometry with the home
 * (+Y) chart at the origin. Real height is the height field's bicubic sample; procedural detail is added on top
 * ({@link Detail}), bounded so it never moves a landmark.
 */
public final class PlanetTerrain implements SurfaceSource {

    private final PlanetProfile profile;
    private final HeightField field;
    private final PlanetBinding layout;
    private final Detail detail;
    private final String description;

    public PlanetTerrain(PlanetProfile profile, HeightField field) {
        this(profile, field, "procedural only");
    }

    public PlanetTerrain(PlanetProfile profile, HeightField field, String description) {
        this.profile = Objects.requireNonNull(profile, "profile");
        this.field = Objects.requireNonNull(field, "field");
        this.description = Objects.requireNonNull(description, "description");
        this.layout = layoutOf(profile);
        this.detail = Detail.of(profile);
    }

    /** @return the binding geometry a generated world of this profile uses: home chart at (0, 0), revision 1 */
    public static PlanetBinding layoutOf(PlanetProfile profile) {
        return new PlanetBinding(profile.body(), 1, profile.surface(), profile.radiusBlocks(),
                profile.atmosphereMetres(), 0, 0);
    }

    public PlanetProfile profile() {
        return profile;
    }

    public PlanetBinding layout() {
        return layout;
    }

    @Override
    public String describe() {
        return description;
    }

    @Override
    public Optional<Column> column(int x, int z) {
        Optional<PlanetAddress> address = layout.addressAt(profile.surface(), new WorldPoint(x + 0.5, 0, z + 0.5));
        if (address.isEmpty()) {
            return Optional.empty();
        }
        PlanetAddress a = address.orElseThrow();
        double r = layout.radiusMetres();
        double s = a.u() / r;
        double t = a.v() / r;
        double metres = field.heightAt(a.face(), s, t);
        int material = field.materialAt(a.face(), s, t);
        double y = profile.surfaceY(metres) + detail.offset(x, z, material);
        int top = (int) Math.floor(y);
        top = Math.max(profile.minY() + 2, Math.min(profile.maxY() - 2, top));
        return Optional.of(new Column(a.face(), s, t, top, material, metres));
    }

    /**
     * Procedural detail: fractal value noise and small simple craters. Craters follow the power-law size
     * distribution of real crater counts (many small, few large), with the depth-to-diameter ratio of fresh simple
     * craters (about 0.2) and a rim of about 4% of the diameter. Luna keeps more fresh craters than dusty Mars.
     */
    static final class Detail {
        private static final int CELL = 96;
        private final long seed;
        private final double craterChance;
        private final double craterSharpness;
        private final double roughness;

        private Detail(long seed, double craterChance, double craterSharpness, double roughness) {
            this.seed = seed;
            this.craterChance = craterChance;
            this.craterSharpness = craterSharpness;
            this.roughness = roughness;
        }

        static Detail of(PlanetProfile profile) {
            return switch (profile.id()) {
                case "luna" -> new Detail(profile.detailSeed(), 0.55, 1.0, 1.0);
                case "mars" -> new Detail(profile.detailSeed(), 0.22, 0.6, 1.4);
                default -> new Detail(profile.detailSeed(), 0.3, 0.8, 1.0);
            };
        }

        double offset(int x, int z, int material) {
            double h = roughness * (fbm(x, z) - 0.5) * 5.0;
            if (material == 3) {
                h *= 0.4; // cliffs keep the data's shape
            }
            return h + craters(x, z);
        }

        private double fbm(int x, int z) {
            double sum = 0;
            double amp = 0.5;
            double norm = 0;
            for (int wave = 64; wave >= 8; wave /= 2) {
                sum += amp * valueNoise(x / (double) wave, z / (double) wave, wave);
                norm += amp;
                amp *= 0.5;
            }
            return sum / norm;
        }

        private double valueNoise(double x, double z, int salt) {
            long x0 = (long) Math.floor(x);
            long z0 = (long) Math.floor(z);
            double fx = smooth(x - x0);
            double fz = smooth(z - z0);
            double a = unit(hash(x0, z0, salt));
            double b = unit(hash(x0 + 1, z0, salt));
            double c = unit(hash(x0, z0 + 1, salt));
            double d = unit(hash(x0 + 1, z0 + 1, salt));
            return (a + (b - a) * fx) + ((c + (d - c) * fx) - (a + (b - a) * fx)) * fz;
        }

        private double craters(int x, int z) {
            int cx = Math.floorDiv(x, CELL);
            int cz = Math.floorDiv(z, CELL);
            double total = 0;
            for (int i = -1; i <= 1; i++) {
                for (int j = -1; j <= 1; j++) {
                    long h = hash(cx + i, cz + j, 7919);
                    if (unit(h) >= craterChance) {
                        continue;
                    }
                    double ox = (cx + i) * CELL + unit(h * 31 + 1) * CELL;
                    double oz = (cz + j) * CELL + unit(h * 31 + 2) * CELL;
                    // Power law: P(r > R) ~ R^-2, clamped to 3..40 blocks.
                    double radius = Math.min(40, 3 / Math.sqrt(Math.max(1e-3, unit(h * 31 + 3))));
                    double d = Math.hypot(x + 0.5 - ox, z + 0.5 - oz) / radius;
                    double depth = 0.4 * radius * craterSharpness;
                    double rim = 0.08 * radius * craterSharpness;
                    if (d < 1) {
                        total += rim - (depth + rim) * (1 - d * d);
                    } else if (d < 1.6) {
                        double k = (1.6 - d) / 0.6;
                        total += rim * k * k;
                    }
                }
            }
            return total;
        }

        private long hash(long a, long b, long salt) {
            long h = seed ^ (a * 0x9E3779B97F4A7C15L) ^ (b * 0xC2B2AE3D27D4EB4FL) ^ (salt * 0x165667B19E3779F9L);
            h ^= h >>> 33;
            h *= 0xFF51AFD7ED558CCDL;
            h ^= h >>> 33;
            h *= 0xC4CEB9FE1A85EC53L;
            return h ^ (h >>> 33);
        }

        private static double unit(long h) {
            return (h >>> 11) * 0x1.0p-53;
        }

        private static double smooth(double f) {
            return f * f * (3 - 2 * f);
        }
    }
}
