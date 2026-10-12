package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockRegion;
import java.util.List;

/**
 * Which pressure zone every interior cell of the Cosco belongs to.
 *
 * <p>A zone is a number, and a bulkhead goes wherever two zones meet: the generator makes a cell
 * bulkhead plating when any face neighbour is interior and in a <em>lower</em>-numbered zone. That
 * rule is watertight for any zone function — an air cell of zone {@code A} beside a cell of zone
 * {@code B ≠ A} would be the bulkhead itself if {@code A > B}, and would face a bulkhead if {@code A <
 * B} — so sealing never depends on the plan's walls lining up. Where a corridor crosses the line on
 * both sides the cell becomes a door instead ({@link CoscoLayout#passage}).
 *
 * <p>The numbering puts every bulkhead on a predictable side: the saucer's core is lowest, then the
 * inner and outer rings of sectors, the secondary hull's zones stern to bow, each nacelle's zones, and
 * the neck last, so the neck's stair tower is bulkheaded by its own walls.
 */
final class CoscoZones {

    static final int CORE = 1;
    static final int SAUCER_INNER = 2;
    static final int SAUCER_OUTER = 10;
    static final int SECONDARY = 20;
    static final int NACELLE_PORT = 40;
    static final int NACELLE_STARBOARD = 45;
    static final int NECK = 60;

    private final CoscoShape shape;
    private final SaucerPlan saucer;
    private final SecondaryPlan secondary;
    private final NacellePlan portNacelle;
    private final NacellePlan starboardNacelle;
    private final List<BlockRegion> neckColumns;
    private final int neckLow;
    private final int neckHigh;

    /**
     * The zone function.
     *
     * @param shape the silhouette
     * @param saucer the saucer's plan
     * @param secondary the secondary hull's plan
     * @param portNacelle the port nacelle's plan
     * @param starboardNacelle the starboard nacelle's plan
     * @param neckColumns boxes that are the neck's zone whatever part they cross: its stair tower and the
     *     rooms only the tower opens into
     * @param neckLow the neck zone's lowest floor: below it, the neck belongs to the secondary hull
     * @param neckHigh the floor where the saucer's zones begin: at and above it, the neck is the saucer's
     */
    CoscoZones(CoscoShape shape, SaucerPlan saucer, SecondaryPlan secondary, NacellePlan portNacelle,
            NacellePlan starboardNacelle, List<BlockRegion> neckColumns, int neckLow, int neckHigh) {
        this.shape = shape;
        this.saucer = saucer;
        this.secondary = secondary;
        this.portNacelle = portNacelle;
        this.starboardNacelle = starboardNacelle;
        this.neckColumns = List.copyOf(neckColumns);
        this.neckLow = neckLow;
        this.neckHigh = neckHigh;
    }

    private int[] frameLow;
    private int[] frameHigh;
    private boolean[] frameServes;

    /**
     * Gives each secondary hull frame the decks its own stairs reach. A short hull has decks at the ends of a frame
     * that none of its stairs climb to, and a frame whose hall fills it; those decks belong to the nearest frame
     * whose stairs do reach them, so that a pressure zone is one body of air a walker can cross.
     *
     * @param low each frame's lowest deck floor
     * @param high each frame's highest deck floor
     * @param serves whether the frame has a stair, and so takes decks other frames cannot reach
     */
    void setFrameDecks(int[] low, int[] high, boolean[] serves) {
        this.frameLow = low.clone();
        this.frameHigh = high.clone();
        this.frameServes = serves.clone();
    }

    /**
     * Gives a frame whose stair has gone, and every deck it has, to the nearest frames whose stairs reach them.
     *
     * @param frame the frame
     */
    void absorbFrame(int frame) {
        if (frameLow == null) {
            return;
        }
        frameLow[frame] = Integer.MAX_VALUE;
        frameHigh[frame] = Integer.MIN_VALUE;
        frameServes[frame] = false;
    }

    private int frameAt(int frame, int floor) {
        if (frameLow == null || floor >= frameLow[frame] && floor <= frameHigh[frame]) {
            return frame;
        }
        for (int d = 1; d < frameLow.length; d++) {
            for (int g : new int[] {frame - d, frame + d}) {
                if (g >= 0 && g < frameLow.length && frameServes[g] && floor >= frameLow[g]
                        && floor <= frameHigh[g]) {
                    return g;
                }
            }
        }
        return frame;
    }

