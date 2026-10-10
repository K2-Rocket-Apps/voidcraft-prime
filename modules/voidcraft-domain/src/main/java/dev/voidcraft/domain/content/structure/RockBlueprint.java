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
 * deepslate with patches of tuff.
 *
 * <p><b>Ore</b> (iron 1.4 percent, copper 0.8 percent) is chosen among the cells <i>buried</i> in the rock: a cell is
 * a candidate only when every cell within {@value #ORE_CLEARANCE} blocks of it in every direction (a 7 by 7 by 7
 * cube) is rock too, so the nearest open space is at least {@code ORE_CLEARANCE + 1} blocks away and a rock is never
 * mined for ore by breaking its skin or digging a few blocks in. Because only buried cells are candidates, ore
 * is less than 1.4 + 0.8 percent of a rock's blocks, and less in a small rock, which has few buried cells: measured
 * (six seeds), iron is about 0.16, 0.49 and 0.80 percent of the blocks at radius 12, 24 and 40 and copper about half
 * that.
 */
public final class RockBlueprint implements StructureBlueprint {

    /** How many blocks of rock, in every direction, must surround a cell for it to be a candidate for ore. */
    static final int ORE_CLEARANCE = 3;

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
    /** A cell this near the centre (scaled) is rock whatever the noise says; see {@link #buried}. */
    private final double sureRock;
    /** The farthest, in that scaled space, that a cell within the clearance can be from the cell being asked about. */
    private final double reachInScaledSpace;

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
        // The surface is at least radius * 0.72 - 0.6 (lump is at least 0 and the roughness at least -0.6).
        this.sureRock = this.radius * 0.72 - 0.6;
        this.reachInScaledSpace = ORE_CLEARANCE * Math.sqrt(1.0 / (ax * ax) + 1.0 / (ay * ay) + 1.0 / (az * az));
    }

    /**
     * @return whether the cell and every cell within {@link #ORE_CLEARANCE} blocks of it are inside the rock. Exact,
     *     and cheap where most of the work is: the surface is never nearer the centre (in the scaled space the
     *     ellipsoid lives in) than {@code 0.72 radius - 0.6}, so a cell nearer than that is rock without asking the
     *     noise, and a cell whose whole cube is nearer needs no loop at all.
     */
    private boolean buried(int dx, int dy, int dz) {
        if (scaledDistance(dx, dy, dz) <= sureRock - reachInScaledSpace) {
            return true;
        }
        for (int x = -ORE_CLEARANCE; x <= ORE_CLEARANCE; x++) {
            for (int y = -ORE_CLEARANCE; y <= ORE_CLEARANCE; y++) {
                for (int z = -ORE_CLEARANCE; z <= ORE_CLEARANCE; z++) {
                    int nx = dx + x;
                    int ny = dy + y;
                    int nz = dz + z;
                    if (bounds.contains(nx, ny, nz) && scaledDistance(nx, ny, nz) <= sureRock) {
                        continue;
                    }
                    if (depthOf(nx, ny, nz) < 0.0) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private double scaledDistance(int dx, int dy, int dz) {
        double ex = dx / ax;
        double ey = dy / ay;
        double ez = dz / az;
        return Math.sqrt(ex * ex + ey * ey + ez * ez);
    }

    /**
     * @return how far inside the surface the cell is, in blocks along the line to the centre, or -1 when the cell
     *     is not rock at all: outside the box, the ellipsoid or the lumpy surface
     */
    private double depthOf(int dx, int dy, int dz) {
        if (!bounds.contains(dx, dy, dz)) {
            return -1.0;
        }
        double ex = dx / ax;
        double ey = dy / ay;
        double ez = dz / az;
        double d2 = ex * ex + ey * ey + ez * ez;
        if (d2 > (double) radius * radius) {
            return -1.0;
        }
        double lump = (Noise.value(shapeSeed, dx / lumpScale, dy / lumpScale, dz / lumpScale) + 1.0) / 2.0;
        double rough = (Noise.cell(roughSeed, dx, dy, dz) - 0.5) * 1.2;
        double surface = Math.min((double) radius, radius * (0.72 + 0.28 * lump) + rough);
        double distance = Math.sqrt(d2);
        return distance > surface ? -1.0 : surface - distance;
    }

    @Override
    public BlockBox bounds() {
        return bounds;
    }

    @Override
    public Optional<SpaceMaterial> materialAt(int dx, int dy, int dz) {
        double depth = depthOf(dx, dy, dz);
        if (depth < 0.0) {
            return Optional.empty();
        }
        double roll = Noise.cell(oreSeed, dx, dy, dz);
        if (roll < IRON_CHANCE + COPPER_CHANCE && buried(dx, dy, dz)) {
            return StructureBlueprint.some(roll < IRON_CHANCE ? SpaceMaterial.ORE_IRON : SpaceMaterial.ORE_COPPER);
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
