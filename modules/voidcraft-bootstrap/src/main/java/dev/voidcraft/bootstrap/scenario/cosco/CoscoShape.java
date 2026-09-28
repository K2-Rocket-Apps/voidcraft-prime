package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;

/**
 * The USS Cosco's silhouette as solids that answer "is this cell inside the hull" in constant time.
 *
 * <p>The hull is never stored. Every part is an analytic solid — a lens for the saucer, a capsule
 * for each nacelle, a tapered ellipsoid for the secondary hull, swept slabs for the neck and pylons —
 * and a cell is hull if any part contains it. That is what lets a generator stream a hull of a
 * million blocks one 16-cube at a time ({@link dev.voidcraft.bootstrap.scenario.HullSource}): each
 * section asks only the parts whose boxes it touches.
 *
 * <p>Everything scales from one number, the overall length {@link #length()}, so the same silhouette
 * is built at whatever size the scale probe measured to be stable (ADR-0069).
 *
 * <p><b>Frame.</b> Hull-relative cells: {@code +Z} is the bow, {@code +X} is port (ADR-0062),
 * {@code +Y} is up. The origin is on the keel under the secondary hull, one cell below its lowest
 * block, so {@code y = 0} is the plate layer the ship is assembled from and the keel rests on it.
 */
public final class CoscoShape {

    /** One solid part of the hull. */
    public interface Part {

        /** @return a box every cell of the part lies inside */
        BlockRegion box();

        /**
         * Whether a cell's centre is inside the part.
         *
         * @param x cell x
         * @param y cell y
         * @param z cell z
         * @return true when inside
         */
        boolean contains(int x, int y, int z);
    }

    private final int length;
    private final Saucer saucer;
    private final Dome bridgeDome;
    private final Ellipsoid secondary;
    private final Neck neck;
    private final Pylon portPylon;
    private final Pylon starboardPylon;
    private final Capsule portNacelle;
    private final Capsule starboardNacelle;
    private final List<Part> parts;
    private final BlockRegion bounds;

    /**
     * The silhouette at an overall length.
     *
     * @param length bow to stern in blocks; at least 120
     */
    public CoscoShape(int length) {
        if (length < 120) {
            throw new IllegalArgumentException("the Cosco is at least 120 blocks long, not " + length);
        }
        this.length = length;
        double l = length;
        // Stations along the keel are laid out stern-first (stern = 0, bow = l) and then shifted so
        // the origin sits on the keel under the secondary hull's centre, where the plate is.
        double secondaryAft = 0.06 * l;
        double secondaryFore = 0.60 * l;
        double originZ = (secondaryAft + secondaryFore) / 2.0;
        double secondaryRy = 0.062 * l;
        double secondaryRx = 0.054 * l;
        double secondaryCy = 1.0 + secondaryRy;
        secondary = new Ellipsoid(0.0, secondaryCy, 0.0, secondaryRx, secondaryRy,
                (secondaryFore - secondaryAft) / 2.0, 0.42);
        // The saucer's aft edge overhangs the secondary hull's forward sixth, as a Constitution's does.
        double saucerRadius = 0.25 * l;
        double saucerCz = l - saucerRadius - originZ;
        double saucerCy = secondaryCy + 0.165 * l;
        saucer = new Saucer(0.0, saucerCy, saucerCz, saucerRadius, 0.004 * l + 2.0, 0.030 * l, 0.024 * l);
        bridgeDome = new Dome(0.0, saucer.topAt(0.0), saucerCz, 0.032 * l, 0.018 * l);
        // The neck rises from the secondary hull's forward back and leans forward into the saucer's
        // underside behind its centre: short, thick, and swept, never a strut.
        double neckBottomZ = 0.515 * l - originZ;
        double neckTopZ = saucerCz - 0.46 * saucerRadius;
        neck = new Neck(saucer.bottomAt(0.46 * saucerRadius) + 3.0, secondaryCy + 0.5 * secondaryRy,
                neckTopZ, neckBottomZ, 0.022 * l, 0.030 * l, 0.12 * l, 0.16 * l);
        // Nacelles ride just above the saucer's rim, well outboard, from the stern to beside the
        // saucer's aft edge.
        double nacelleRadius = 0.029 * l;
        double nacelleX = 0.17 * l;
        double nacelleY = saucerCy + 0.022 * l;
        double nacelleRearZ = 0.0 - originZ;
        double nacelleFrontZ = 0.47 * l - originZ;
        portNacelle = new Capsule(nacelleX, nacelleY, nacelleRearZ, nacelleFrontZ, nacelleRadius);
        starboardNacelle = new Capsule(-nacelleX, nacelleY, nacelleRearZ, nacelleFrontZ, nacelleRadius);
        // Pylons leave the secondary hull's aft back and sweep up, out and aft to the nacelles.
        double pylonRootZ = 0.24 * l - originZ;
        double pylonSweep = 0.07 * l;
        portPylon = new Pylon(secondaryRx * 0.45, secondaryCy + 0.6 * secondaryRy, nacelleX,
                nacelleY - 0.4 * nacelleRadius, pylonRootZ, pylonSweep, 0.012 * l + 2.0, 0.07 * l);
        starboardPylon = new Pylon(-secondaryRx * 0.45, secondaryCy + 0.6 * secondaryRy, -nacelleX,
                nacelleY - 0.4 * nacelleRadius, pylonRootZ, pylonSweep, 0.012 * l + 2.0, 0.07 * l);
        parts = List.of(saucer, bridgeDome, secondary, neck, portPylon, starboardPylon, portNacelle,
                starboardNacelle);
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (Part part : parts) {
            minX = Math.min(minX, part.box().min().x());
            minY = Math.min(minY, part.box().min().y());
            minZ = Math.min(minZ, part.box().min().z());
            maxX = Math.max(maxX, part.box().max().x());
            maxY = Math.max(maxY, part.box().max().y());
            maxZ = Math.max(maxZ, part.box().max().z());
        }
        bounds = BlockRegion.between(new BlockCell(minX, Math.max(1, minY), minZ), new BlockCell(maxX, maxY, maxZ));
    }

