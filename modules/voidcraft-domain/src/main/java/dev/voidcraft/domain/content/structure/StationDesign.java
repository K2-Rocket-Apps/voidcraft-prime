package dev.voidcraft.domain.content.structure;

import dev.voidcraft.model.content.ContentRandom;
import dev.voidcraft.model.content.ContentType;

/**
 * The geometry of a station, before any damage: where each cell of the hull, ribs, windows, lights and
 * walkway is, as a function of a seed and a radius.
 *
 * <p>A station is four parts. A <b>hub</b>, a hollow shell of radius {@code max(5, R / 6)} with eight lit
 * panels on its diagonals. A <b>ring</b> in the horizontal plane, a tube 7 cells across and 7 high, hollow 5
 * by 5, whose centreline is 0.78 R out, with a walkway along its floor, a light in its ceiling every fourth
 * cell and a window in its outer wall for half of every six cells. Three to six <b>spokes</b>, tubes 5 by 5
 * outside and 3 by 3 inside, that join hub to ring and whose bores open into both. And a vertical
 * <b>mast</b> through the hub, 5 by 5 outside and 3 by 3 inside, reaching up 0.9 R and down 0.55 R, closed at
 * each end, with a docking collar on its top.
 *
 * <p>Every hollow is closed by construction, so the air inside is one sealed volume. Integer cell
 * arithmetic, the shared rounding of {@link Math#round(double)} and {@link StrictMath} trigonometry for the
 * spoke directions and the ring's arc index keep it identical on every JVM.
 *
 * <p>A cell is classified into a part and a piece, packed in an int, so that a scan of a large box allocates
 * nothing. {@link #NONE} is a cell the design leaves empty.
 */
final class StationDesign {

    /** The design leaves this cell empty. */
    static final int NONE = -1;

    /** The parts of a station. */
    static final int HUB = 0;
    static final int RING = 1;
    static final int SPOKE = 2;
    static final int MAST = 3;

    /** The pieces a cell can be. */
    static final int PLATE = 0;
    static final int RIB = 1;
    static final int WINDOW = 2;
    static final int LIGHT = 3;
    static final int WALKWAY = 4;

    private static final int RING_HALF_WIDTH = 3;
    private static final int SPOKE_HALF_WIDTH = 2;
    private static final int MAST_HALF_WIDTH = 2;

    private final int hubRadius;
    private final int ringRadius;
    private final int mastTop;
    private final int mastBottom;
    private final int spokeCount;
    private final double[] spokeCos;
    private final double[] spokeSin;
    private final BlockBox bounds;

    StationDesign(long seed, long radius) {
        if (radius < 16 || radius > ContentType.MAX_RADIUS_METRES) {
            throw new IllegalArgumentException("a station's radius must be in [16, " + ContentType.MAX_RADIUS_METRES
                    + "], got " + radius);
        }
        int r = (int) radius;
        this.hubRadius = Math.max(5, r / 6);
        this.ringRadius = (int) Math.floor(0.78 * r);
        this.mastTop = (int) Math.floor(0.9 * r);
        this.mastBottom = (int) Math.floor(0.55 * r);
        this.spokeCount = 3 + (int) (ContentRandom.unit(ContentRandom.mix(seed ^ 0x3001L)) * 4);
        double phase = 2.0 * Math.PI * ContentRandom.unit(ContentRandom.mix(seed ^ 0x3002L));
        this.spokeCos = new double[spokeCount];
        this.spokeSin = new double[spokeCount];
        for (int k = 0; k < spokeCount; k++) {
            double angle = phase + 2.0 * Math.PI * k / spokeCount;
            spokeCos[k] = StrictMath.cos(angle);
            spokeSin[k] = StrictMath.sin(angle);
        }
        int reach = ringRadius + RING_HALF_WIDTH;
        this.bounds = new BlockBox(-reach, -mastBottom, -reach, reach, mastTop, reach);
    }

    BlockBox bounds() {
        return bounds;
    }

    int ringRadius() {
        return ringRadius;
    }

    int hubRadius() {
        return hubRadius;
    }

    int spokeCount() {
        return spokeCount;
    }

    static int part(int code) {
        return (code >> 4) & 0xF;
    }

    static int piece(int code) {
        return code & 0xF;
    }

    static int spoke(int code) {
        return (code >> 8) & 0xFF;
    }

    private static int code(int part, int piece, int spoke) {
        return piece | (part << 4) | (spoke << 8);
    }

    /** @return the ring cross-section coordinate {@code round(rho) - ringRadius} of a column */
    int ringOffset(int dx, int dz) {
        return (int) Math.round(Math.sqrt((double) dx * dx + (double) dz * dz)) - ringRadius;
    }

    /** @return whether a cell is inside the ring's 7 by 7 tube, hollow or not */
    boolean inRing(int dx, int dy, int dz) {
        return Math.abs(dy) <= RING_HALF_WIDTH && Math.abs(ringOffset(dx, dz)) <= RING_HALF_WIDTH;
    }

    /** @return the angle of a column about the hub, in {@code (-pi, pi]} */
    static double angle(int dx, int dz) {
        return StrictMath.atan2(dz, dx);
    }

    /**
     * @param dx the cell's {@code x}
     * @param dy the cell's {@code y}
     * @param dz the cell's {@code z}
     * @return {@link #NONE}, or the cell's part, piece and spoke packed in an int
     */
    int classify(int dx, int dy, int dz) {
        if (inMastBore(dx, dy, dz) || spokeBore(dx, dy, dz)) {
            return NONE;
        }
        int ring = ringCell(dx, dy, dz);
        if (ring != NONE) {
            return ring;
        }
        int mast = mastCell(dx, dy, dz);
        if (mast != NONE) {
            return mast;
        }
        int hub = hubCell(dx, dy, dz);
        if (hub != NONE) {
            return hub;
        }
        return spokeWall(dx, dy, dz);
    }

