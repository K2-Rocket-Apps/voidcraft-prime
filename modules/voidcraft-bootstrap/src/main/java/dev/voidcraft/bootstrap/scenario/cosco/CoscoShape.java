package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;

/**
 * The USS Cosco's silhouette as solids that answer "is this cell inside the hull" in constant time.
 *
 * <p>The hull is never stored. Every part is an analytic solid — a lens for the saucer, a raised
 * cylinder and dome for the bridge, a wedge for the impulse deck, a blunt tapered hull with a recessed
 * deflector dish for the secondary hull, a capsule for each nacelle, swept slabs for the neck and
 * pylons — and a cell is hull if any part contains it. That is what lets a generator stream a hull of
 * a million blocks one 16-cube at a time ({@link dev.voidcraft.bootstrap.scenario.HullSource}): each
 * section asks only the parts whose boxes it touches.
 *
 * <p>Everything scales from one number, the overall length {@link #length()}. The heights are then
 * snapped to the deck grid ({@link CoscoSpec#isFloor}): the saucer's rim band holds exactly two decks,
 * its crown and keel end on a deck's ceiling and floor, and the nacelles' axes sit mid-deck, so every
 * part's decks are whole.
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

    /** The named regions of the hull, in the order a cell is assigned to one. */
    public enum Region {
        /** The bridge module and its dome, above deck 1's floor. */
        BRIDGE,
        /** The primary hull: the saucer lens and the impulse deck on its trailing edge. */
        SAUCER,
        /** The secondary (engineering) hull. */
        SECONDARY,
        /** The port (+X) nacelle. */
        NACELLE_PORT,
        /** The starboard (−X) nacelle. */
        NACELLE_STARBOARD,
        /** The neck between the saucer and the secondary hull. */
        NECK,
        /** The port pylon. */
        PYLON_PORT,
        /** The starboard pylon. */
        PYLON_STARBOARD
    }

    private final int length;
    private final ScaleTuning tuning;
    private final Saucer saucer;
    private final BridgeModule bridgeModule;
    private final Dome bridgeDome;
    private final ImpulseDeck impulseDeck;
    private final Ellipsoid secondary;
    private final Neck neck;
    private final Pylon portPylon;
    private final Pylon starboardPylon;
    private final Capsule portNacelle;
    private final Capsule starboardNacelle;
    private final List<Part> parts;
    private final BlockRegion bounds;
    private final int bridgeFloor;
    private final int crownDeckFloor;
    private final int keelDeckFloor;
    private final int rimDeckFloor;

    /**
     * The silhouette at an overall length.
     *
     * @param length bow to stern in blocks; at least 120
     */
    public CoscoShape(int length) {
        this(length, ScaleTuning.NONE);
    }

    /**
     * The silhouette at an overall length, with a smaller hull's human-scale floors.
     *
     * @param length bow to stern in blocks; at least 120
     * @param tuning the floors a feature keeps below the Cosco's size
     */
    public CoscoShape(int length, ScaleTuning tuning) {
        if (length < 120) {
            throw new IllegalArgumentException("the Cosco is at least 120 blocks long, not " + length);
        }
        this.length = length;
        this.tuning = java.util.Objects.requireNonNull(tuning, "tuning");
        double l = length;
        // The secondary hull: keel on y = 1, blunt at both ends — a flat face forward that carries the
        // deflector dish, and a broad transom aft that carries the main shuttle bay's door.
        double secondaryRx = 0.058 * l;
        double secondaryRy = 0.064 * l;
        double secondaryCy = 1.0 + secondaryRy;
        double secondaryHalfLength = 0.27 * l;
        // Her fullest section and the neck's foot sit under the saucer's trailing third, as a refit's
        // do: the secondary hull runs from 0.20 L aft of the origin to its dish under the saucer.
        double secondaryCz = 0.07 * l;
        double dishRadius = 0.40 * Math.min(secondaryRx, secondaryRy);
        double dishDepth = Math.max(2.0, 0.10 * dishRadius + 1.5);
        Ellipsoid unDished = new Ellipsoid(0.0, secondaryCy, secondaryCz, secondaryRx, secondaryRy,
                secondaryHalfLength, 0.46, 0.48, dishRadius, dishDepth, secondaryCy);
        secondary = new Ellipsoid(0.0, secondaryCy, secondaryCz, secondaryRx, secondaryRy, secondaryHalfLength, 0.46,
                0.48, dishRadius, dishDepth, unDished.centreYAt(1.0));
        // The saucer: its rim band holds exactly two decks, its crown ends on a deck's ceiling and its
        // keel on a deck's floor, so the top and bottom decks are whole.
        double saucerRadius = 0.25 * l;
        double saucerCz = 0.42 * l;
        rimDeckFloor = CoscoSpec.nearestFloor(secondaryCy + 0.165 * l - 5.5);
        double saucerCy = rimDeckFloor + 5.5;
        double rimHalf = 6.45;
        crownDeckFloor = Math.max(rimDeckFloor + 2 * CoscoSpec.DECK_PITCH,
                CoscoSpec.nearestFloor(saucerCy + rimHalf + 0.030 * l - 7.0));
        double crownRise = crownDeckFloor + 7.0 - (saucerCy + rimHalf);
        keelDeckFloor = Math.min(rimDeckFloor - CoscoSpec.DECK_PITCH,
                CoscoSpec.nearestFloor(saucerCy - rimHalf - 0.024 * l + 1.0));
        double keelDrop = (saucerCy - rimHalf) - (keelDeckFloor - 1.0);
        saucer = new Saucer(0.0, saucerCy, saucerCz, saucerRadius, rimHalf, crownRise, keelDrop);
        // Deck 1: the bridge module rises from the crown, with the dome over the bridge itself.
        bridgeFloor = crownDeckFloor + CoscoSpec.DECK_PITCH;
        double moduleRadius = Math.max(Math.max(10.0, 0.045 * l), tuning.minBridgeModuleRadius());
        bridgeModule = new BridgeModule(0.0, saucerCz, moduleRadius, bridgeFloor - 4, bridgeFloor + 8);
        bridgeDome = new Dome(0.0, bridgeFloor + 7.5, saucerCz + 0.30 * moduleRadius, 0.62 * moduleRadius,
                Math.max(3.0, 0.34 * moduleRadius));
        // The impulse deck: a raised wedge on the saucer's trailing edge whose flat roof gives the
        // deck under the crown full height out to the rim, and whose aft face carries the engines.
        impulseDeck = new ImpulseDeck(0.0, saucerCz, 0.58 * saucerRadius, saucerRadius + 0.4, Math.toRadians(26.0),
                saucerCy - rimHalf, crownDeckFloor + 1.9, saucer);
        // The neck rises from the secondary hull's forward back and leans forward into the saucer's
        // underside behind its centre: short, thick, and swept, never a strut.
        double neckTopZ = saucerCz - 0.46 * saucerRadius;
        double neckBottomZ = neckTopZ - 0.06 * l;
        neck = new Neck(saucer.bottomAt(0.46 * saucerRadius) + 3.0 + tuning.neckOverlap(), secondaryCy + 0.45 * secondaryRy,
                neckTopZ, neckBottomZ, 0.028 * l, 0.036 * l, 0.13 * l, 0.16 * l);
        // Nacelles ride level with the saucer, well outboard, from the stern to beside the saucer's
        // aft edge, their axes mid-deck so their decks are whole.
        double nacelleRadius = Math.max(0.029 * l, tuning.minNacelleRadius());
        // Her outboard flank sits a quarter cell past a cell boundary, so the flank is one column of
        // skin for the full height of an airlock at any length.
        double nacelleX = Math.floor(0.17 * l + nacelleRadius) + 0.25 - nacelleRadius;
        double nacelleY = CoscoSpec.nearestFloor(saucerCy + 0.022 * l - 2.5) + 2.5;
        double nacelleRearZ = -0.33 * l;
        double nacelleFrontZ = 0.14 * l;
        portNacelle = new Capsule(nacelleX, nacelleY, nacelleRearZ, nacelleFrontZ, nacelleRadius);
        starboardNacelle = new Capsule(-nacelleX, nacelleY, nacelleRearZ, nacelleFrontZ, nacelleRadius);
        // Pylons leave the secondary hull's aft back and sweep up, out and aft to the nacelles.
        double pylonRootZ = -0.09 * l;
        double pylonSweep = 0.07 * l;
        double pylonThickness = Math.max(0.02 * l + 4.0, tuning.minPylonThickness());
        portPylon = new Pylon(secondaryRx * 0.45, secondaryCy + 0.6 * secondaryRy, nacelleX,
                nacelleY - 0.4 * nacelleRadius, pylonRootZ, pylonSweep, pylonThickness, 0.07 * l);
        starboardPylon = new Pylon(-secondaryRx * 0.45, secondaryCy + 0.6 * secondaryRy, -nacelleX,
                nacelleY - 0.4 * nacelleRadius, pylonRootZ, pylonSweep, pylonThickness, 0.07 * l);
        parts = List.of(saucer, bridgeModule, bridgeDome, impulseDeck, secondary, neck, portPylon, starboardPylon,
                portNacelle, starboardNacelle);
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

    /** @return the floors a smaller hull keeps; {@link ScaleTuning#NONE} for the Cosco */
    public ScaleTuning tuning() {
        return tuning;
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

    /** @return the bridge module on the saucer's crown */
    public BridgeModule bridgeModule() {
        return bridgeModule;
    }

    /** @return the bridge dome over the main bridge */
    public Dome bridgeDome() {
        return bridgeDome;
    }

    /** @return the impulse deck on the saucer's trailing edge */
    public ImpulseDeck impulseDeck() {
        return impulseDeck;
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

    /** @return deck 1's floor: the main bridge's */
    public int bridgeFloor() {
        return bridgeFloor;
    }

    /** @return the floor of the saucer's highest deck, under the crown */
    public int crownDeckFloor() {
        return crownDeckFloor;
    }

    /** @return the floor of the saucer's lowest deck, over its keel */
    public int keelDeckFloor() {
        return keelDeckFloor;
    }

    /** @return the floor of the lower of the rim band's two decks */
    public int rimDeckFloor() {
        return rimDeckFloor;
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
     * The part whose deck plan a cell follows: the part holding the cell at its deck's first level,
     * so that a deck's plan is one piece from floor to ceiling even where two parts' surfaces cross it.
     * Cells whose first level is outside the hull follow their own part.
     *
     * @param x cell x
     * @param y cell y
     * @param z cell z
     * @return the part, or null outside the hull
     */
    Region planRegionOf(int x, int y, int z) {
        Region own = regionOf(x, y, z);
        if (own == null) {
            return null;
        }
        Region feet = regionOf(x, CoscoSpec.floorOf(y) + 1, z);
        // The bridge's deck is its own feature, floor and all.
        return feet == null || own == Region.BRIDGE || feet == Region.BRIDGE ? own : feet;
    }

    /**
     * The region a hull cell belongs to: the first of {@link Region}'s order whose solid holds it.
     *
     * @param x cell x
     * @param y cell y
     * @param z cell z
     * @return the region, or null outside the hull
     */
    public Region regionOf(int x, int y, int z) {
        if (y < 1) {
            return null;
        }
        if (y > bridgeFloor && (bridgeModule.contains(x, y, z) || bridgeDome.contains(x, y, z))) {
            return Region.BRIDGE;
        }
        if (saucer.contains(x, y, z) || impulseDeck.contains(x, y, z) || bridgeModule.contains(x, y, z)
                || bridgeDome.contains(x, y, z)) {
            return Region.SAUCER;
        }
        if (secondary.contains(x, y, z)) {
            return Region.SECONDARY;
        }
        if (portNacelle.contains(x, y, z)) {
            return Region.NACELLE_PORT;
        }
        if (starboardNacelle.contains(x, y, z)) {
            return Region.NACELLE_STARBOARD;
        }
        if (neck.contains(x, y, z)) {
            return Region.NECK;
        }
        if (portPylon.contains(x, y, z)) {
            return Region.PYLON_PORT;
        }
        if (starboardPylon.contains(x, y, z)) {
            return Region.PYLON_STARBOARD;
        }
        return null;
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
     * The primary hull: a lens whose upper and lower faces are paraboloids meeting at a vertical rim
     * band.
     *
     * @param cx centre x
     * @param cy height of the rim's mid-plane
     * @param cz centre z
     * @param radius the rim radius
     * @param rimHalf half the rim band's height
     * @param crownRise how far the upper face rises above the rim band at the centre
     * @param keelDrop how far the lower face falls below the rim band at the centre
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

        /**
         * A cell centre's distance from the saucer's axis.
         *
         * @param x cell x
         * @param z cell z
         * @return the radial distance
         */
        public double radiusOf(int x, int z) {
            double dx = x + 0.5 - cx;
            double dz = z + 0.5 - cz;
            return Math.sqrt(dx * dx + dz * dz);
        }

        /**
         * A cell centre's bearing about the saucer's axis: 0 dead ahead (+Z), a quarter turn to port
         * (+X), increasing anticlockwise seen from above.
         *
         * @param x cell x
         * @param z cell z
         * @return radians in {@code [0, 2π)}
         */
        public double bearingOf(int x, int z) {
            double theta = Math.atan2(x + 0.5 - cx, z + 0.5 - cz);
            return theta < 0.0 ? theta + 2.0 * Math.PI : theta;
        }

        @Override
        public BlockRegion box() {
            return CoscoShape.box(cx - radius, cy - rimHalf - keelDrop, cz - radius, cx + radius,
                    cy + rimHalf + crownRise, cz + radius);
        }

        @Override
        public boolean contains(int x, int y, int z) {
            double r = radiusOf(x, z);
            if (r > radius) {
                return false;
            }
            double py = y + 0.5;
            return py <= topAt(r) && py >= bottomAt(r);
        }
    }

    /**
     * The bridge module: a short vertical cylinder rising from the saucer's crown, whose floor is deck 1.
     *
     * @param cx centre x
     * @param cz centre z
     * @param radius its radius
     * @param bottomY its lowest cell centre, sunk into the crown
     * @param topY above its highest cell centre
     */
    public record BridgeModule(double cx, double cz, double radius, double bottomY, double topY) implements Part {

        @Override
        public BlockRegion box() {
            return CoscoShape.box(cx - radius, bottomY, cz - radius, cx + radius, topY, cz + radius);
        }

        @Override
        public boolean contains(int x, int y, int z) {
            double py = y + 0.5;
            if (py < bottomY || py > topY) {
                return false;
            }
            double dx = x + 0.5 - cx;
            double dz = z + 0.5 - cz;
            return dx * dx + dz * dz <= radius * radius;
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
     * The impulse deck: a wedge on the saucer's trailing edge between two radii and within a half-angle
     * either side of dead astern, from the rim band's foot up to a flat roof that ramps down into the
     * saucer's crown at its forward edge.
     *
     * @param cx the saucer's centre x
     * @param cz the saucer's centre z
     * @param innerRadius where it rises out of the crown
     * @param outerRadius its aft face
     * @param halfAngle radians either side of dead astern
     * @param bottomY its lowest cell centre
     * @param roofY above its highest cell centre
     * @param saucer the saucer it sits on
     */
    public record ImpulseDeck(double cx, double cz, double innerRadius, double outerRadius, double halfAngle,
            double bottomY, double roofY, Saucer saucer) implements Part {

        /** @return the roof's height at a radial distance: ramping up from the crown, then flat */
        public double roofAt(double r) {
            double ramp = 0.10 * saucer.radius();
            if (r >= innerRadius + ramp) {
                return roofY;
            }
            double t = Math.max(0.0, (r - innerRadius) / ramp);
            double crown = saucer.topAt(innerRadius);
            return crown + (roofY - crown) * t;
        }

        @Override
        public BlockRegion box() {
            return CoscoShape.box(cx - outerRadius * Math.sin(halfAngle), bottomY, cz - outerRadius,
                    cx + outerRadius * Math.sin(halfAngle), roofY, cz - innerRadius * Math.cos(halfAngle));
        }

        @Override
        public boolean contains(int x, int y, int z) {
            double dx = x + 0.5 - cx;
            double dz = z + 0.5 - cz;
            if (dz >= 0.0) {
                return false;
            }
            double r = Math.sqrt(dx * dx + dz * dz);
            if (r < innerRadius || r > outerRadius) {
                return false;
            }
            // Off dead astern: the sides lean in toward the roof, so the wedge reads as a raised deck
            // rather than a box set on the saucer.
            double off = Math.abs(Math.atan2(dx, -dz));
            double py = y + 0.5;
            if (py < bottomY || py > roofAt(r)) {
                return false;
            }
            double height = Math.max(0.0, (py - bottomY) / Math.max(1.0, roofY - bottomY));
            return off <= halfAngle * (1.0 - 0.18 * height);
        }
    }

    /**
     * The secondary hull: an elongated hull of elliptical section, blunt at both ends. Forward its
     * section closes to a flat face that carries a recessed deflector dish; aft it closes to a broad
     * transom for the shuttle bay.
     *
     * @param cx centre x
     * @param cy centre y
     * @param cz centre z
     * @param rx half-beam
     * @param ry half-depth
     * @param rz half-length
     * @param sternTaper how much of the section the transom keeps, 0..1
     * @param bowTaper how much of the section the forward face keeps, 0..1
     * @param dishRadius the deflector dish's radius on the forward face
     * @param dishDepth how deep the dish is recessed at its centre
     * @param dishY the dish's centre height
     */
    public record Ellipsoid(double cx, double cy, double cz, double rx, double ry, double rz, double sternTaper,
            double bowTaper, double dishRadius, double dishDepth, double dishY) implements Part {

        /**
         * The section's scale at a normalised station along the keel, −1 at the transom and 1 at the
         * bow. The fullest section stands a quarter of the way forward of amidships: ahead of it the
         * hull rounds its shoulders into the dish face, behind it tapers long and straight to the
         * transom, so she reads as a hull with a bow and a stern rather than a tube.
         *
         * @param pz the station
         * @return the fraction of the full section kept there
         */
        public double scaleAt(double pz) {
            double fullest = 0.25;
            if (pz >= fullest) {
                double t = (pz - fullest) / (1.0 - fullest);
                return bowTaper + (1.0 - bowTaper) * Math.sqrt(Math.max(0.0, 1.0 - t * t));
            }
            double t = (fullest - pz) / (1.0 + fullest);
            return sternTaper + (1.0 - sternTaper) * Math.pow(Math.max(0.0, 1.0 - Math.pow(t, 1.8)), 0.6);
        }

        /** @return the z of the forward face */
        public double bowZ() {
            return cz + rz;
        }

        /** @return the z of the transom */
        public double sternZ() {
            return cz - rz;
        }

        /** @return the radius of the sphere whose cap is the dish */
        public double dishSphereRadius() {
            return (dishRadius * dishRadius + dishDepth * dishDepth) / (2.0 * dishDepth);
        }

        /**
         * Whether a cell's centre lies inside the dish's recess (so outside the hull).
         *
         * @param x cell x
         * @param y cell y
         * @param z cell z
         * @return true in the recess
         */
        public boolean inDish(int x, int y, int z) {
            double sphere = dishSphereRadius();
            double centreZ = bowZ() - dishDepth + sphere;
            double dx = x + 0.5 - cx;
            double dy = y + 0.5 - dishY;
            double dz = z + 0.5 - centreZ;
            return dx * dx + dy * dy + dz * dz < sphere * sphere;
        }

        /**
         * The section's centre height at a station. Aft of the fullest section the keel sweeps up
         * while the dorsal line barely falls, as a refit's secondary hull does toward its shuttle bay;
         * forward the section stays nearly centred on its dish.
         *
         * @param pz the station
         * @return the centre's height
         */
        public double centreYAt(double pz) {
            double lift = pz >= 0.25 ? 0.10 : 0.78;
            return cy + (1.0 - scaleAt(pz)) * ry * lift;
        }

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
            double scale = scaleAt(pz);
            double px = (x + 0.5 - cx) / (rx * scale);
            double py = (y + 0.5 - centreYAt(pz)) / (ry * scale);
            return px * px + py * py <= 1.0 && !inDish(x, y, z);
        }
    }

    /**
     * The neck: a slab swept down and aft from the saucer's underside to the secondary hull's back,
     * widening as it descends.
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

        /** @return its centre-line z at a height */
        public double centreZAt(double y) {
            double t = Math.max(0.0, Math.min(1.0, (y - bottomY) / (topY - bottomY)));
            return bottomZ + (topZ - bottomZ) * t;
        }

        /** @return its chord at a height */
        public double chordAt(double y) {
            double t = Math.max(0.0, Math.min(1.0, (y - bottomY) / (topY - bottomY)));
            return bottomChord + (topChord - bottomChord) * t;
        }

        /** @return its half-width at a height */
        public double halfWidthAt(double y) {
            double t = Math.max(0.0, Math.min(1.0, (y - bottomY) / (topY - bottomY)));
            return bottomHalfWidth + (topHalfWidth - bottomHalfWidth) * t;
        }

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
            double px = (x + 0.5) / halfWidthAt(py);
            double pz = (z + 0.5 - centreZAt(py)) / (chordAt(py) / 2.0);
            // A rounded-rectangle section: flat sides, rounded leading and trailing edges.
            return Math.abs(px) <= 1.0 && px * px * 0.3 + pz * pz <= 1.0;
        }
    }

    /**
     * A pylon: a swept slab from the secondary hull up and out to a nacelle.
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

        /**
         * How far along the pylon a point is, 0 at the root and 1 at the tip.
         *
         * @param x point x
         * @param y point y
         * @return the fraction, unclamped
         */
        public double along(double x, double y) {
            double ax = tipX - rootX;
            double ay = tipY - rootY;
            return ((x - rootX) * ax + (y - rootY) * ay) / (ax * ax + ay * ay);
        }

        /** @return its centre-line z at a fraction along it */
        public double centreZAt(double t) {
            return rootZ - sweep * t;
        }

        /** @return half its chord at a fraction along it */
        public double halfChordAt(double t) {
            return chord / 2.0 * (1.0 - 0.3 * t);
        }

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
            double px = x + 0.5 - rootX;
            double py = y + 0.5 - rootY;
            double t = along(x + 0.5, y + 0.5);
            if (t < 0.0 || t > 1.0) {
                return false;
            }
            double offX = px - t * ax;
            double offY = py - t * ay;
            if (offX * offX + offY * offY > (thickness / 2.0) * (thickness / 2.0)) {
                return false;
            }
            return Math.abs(z + 0.5 - centreZAt(t)) <= halfChordAt(t);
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
