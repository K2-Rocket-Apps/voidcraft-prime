package dev.voidcraft.domain.content.structure;

import dev.voidcraft.model.content.ContentRandom;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.SpaceMaterial;
import java.util.Optional;

/**
 * An asteroid: an irregular lump of dark rock with a little ore buried in it.
 *
 * <p>The shape is an ellipsoid whose three axes are 75 to 100 percent of the radius, pushed in and out by
 * smooth noise so that its surface is lumpy, with a little per-block roughness. The surface is never
 * farther than the radius, and the noise only ever pulls it in, which is what the bounds promise. The skin,
 * {@value #RIM_DEPTH} cells deep, is what a player sees, so it is mottled: pale stone with patches of tuff and of
 * dark deepslate, which is what gives a rock in the dark of space something to be seen by. Under it the body is
 * deepslate with patches of tuff, and ore (iron 1.4 percent, copper 0.8 percent of the blocks) only lies at least
 * {@value #ORE_MIN_DEPTH} cells under the surface, so a rock is never mined for ore by breaking its skin alone.
 */
public final class RockBlueprint implements StructureBlueprint {

    /** How deep under the surface ore may lie. */
    static final double ORE_MIN_DEPTH = 5.0;

    private static final double RIM_DEPTH = 3.0;
    private static final double IRON_CHANCE = 0.014;
    private static final double COPPER_CHANCE = 0.008;
    private static final double TUFF_THRESHOLD = 0.30;
    private static final double SKIN_TUFF = 0.35;
    private static final double SKIN_DARK = -0.35;

    private final int radius;
    private final double ax;
    private final double ay;
    private final double az;
    private final double lumpScale;
    private final double materialScale;
    private final long shapeSeed;
    private final long materialSeed;
    private final long roughSeed;
    private final long oreSeed;
    private final BlockBox bounds;

    /**
     * @param seed the object's seed
     * @param radius the radius, from one metre to {@link ContentType#MAX_RADIUS_METRES}
     * @throws IllegalArgumentException when the radius is out of range
     */
    public RockBlueprint(long seed, long radius) {
        if (radius < 1 || radius > ContentType.MAX_RADIUS_METRES) {
            throw new IllegalArgumentException("a rock's radius must be in [1, " + ContentType.MAX_RADIUS_METRES
                    + "], got " + radius);
        }
        this.radius = (int) radius;
        this.ax = 0.75 + 0.25 * ContentRandom.unit(ContentRandom.mix(seed ^ 0x1001L));
        this.ay = 0.75 + 0.25 * ContentRandom.unit(ContentRandom.mix(seed ^ 0x1002L));
        this.az = 0.75 + 0.25 * ContentRandom.unit(ContentRandom.mix(seed ^ 0x1003L));
        this.lumpScale = Math.max(3.0, radius / 4.0);
        this.materialScale = Math.max(4.0, radius / 2.5);
        this.shapeSeed = ContentRandom.mix(seed ^ 0x2001L);
        this.materialSeed = ContentRandom.mix(seed ^ 0x2002L);
        this.roughSeed = ContentRandom.mix(seed ^ 0x2003L);
        this.oreSeed = ContentRandom.mix(seed ^ 0x2004L);
        int ex = Math.min(this.radius, (int) Math.ceil(this.radius * ax));
        int ey = Math.min(this.radius, (int) Math.ceil(this.radius * ay));
        int ez = Math.min(this.radius, (int) Math.ceil(this.radius * az));
        this.bounds = new BlockBox(-ex, -ey, -ez, ex, ey, ez);
    }

    @Override
    public BlockBox bounds() {
        return bounds;
    }

    @Override
    public Optional<SpaceMaterial> materialAt(int dx, int dy, int dz) {
        if (!bounds.contains(dx, dy, dz)) {
            return Optional.empty();
        }
        double ex = dx / ax;
        double ey = dy / ay;
        double ez = dz / az;
        double d2 = ex * ex + ey * ey + ez * ez;
        if (d2 > (double) radius * radius) {
            return Optional.empty();
        }
        double lump = (Noise.value(shapeSeed, dx / lumpScale, dy / lumpScale, dz / lumpScale) + 1.0) / 2.0;
        double rough = (Noise.cell(roughSeed, dx, dy, dz) - 0.5) * 1.2;
        double surface = Math.min((double) radius, radius * (0.72 + 0.28 * lump) + rough);
        double distance = Math.sqrt(d2);
        if (distance > surface) {
            return Optional.empty();
        }
        double depth = surface - distance;
        if (depth >= ORE_MIN_DEPTH) {
            double roll = Noise.cell(oreSeed, dx, dy, dz);
            if (roll < IRON_CHANCE) {
                return StructureBlueprint.some(SpaceMaterial.ORE_IRON);
            }
            if (roll < IRON_CHANCE + COPPER_CHANCE) {
                return StructureBlueprint.some(SpaceMaterial.ORE_COPPER);
            }
        }
        double patch = Noise.value(materialSeed, dx / materialScale, dy / materialScale, dz / materialScale);
        if (depth < RIM_DEPTH) {
            if (patch > SKIN_TUFF) {
                return StructureBlueprint.some(SpaceMaterial.ROCK_TUFF);
            }
            return StructureBlueprint.some(patch < SKIN_DARK ? SpaceMaterial.ROCK_DEEP : SpaceMaterial.ROCK_STONE);
        }
        return StructureBlueprint.some(patch > TUFF_THRESHOLD ? SpaceMaterial.ROCK_TUFF : SpaceMaterial.ROCK_DEEP);
    }
}
