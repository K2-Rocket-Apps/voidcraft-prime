package dev.voidcraft.bootstrap.scenario.cosco;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The saucer's deck plan: a core, concentric ring corridors, radial avenues and rings of rooms between
 * them, the same on every deck so walls and stairwells stack.
 *
 * <p>Seen from above, a cell is placed by its distance {@code r} from the saucer's axis and its bearing.
 * Inside {@link #coreRadius()} is the core, where the stairwells and lift lobbies stand. Outside it the
 * saucer is cut into eight sectors of 45°, each centred on an <i>avenue</i> — a radial corridor four
 * wide running from the core to the rim — whose bearings are dead ahead, the quarters, and astern.
 * Radially, {@link #bands()} alternate: a ring corridor three wide, a ring of rooms opening inward on
 * it, a back wall, a ring of rooms opening outward onto the next ring corridor, and so on; the last
 * ring of rooms runs out to the hull and opens inward, so its rooms have the rim's windows.
 *
 * <p>Every wall here is one cell thick in the direction that matters — a ring wall is the set of
 * cells whose centres lie within a one-cell band of radius, a radial wall the cells within half a
 * cell of a ray — and a one-cell band is watertight to face-adjacent movement: two cells either side
 * of it differ in radius (or distance from the ray) by more than one, and face neighbours never do.
 *
 * <p>The sector boundaries (bearings 22.5° off each avenue) and one back wall part-way out are where
 * the saucer's pressure zones meet; the zone pass puts bulkheads there ({@link CoscoZones}).
 */
final class SaucerPlan {

    /** Sectors round the saucer. */
    static final int SECTORS = 8;
    /** Half a sector, in radians. */
    static final double HALF_SECTOR = Math.PI / SECTORS;
    /** Half an avenue's width. */
    static final double AVENUE_HALF = 2.0;
    /** Beyond an avenue's half-width, its side wall's outer edge. */
    static final double AVENUE_WALL = 3.0;
    /** A room slot's target width along its ring. */
    static final double ROOM_WIDTH = 12.0;

    /** What a ring band is. */
    enum BandType {
        CORRIDOR, WALL, ROOMS_IN, BACK_WALL, ROOMS_OUT, RIM_ROOMS;

        boolean rooms() {
            return this == ROOMS_IN || this == ROOMS_OUT || this == RIM_ROOMS;
        }
    }

    /**
     * One ring of the plan.
     *
     * @param index its place, from the core outward
     * @param type what it is
     * @param r0 its inner radius, inclusive
     * @param r1 its outer radius, exclusive
     * @param slots rooms per half-sector, for a ring of rooms
     */
    record Band(int index, BandType type, double r0, double r1, int slots) {

        double mid() {
            return (r0 + r1) / 2.0;
        }
    }

    /** What a cell of the saucer is. */
    enum Kind {
        CORE, CORRIDOR, AVENUE, WALL, DOORWAY, ROOM, OUTSIDE
    }

    /** Where a cell lies in the plan; reused to avoid allocating per cell. */
    static final class Where {
        Kind kind;
        double r;
        double bearing;
        int sector;
        int half;
        int band;
        int slot;
        double offAvenue;

        /** @return a key for the room slot this cell is in */
        long slotKey(int floor) {
            return SaucerPlan.slotKey(floor, band, sector, half, slot);
        }
    }

    static long slotKey(int floor, int band, int sector, int half, int slot) {
        return ((((long) floor * 64 + band) * SECTORS + sector) * 2 + half) * 64 + slot;
    }

    static long halfKey(int floor, int band, int sector, int half) {
        return ((long) floor * 64 + band) * SECTORS * 2 + sector * 2L + half;
    }

    private final CoscoShape.Saucer saucer;
    private final double coreRadius;
    private final List<Band> bands;
    private final double[] bandStarts;
    private final int zoneBackWall;
    /** Half-sectors merged into one room, by {@link #halfKey}: no radial walls between their slots. */
    private final Map<Long, Merge> merges = new HashMap<>();

    /**
     * A room made of whole half-sectors of one or two adjacent bands, on one or more decks.
     *
     * @param floors the decks, lowest first
     * @param firstBand the first band
     * @param lastBand the last band, equal to or one after the first
     * @param sector the sector
     * @param half the half
     */
    record Merge(List<Integer> floors, int firstBand, int lastBand, int sector, int half) {

        boolean multiDeck() {
            return floors.size() > 1;
        }

        int lowestFloor() {
            return floors.get(0);
        }
    }

    SaucerPlan(CoscoShape shape) {
        this.saucer = shape.saucer();
        double radius = saucer.radius();
        this.coreRadius = Math.max(16.0, Math.round(12.0 + 0.06 * radius));
        double interior = radius - 2.0;
        this.bands = layBands(coreRadius, interior);
        this.bandStarts = bands.stream().mapToDouble(Band::r0).toArray();
        int pairs = (int) bands.stream().filter(b -> b.type() == BandType.BACK_WALL).count();
        int chosen = -1;
        if (pairs >= 2) {
            int wanted = pairs / 2;
            int seen = 0;
            for (Band band : bands) {
                if (band.type() == BandType.BACK_WALL) {
                    if (seen == wanted - (pairs % 2 == 0 ? 1 : 0)) {
                        chosen = band.index();
                        break;
                    }
                    seen++;
                }
            }
        }
        this.zoneBackWall = chosen;
    }

    /**
     * Lays the rings out from the core to the rim: as many corridor-and-two-room-ring units as fit,
     * rooms nearest ten deep, and a last ring of rim rooms.
     */
    static List<Band> layBands(double core, double interior) {
        double available = interior - core;
        int bestPairs = -1;
        int bestDepth = 0;
        double bestRim = 0;
        double bestScore = Double.MAX_VALUE;
        for (int pairs = 0; pairs <= 12; pairs++) {
            for (int depth = 6; depth <= 12; depth++) {
                double rim = available - 4.0 - pairs * (6.0 + 2.0 * depth);
                double rimMax = pairs == 0 ? 40.0 : 16.0;
                if (rim < 6.0 || rim > rimMax) {
                    continue;
                }
                double score = Math.abs(depth - 10.5) + 0.5 * Math.abs(rim - 11.0) - 2.0 * pairs;
                if (score < bestScore) {
                    bestScore = score;
                    bestPairs = pairs;
                    bestDepth = depth;
                    bestRim = rim;
                }
            }
        }
        if (bestPairs < 0) {
            throw new IllegalStateException("the saucer is too small for a ring of rooms: " + available);
        }
        List<Band> bands = new ArrayList<>();
        double r = core;
        for (int pair = 0; pair < bestPairs; pair++) {
            r = add(bands, BandType.CORRIDOR, r, pair == 0 ? 4 : 3, 0);
            r = add(bands, BandType.WALL, r, 1, 0);
            r = add(bands, BandType.ROOMS_IN, r, bestDepth, 0);
            r = add(bands, BandType.BACK_WALL, r, 1, 0);
            r = add(bands, BandType.ROOMS_OUT, r, bestDepth, 0);
            r = add(bands, BandType.WALL, r, 1, 0);
        }
        r = add(bands, BandType.CORRIDOR, r, bestPairs == 0 ? 4 : 3, 0);
        r = add(bands, BandType.WALL, r, 1, 0);
        add(bands, BandType.RIM_ROOMS, r, bestRim + 1.0, 0);
        return Collections.unmodifiableList(bands);
    }

    private static double add(List<Band> bands, BandType type, double r0, double width, int slots) {
        double r1 = r0 + width;
        int n = slots;
        if (type.rooms()) {
            double arc = (r0 + r1) / 2.0 * HALF_SECTOR - AVENUE_WALL;
            n = Math.max(1, (int) Math.round(arc / ROOM_WIDTH));
        }
        bands.add(new Band(bands.size(), type, r0, r1, n));
        return r1;
    }

    CoscoShape.Saucer saucer() {
        return saucer;
    }

    double coreRadius() {
        return coreRadius;
    }

    List<Band> bands() {
        return bands;
    }

    /** @return the radius of the ring bulkhead between inner and outer zones, or NaN when there is none */
    double zoneRadius() {
        return zoneBackWall < 0 ? Double.NaN : bands.get(zoneBackWall).r0();
    }

    Band bandAt(double r) {
        int lo = 0;
        int hi = bandStarts.length - 1;
        if (r < bandStarts[0]) {
            return null;
        }
        while (lo < hi) {
            int mid = (lo + hi + 1) >>> 1;
            if (bandStarts[mid] <= r) {
                lo = mid;
            } else {
                hi = mid - 1;
            }
        }
        Band band = bands.get(lo);
        return r < band.r1() ? band : null;
    }

    void merge(Merge merge) {
        for (int floor : merge.floors()) {
            for (int band = merge.firstBand(); band <= merge.lastBand(); band++) {
                merges.put(halfKey(floor, band, merge.sector(), merge.half()), merge);
            }
        }
    }

    Merge mergeAt(int floor, int band, int sector, int half) {
        return merges.get(halfKey(floor, band, sector, half));
    }

    /**
     * A box holding every cell of a merged room, from its lowest floor to its highest deck's ceiling.
     *
     * @param merge the room
     * @return the box
     */
    dev.voidcraft.model.space.BlockRegion mergeBox(Merge merge) {
        double innerR = bands.get(merge.firstBand()).r0();
        double outerR = bands.get(merge.lastBand()).r1();
        double centre = avenueBearing(merge.sector());
        double from = merge.half() == 1 ? centre : centre - HALF_SECTOR;
        double to = merge.half() == 1 ? centre + HALF_SECTOR : centre;
        double minX = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double minZ = Double.MAX_VALUE;
        double maxZ = -Double.MAX_VALUE;
        for (int i = 0; i <= 8; i++) {
            double bearing = from + (to - from) * i / 8.0;
            for (double r : new double[] {innerR, outerR}) {
                double x = saucer.cx() + r * Math.sin(bearing);
                double z = saucer.cz() + r * Math.cos(bearing);
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minZ = Math.min(minZ, z);
                maxZ = Math.max(maxZ, z);
            }
        }
        int low = merge.floors().get(0);
        int high = merge.floors().get(merge.floors().size() - 1) + CoscoSpec.DECK_AIR;
        return dev.voidcraft.model.space.BlockRegion.between(
                new dev.voidcraft.model.space.BlockCell((int) Math.floor(minX) - 1, low, (int) Math.floor(minZ) - 1),
                new dev.voidcraft.model.space.BlockCell((int) Math.ceil(maxX) + 1, high, (int) Math.ceil(maxZ) + 1));
    }

    /** The bearing of a sector's avenue, in radians from dead ahead toward port. */
    static double avenueBearing(int sector) {
        return sector * 2.0 * HALF_SECTOR;
    }

    /**
     * The angle of a slot's centre from its sector's avenue, in radians, positive either side.
     *
     * @param band the band
     * @param slot the slot
     * @return the angle
     */
    double slotCentre(Band band, int slot) {
        double width = HALF_SECTOR / band.slots();
        double centre = (slot + 0.5) * width;
        if (slot == 0) {
            double clear = Math.asin(Math.min(1.0, (AVENUE_WALL + 1.5) / band.r0()));
            centre = Math.max(centre, (clear + width) / 2.0);
        }
        return centre;
    }

    /**
     * Places a cell in the plan.
     *
     * @param x cell x
     * @param y cell y
     * @param z cell z
     * @param into where to write the answer
     */
    void locate(int x, int y, int z, Where into) {
        double dx = x + 0.5 - saucer.cx();
        double dz = z + 0.5 - saucer.cz();
        double r = Math.sqrt(dx * dx + dz * dz);
        into.r = r;
        if (r < coreRadius) {
            into.kind = Kind.CORE;
            return;
        }
        double theta = Math.atan2(dx, dz);
        if (theta < 0) {
            theta += 2.0 * Math.PI;
        }
        into.bearing = theta;
        int sector = (int) Math.round(theta / (2.0 * HALF_SECTOR)) % SECTORS;
        double phi = theta - avenueBearing(sector);
        if (phi > Math.PI) {
            phi -= 2.0 * Math.PI;
        }
        into.sector = sector;
        into.half = phi >= 0 ? 1 : 0;
        double s = r * Math.sin(phi);
        into.offAvenue = s;
        Band band = bandAt(r);
        if (band == null) {
            into.kind = Kind.OUTSIDE;
            return;
        }
        into.band = band.index();
        if (Math.abs(s) < AVENUE_HALF) {
            into.kind = Kind.AVENUE;
            return;
        }
        int floor = CoscoSpec.floorOf(y);
        int level = CoscoSpec.levelOf(y);
        switch (band.type()) {
            case CORRIDOR -> into.kind = Kind.CORRIDOR;
            case WALL -> {
                into.kind = Kind.WALL;
                Band served = servedBy(band);
                if (served != null && level >= 1 && level <= 3 && Math.abs(s) >= AVENUE_WALL) {
                    double abs = Math.abs(phi);
                    int slot = slotOf(served, abs);
                    Merge merge = mergeAt(floor, served.index(), sector, into.half);
                    boolean doorless = merge != null && merge.multiDeck() && floor != merge.lowestFloor();
                    double door = slotCentre(served, slot);
                    if (!doorless && Math.abs(r * Math.sin(abs - door)) < 1.0) {
                        into.kind = Kind.DOORWAY;
                        into.band = served.index();
                        into.slot = slot;
                    }
                }
            }
            case BACK_WALL -> {
                Merge merge = mergeAt(floor, band.index() - 1, sector, into.half);
                boolean open = merge != null && merge.firstBand() <= band.index() - 1
                        && merge.lastBand() >= band.index() + 1;
                into.kind = open && Math.abs(s) >= AVENUE_WALL ? Kind.ROOM : Kind.WALL;
                if (open) {
                    into.band = band.index() - 1;
                    into.slot = 0;
                }
            }
            default -> {
                if (Math.abs(s) < AVENUE_WALL) {
                    into.kind = Kind.WALL;
                    return;
                }
                double abs = Math.abs(phi);
                int slot = slotOf(band, abs);
                into.slot = slot;
                Merge merge = mergeAt(floor, band.index(), sector, into.half);
                if (merge == null) {
                    double width = HALF_SECTOR / band.slots();
                    for (int wall = 1; wall < band.slots(); wall++) {
                        if (Math.abs(r * Math.sin(abs - wall * width)) < 0.5) {
                            into.kind = Kind.WALL;
                            return;
                        }
                    }
                } else {
                    into.slot = 0;
                }
                into.kind = Kind.ROOM;
            }
        }
    }

    static int slotOf(Band band, double absPhi) {
        return Math.min(band.slots() - 1, (int) (absPhi / (HALF_SECTOR / band.slots())));
    }

    /** The ring of rooms a ring wall is the door-side wall of, or null. */
    Band servedBy(Band wall) {
        int i = wall.index();
        if (i + 1 < bands.size() && (bands.get(i + 1).type() == BandType.ROOMS_IN
                || bands.get(i + 1).type() == BandType.RIM_ROOMS) && i > 0
                && bands.get(i - 1).type() == BandType.CORRIDOR) {
            return bands.get(i + 1);
        }
        if (i > 0 && bands.get(i - 1).type() == BandType.ROOMS_OUT && i + 1 < bands.size()
                && bands.get(i + 1).type() == BandType.CORRIDOR) {
            return bands.get(i - 1);
        }
        return null;
    }

    /** The door-side wall of a ring of rooms. */
    Band doorWallOf(Band rooms) {
        int i = rooms.index();
        return rooms.type() == BandType.ROOMS_OUT ? bands.get(i + 1) : bands.get(i - 1);
    }

    /** The zone of a saucer cell outside the core: its sector, inner or outer. */
    int sectorZone(double r, int sector) {
        boolean outer = zoneBackWall >= 0 && r >= bands.get(zoneBackWall).r0();
        return (outer ? CoscoZones.SAUCER_OUTER : CoscoZones.SAUCER_INNER) + sector;
    }

    /**
     * A cell's hull coordinates from a bearing and radius, at a height.
     *
     * @param bearing radians from dead ahead toward port
     * @param r radius
     * @return {x, z}
     */
    int[] cellAt(double bearing, double r) {
        double x = saucer.cx() + r * Math.sin(bearing);
        double z = saucer.cz() + r * Math.cos(bearing);
        return new int[] {(int) Math.floor(x), (int) Math.floor(z)};
    }
}