    private boolean inMastBore(int dx, int dy, int dz) {
        return Math.abs(dx) <= MAST_HALF_WIDTH - 1 && Math.abs(dz) <= MAST_HALF_WIDTH - 1
                && dy >= hubRadius - 1 - 1 && dy < mastTop - 0
                || Math.abs(dx) <= MAST_HALF_WIDTH - 1 && Math.abs(dz) <= MAST_HALF_WIDTH - 1
                        && dy <= -(hubRadius - 1 - 1) && dy > -mastBottom;
    }

    /** The spoke that a cell's column lies along, or -1: the bore is 3 by 3 and runs hub interior to ring interior. */
    private boolean spokeBore(int dx, int dy, int dz) {
        if (Math.abs(dy) > SPOKE_HALF_WIDTH - 1) {
            return false;
        }
        for (int k = 0; k < spokeCount; k++) {
            double t = dx * spokeCos[k] + dz * spokeSin[k];
            long p = Math.round(dx * spokeSin[k] - dz * spokeCos[k]);
            if (Math.abs(p) <= SPOKE_HALF_WIDTH - 1 && t >= hubRadius - 1.5 && t <= ringRadius - 2.5) {
                return true;
            }
        }
        return false;
    }

    private int ringCell(int dx, int dy, int dz) {
        if (Math.abs(dy) > RING_HALF_WIDTH) {
            return NONE;
        }
        int offset = ringOffset(dx, dz);
        if (Math.abs(offset) > RING_HALF_WIDTH) {
            return NONE;
        }
        int edge = Math.max(Math.abs(offset), Math.abs(dy));
        if (edge == RING_HALF_WIDTH) {
            if (Math.abs(offset) == RING_HALF_WIDTH && Math.abs(dy) == RING_HALF_WIDTH) {
                return code(RING, RIB, 0);
            }
            if (offset == RING_HALF_WIDTH && Math.abs(dy) <= 1 && Math.floorMod(arc(dx, dz), 6) < 3) {
                return code(RING, WINDOW, 0);
            }
            return code(RING, PLATE, 0);
        }
        if (dy == -2 && Math.abs(offset) <= 2) {
            return code(RING, WALKWAY, 0);
        }
        if (dy == 2 && offset == 0 && Math.floorMod(arc(dx, dz), 4) == 0) {
            return code(RING, LIGHT, 0);
        }
        return NONE;
    }

    /** How far along the ring a column is, in cells of the centreline. */
    private int arc(int dx, int dz) {
        return (int) Math.floor(angle(dx, dz) * ringRadius);
    }

    private int mastCell(int dx, int dy, int dz) {
        int ax = Math.abs(dx);
        int az = Math.abs(dz);
        if (ax > Math.max(MAST_HALF_WIDTH, 6) || az > Math.max(MAST_HALF_WIDTH, 6)) {
            return NONE;
        }
        boolean inside = ax <= MAST_HALF_WIDTH && az <= MAST_HALF_WIDTH;
        if (inside && dy >= hubRadius && dy <= mastTop) {
            if (dy == mastTop) {
                return ax == 0 && az == 0 ? code(MAST, LIGHT, 0) : code(MAST, PLATE, 0);
            }
            return Math.max(ax, az) == MAST_HALF_WIDTH ? code(MAST, RIB, 0) : NONE;
        }
        if (inside && dy <= -hubRadius && dy >= -mastBottom) {
            if (dy == -mastBottom) {
                return ax == 0 && az == 0 ? code(MAST, LIGHT, 0) : code(MAST, PLATE, 0);
            }
            return Math.max(ax, az) == MAST_HALF_WIDTH ? code(MAST, RIB, 0) : NONE;
        }
        if (dy == mastTop - 3) {
            int rho2 = dx * dx + dz * dz;
            if (rho2 >= 25 && rho2 <= 36) {
                boolean tip = (ax == 6 && az == 0) || (ax == 0 && az == 6);
                return tip ? code(MAST, LIGHT, 0) : code(MAST, PLATE, 0);
            }
        }
        return NONE;
    }

    private int hubCell(int dx, int dy, int dz) {
        int d2 = dx * dx + dy * dy + dz * dz;
        int outer = hubRadius * hubRadius;
        int inner = (hubRadius - 1) * (hubRadius - 1);
        if (d2 > outer || d2 <= inner) {
            return NONE;
        }
        boolean diagonal = Math.abs(dx) == Math.abs(dy) && Math.abs(dy) == Math.abs(dz) && dx != 0;
        return diagonal ? code(HUB, LIGHT, 0) : code(HUB, PLATE, 0);
    }

    private int spokeWall(int dx, int dy, int dz) {
        if (Math.abs(dy) > SPOKE_HALF_WIDTH) {
            return NONE;
        }
        for (int k = 0; k < spokeCount; k++) {
            double t = dx * spokeCos[k] + dz * spokeSin[k];
            long p = Math.round(dx * spokeSin[k] - dz * spokeCos[k]);
            if (Math.abs(p) <= SPOKE_HALF_WIDTH && t >= hubRadius - 1.0 && t <= ringRadius - 3.0) {
                boolean corner = Math.abs(p) == SPOKE_HALF_WIDTH && Math.abs(dy) == SPOKE_HALF_WIDTH;
                return code(SPOKE, corner ? RIB : PLATE, k);
            }
        }
        return NONE;
    }
}