    int neckLow() {
        return neckLow;
    }

    int neckHigh() {
        return neckHigh;
    }

    /**
     * The zone of a hull cell, whatever it is; callers ask only about interior cells.
     *
     * @param x cell x
     * @param y cell y
     * @param z cell z
     * @return the zone, or 0 outside the hull
     */
    int zoneOf(int x, int y, int z) {
        CoscoShape.Region region = shape.planRegionOf(x, y, z);
        if (region == null) {
            return 0;
        }
        for (BlockRegion column : neckColumns) {
            if (x >= column.min().x() && x <= column.max().x() && y >= column.min().y() && y <= column.max().y()
                    && z >= column.min().z() && z <= column.max().z()) {
                return NECK;
            }
        }
        // The neck's zone meets the hulls it joins on deck floors, not on their curved skins, so no deck
        // loses its head room to a bulkhead lying along a hull surface: a deck's cells are the neck's
        // wherever the neck holds that deck's first level.
        int floor = CoscoSpec.floorOf(y);
        if (floor >= neckLow && floor < neckHigh && shape.neck().contains(x, floor + 1, z)) {
            return NECK;
        }
        return switch (region) {
            case BRIDGE -> CORE;
            case SAUCER -> saucerZone(x, z);
            // A short hull's top deck lies under the neck's first floor where the hull rises toward the neck, and
            // the stairs of its frames stop below it: that deck is the neck's, which the tower and the lifts reach.
            case SECONDARY -> shape.tuning().compactPlan() && floor >= neckLow ? NECK
                    : SECONDARY + frameAt(secondary.zoneAt(z), floor);
            case NACELLE_PORT -> NACELLE_PORT + portNacelle.zoneAt(z);
            case NACELLE_STARBOARD -> NACELLE_STARBOARD + starboardNacelle.zoneAt(z);
            case PYLON_PORT -> NACELLE_PORT + portNacelle.pylonZone();
            case PYLON_STARBOARD -> NACELLE_STARBOARD + starboardNacelle.pylonZone();
            case NECK -> floor >= neckHigh ? saucerZone(x, z)
                    : floor < neckLow ? SECONDARY + frameAt(secondary.zoneAt(z), floor) : NECK;
        };
    }

    private int saucerZone(int x, int z) {
        double dx = x + 0.5 - shape.saucer().cx();
        double dz = z + 0.5 - shape.saucer().cz();
        double r = Math.sqrt(dx * dx + dz * dz);
        if (r < saucer.coreRadius()) {
            return CORE;
        }
        double theta = Math.atan2(dx, dz);
        if (theta < 0) {
            theta += 2.0 * Math.PI;
        }
        int sector = (int) Math.round(theta / (2.0 * SaucerPlan.HALF_SECTOR)) % SaucerPlan.SECTORS;
        return saucer.sectorZone(r, sector);
    }

    /**
     * A zone's name, for the deck table and the zone test's messages.
     *
     * @param zone a zone
     * @return its name
     */
    static String nameOf(int zone) {
        String[] sectors = {"fore", "fore-port", "port", "aft-port", "aft", "aft-starboard", "starboard",
            "fore-starboard"};
        if (zone == CORE) {
            return "saucer core and bridge";
        }
        if (zone >= SAUCER_INNER && zone < SAUCER_INNER + SaucerPlan.SECTORS) {
            return "saucer inner " + sectors[zone - SAUCER_INNER];
        }
        if (zone >= SAUCER_OUTER && zone < SAUCER_OUTER + SaucerPlan.SECTORS) {
            return "saucer outer " + sectors[zone - SAUCER_OUTER];
        }
        if (zone >= SECONDARY && zone < NACELLE_PORT) {
            return "secondary hull frame " + (zone - SECONDARY + 1);
        }
        if (zone >= NACELLE_PORT && zone < NACELLE_STARBOARD) {
            return "port nacelle " + NacellePlan.ZONE_NAMES[zone - NACELLE_PORT];
        }
        if (zone >= NACELLE_STARBOARD && zone < NECK) {
            return "starboard nacelle " + NacellePlan.ZONE_NAMES[zone - NACELLE_STARBOARD];
        }
        if (zone == NECK) {
            return "neck";
        }
        return "zone " + zone;
    }
}