    /** @return the overall length this shape was built at */
    public int length() {
        return length;
    }

    /** @return every part, in the order they are asked */
    public List<Part> parts() {
        return parts;
    }

    /** @return a box holding every cell of the hull */
    public BlockRegion bounds() {
        return bounds;
    }

    /** @return the saucer */
    public Saucer saucer() {
        return saucer;
    }

    /** @return the bridge dome on the saucer's crown */
    public Dome bridgeDome() {
        return bridgeDome;
    }

    /** @return the secondary (engineering) hull */
    public Ellipsoid secondary() {
        return secondary;
    }

    /** @return the neck joining the saucer to the secondary hull */
    public Neck neck() {
        return neck;
    }

    /** @return the port (+X) nacelle */
    public Capsule portNacelle() {
        return portNacelle;
    }

    /** @return the starboard (-X) nacelle */
    public Capsule starboardNacelle() {
        return starboardNacelle;
    }

    /** @return the port pylon */
    public Pylon portPylon() {
        return portPylon;
    }

    /** @return the starboard pylon */
    public Pylon starboardPylon() {
        return starboardPylon;
    }

    /**
     * Whether a cell is hull.
     *
     * @param x cell x
     * @param y cell y
     * @param z cell z
     * @return true when some part contains it
     */
    public boolean inside(int x, int y, int z) {
        if (y < 1) {
            return false;
        }
        for (Part part : parts) {
            if (part.contains(x, y, z)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The parts whose boxes meet a region, so a section asks only those.
     *
     * @param region the region
     * @return the parts that might contain a cell of it
     */
    public List<Part> partsMeeting(BlockRegion region) {
        return parts.stream().filter(part -> overlaps(part.box(), region)).toList();
    }

    static boolean overlaps(BlockRegion a, BlockRegion b) {
        return a.min().x() <= b.max().x() && a.max().x() >= b.min().x()
                && a.min().y() <= b.max().y() && a.max().y() >= b.min().y()
                && a.min().z() <= b.max().z() && a.max().z() >= b.min().z();
    }

    static BlockRegion box(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        return BlockRegion.between(
                new BlockCell((int) Math.floor(minX) - 1, (int) Math.floor(minY) - 1, (int) Math.floor(minZ) - 1),
                new BlockCell((int) Math.ceil(maxX) + 1, (int) Math.ceil(maxY) + 1, (int) Math.ceil(maxZ) + 1));
    }

    /**
     * The primary hull: a lens whose upper and lower faces are paraboloids meeting at a rim.
     *
     * @param cx centre x
     * @param cy height of the rim's mid-plane
     * @param cz centre z
     * @param radius the rim radius
     * @param rimHalf half the rim's thickness
     * @param crownRise how far the upper face rises above the rim at the centre
     * @param keelDrop how far the lower face falls below the rim at the centre
     */
    public record Saucer(double cx, double cy, double cz, double radius, double rimHalf, double crownRise,
            double keelDrop) implements Part {

        /** @return the height of the upper face at a radial distance */
        public double topAt(double r) {
            double f = Math.max(0.0, 1.0 - (r * r) / (radius * radius));
            return cy + rimHalf + crownRise * f;
        }

        /** @return the height of the lower face at a radial distance */
        public double bottomAt(double r) {
            double f = Math.max(0.0, 1.0 - (r * r) / (radius * radius));
            return cy - rimHalf - keelDrop * f;
        }

        @Override
        public BlockRegion box() {
            return CoscoShape.box(cx - radius, cy - rimHalf - keelDrop, cz - radius, cx + radius,
                    cy + rimHalf + crownRise, cz + radius);
        }

        @Override
        public boolean contains(int x, int y, int z) {
            double dx = x + 0.5 - cx;
            double dz = z + 0.5 - cz;
            double r = Math.sqrt(dx * dx + dz * dz);
            if (r > radius) {
                return false;
            }
            double py = y + 0.5;
            return py <= topAt(r) && py >= bottomAt(r);
        }
    }

    /**
     * A dome: the upper half of an ellipsoid of revolution sitting on a plane.
     *
     * @param cx centre x
     * @param baseY the plane it sits on
     * @param cz centre z
     * @param radius its radius on the plane
     * @param rise its height above the plane
     */
    public record Dome(double cx, double baseY, double cz, double radius, double rise) implements Part {

        @Override
        public BlockRegion box() {
            return CoscoShape.box(cx - radius, baseY - 2.0, cz - radius, cx + radius, baseY + rise, cz + radius);
        }

        @Override
        public boolean contains(int x, int y, int z) {
            double dx = (x + 0.5 - cx) / radius;
            double dz = (z + 0.5 - cz) / radius;
            double dy = (y + 0.5 - baseY) / rise;
            return dy >= -2.0 / rise && dx * dx + dz * dz + Math.max(0.0, dy) * Math.max(0.0, dy) <= 1.0;
        }
    }

    /**
     * The secondary hull: an ellipsoid stretched along the keel whose forward half is fuller than its
     * aft half, so it reads as a hull with a bow and a stern rather than an egg.
     *
     * @param cx centre x
     * @param cy centre y
     * @param cz centre z
     * @param rx half-beam
     * @param ry half-depth
     * @param rz half-length
     * @param sternTaper how much of the half-beam and half-depth the stern keeps, 0..1
     */
    public record Ellipsoid(double cx, double cy, double cz, double rx, double ry, double rz, double sternTaper)
            implements Part {

        @Override
        public BlockRegion box() {
            return CoscoShape.box(cx - rx, cy - ry, cz - rz, cx + rx, cy + ry, cz + rz);
        }

        @Override
        public boolean contains(int x, int y, int z) {
            double pz = (z + 0.5 - cz) / rz;
            if (pz < -1.0 || pz > 1.0) {
                return false;
            }
            // Behind the midpoint the cross-section narrows toward sternTaper of full size; ahead of it
            // the section follows the ellipse, so the bow is round and the stern is a squared-off taper.
            double scale = pz >= 0.0 ? Math.sqrt(1.0 - pz * pz)
                    : sternTaper + (1.0 - sternTaper) * Math.sqrt(Math.max(0.0, 1.0 - pz * pz * pz * pz));
            if (scale <= 0.0) {
                return false;
            }
            double px = (x + 0.5 - cx) / (rx * scale);
            double py = (y + 0.5 - cy) / (ry * scale);
            return px * px + py * py <= 1.0;
        }
    }

    /**
     * The neck: a slab swept down and aft from the saucer's underside to the secondary hull's back,
     * narrowing as it descends.
     *
     * @param topY where it leaves the saucer
     * @param bottomY where it meets the secondary hull
     * @param topZ its centre-line z at the top
     * @param bottomZ its centre-line z at the bottom
     * @param topHalfWidth half its width at the top
     * @param bottomHalfWidth half its width at the bottom
     * @param topChord its fore-and-aft depth at the top
     * @param bottomChord its fore-and-aft depth at the bottom
     */
    public record Neck(double topY, double bottomY, double topZ, double bottomZ, double topHalfWidth,
            double bottomHalfWidth, double topChord, double bottomChord) implements Part {

        @Override
        public BlockRegion box() {
            double halfWidth = Math.max(topHalfWidth, bottomHalfWidth);
            double chord = Math.max(topChord, bottomChord);
            return CoscoShape.box(-halfWidth, bottomY, Math.min(topZ, bottomZ) - chord, halfWidth, topY,
                    Math.max(topZ, bottomZ) + chord);
        }

        @Override
        public boolean contains(int x, int y, int z) {
            double py = y + 0.5;
            if (py < bottomY || py > topY) {
                return false;
            }
            double t = (py - bottomY) / (topY - bottomY);
            double centreZ = bottomZ + (topZ - bottomZ) * t;
            double halfWidth = bottomHalfWidth + (topHalfWidth - bottomHalfWidth) * t;
            double chord = bottomChord + (topChord - bottomChord) * t;
            double px = (x + 0.5) / halfWidth;
            double pz = (z + 0.5 - centreZ) / (chord / 2.0);
            // A rounded-rectangle section: flat sides, rounded leading and trailing edges.
            return Math.abs(px) <= 1.0 && px * px * 0.3 + pz * pz <= 1.0;
        }
    }

    /**
     * A pylon: a thin swept slab from the secondary hull up and out to a nacelle.
     *
     * @param rootX x where it leaves the secondary hull
     * @param rootY y where it leaves the secondary hull
     * @param tipX x where it meets the nacelle
     * @param tipY y where it meets the nacelle
     * @param rootZ its centre-line z at the root
     * @param sweep how far aft the tip sits behind the root
     * @param thickness its thickness across the slab
     * @param chord its fore-and-aft depth
     */
    public record Pylon(double rootX, double rootY, double tipX, double tipY, double rootZ, double sweep,
            double thickness, double chord) implements Part {

        @Override
        public BlockRegion box() {
            return CoscoShape.box(Math.min(rootX, tipX) - thickness, Math.min(rootY, tipY) - thickness,
                    rootZ - sweep - chord, Math.max(rootX, tipX) + thickness, Math.max(rootY, tipY) + thickness,
                    rootZ + chord);
        }

        @Override
        public boolean contains(int x, int y, int z) {
            double ax = tipX - rootX;
            double ay = tipY - rootY;
            double spanSq = ax * ax + ay * ay;
            double px = x + 0.5 - rootX;
            double py = y + 0.5 - rootY;
            double t = (px * ax + py * ay) / spanSq;
            if (t < 0.0 || t > 1.0) {
                return false;
            }
            double offX = px - t * ax;
            double offY = py - t * ay;
            if (offX * offX + offY * offY > (thickness / 2.0) * (thickness / 2.0)) {
                return false;
            }
            double centreZ = rootZ - sweep * t;
            double halfChord = chord / 2.0 * (1.0 - 0.3 * t);
            return Math.abs(z + 0.5 - centreZ) <= halfChord;
        }
    }

    /**
     * A nacelle: a cylinder along the keel axis with a rounded bussard cap at the front and a flat
     * exhaust face at the back.
     *
     * @param cx axis x
     * @param cy axis y
     * @param rearZ the flat exhaust face
     * @param frontZ the tip of the bussard cap
     * @param radius the cylinder's radius
     */
    public record Capsule(double cx, double cy, double rearZ, double frontZ, double radius) implements Part {

        /** @return where the cylinder ends and the bussard cap begins */
        public double capStartZ() {
            return frontZ - radius;
        }

        @Override
        public BlockRegion box() {
            return CoscoShape.box(cx - radius, cy - radius, rearZ, cx + radius, cy + radius, frontZ);
        }

        @Override
        public boolean contains(int x, int y, int z) {
            double pz = z + 0.5;
            if (pz < rearZ || pz > frontZ) {
                return false;
            }
            double dx = x + 0.5 - cx;
            double dy = y + 0.5 - cy;
            double r = radius;
            if (pz > capStartZ()) {
                double dz = pz - capStartZ();
                r = Math.sqrt(Math.max(0.0, radius * radius - dz * dz));
            }
            return dx * dx + dy * dy <= r * r;
        }
    }
}
