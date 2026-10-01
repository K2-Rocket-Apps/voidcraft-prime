package dev.voidcraft.domain.viewscreen;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.viewscreen.HullCameraOptics;
import dev.voidcraft.model.viewscreen.ViewerSector;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * How much of a hull camera's picture its own ship fills (ADR-0078 D6): the placement guidance behind
 * the viewer's clean framing.
 *
 * <p>A camera sees what is in front of its face, across a 70° by 102° field. Put it where the hull is in
 * that field — behind a nose, under a saucer's rim, beside a nacelle — and the picture shows the ship's
 * own plating, which is what the Endeavour's first bow camera did. The fix is where the camera goes, not
 * what the renderer hides: a near plane pushed out far enough to cut the nose off also cuts off a
 * docking target, and hiding the ship's own blocks from a secondary pass would need Valkyrien Skies'
 * internals. So this check answers "is this a good place for a camera", for a test, the shipyard lint
 * and a builder.
 *
 * <p>It casts a {@link #COLUMNS} by {@link #ROWS} grid of rays across the camera's unzoomed field from
 * its eye, walks each one cell by cell out to a range, and counts the rays that meet an occupied cell of
 * the ship other than the camera's own. Pure: the caller answers "is this ship-local cell occupied", so
 * the check runs over a blueprint, a fake ship or a live ship's block sampler alike. Cost is
 * {@code COLUMNS × ROWS} rays of at most {@code 2 × range} cell steps each.
 */
public final class HullCameraFraming {

    /** Rays across the picture. */
    public static final int COLUMNS = 16;

    /** Rays down the picture. */
    public static final int ROWS = 9;

    /** How far out a ray looks for the ship's own hull, in metres: past any hull a camera sits on. */
    public static final double DEFAULT_RANGE_METRES = 64.0;

    private HullCameraFraming() {
    }

    /**
     * What a camera's own ship takes up of its picture.
     *
     * @param rays how many rays were cast
     * @param blocked how many met the ship
     * @param nearest the nearest cell a ray met, empty when none did
     * @param nearestMetres how far away that cell was, or positive infinity
     */
    public record Framing(int rays, int blocked, Optional<BlockCell> nearest, double nearestMetres) {

        public Framing {
            Objects.requireNonNull(nearest, "nearest");
            if (rays <= 0 || blocked < 0 || blocked > rays) {
                throw new IllegalArgumentException("blocked " + blocked + " of " + rays + " rays");
            }
        }

        /**
         * The share of the picture that is the ship's own hull.
         *
         * @return 0 to 1
         */
        public double blockedFraction() {
            return blocked / (double) rays;
        }

        /**
         * Whether nothing of the ship is in the picture.
         *
         * @return true when no ray met the ship
         */
        public boolean clean() {
            return blocked == 0;
        }
    }

    /**
     * Checks one camera's framing out to {@link #DEFAULT_RANGE_METRES}.
     *
     * @param camera the camera's ship-local cell
     * @param sector the sector it looks into
     * @param occupied whether a ship-local cell holds a block of the ship
     * @return the framing
     */
    public static Framing of(BlockCell camera, ViewerSector sector, Predicate<BlockCell> occupied) {
        return of(camera, sector, occupied, DEFAULT_RANGE_METRES);
    }

    /**
     * Checks one camera's framing.
     *
     * @param camera the camera's ship-local cell
     * @param sector the sector it looks into
     * @param occupied whether a ship-local cell holds a block of the ship
     * @param rangeMetres how far out to look
     * @return the framing
     */
    public static Framing of(BlockCell camera, ViewerSector sector, Predicate<BlockCell> occupied,
            double rangeMetres) {
        Objects.requireNonNull(camera, "camera");
        Objects.requireNonNull(sector, "sector");
        Objects.requireNonNull(occupied, "occupied");
        if (!(rangeMetres > 0.0) || !Double.isFinite(rangeMetres)) {
            throw new IllegalArgumentException("range must be positive, got " + rangeMetres);
        }
        ModelVector forward = sector.axis();
        ModelVector up = sector.imageUp();
        // right = forward x up, as a camera's own axes are.
        double rightX = forward.y() * up.z() - forward.z() * up.y();
        double rightY = forward.z() * up.x() - forward.x() * up.z();
        double rightZ = forward.x() * up.y() - forward.y() * up.x();
        double tanVertical = Math.tan(Math.toRadians(HullCameraOptics.VERTICAL_FOV_DEGREES) / 2.0);
        double tanHorizontal = tanVertical * HullCameraOptics.ASPECT;
        double eyeX = camera.x() + 0.5 + forward.x() * HullCameraOptics.EYE_OFFSET_METRES;
        double eyeY = camera.y() + 0.5 + forward.y() * HullCameraOptics.EYE_OFFSET_METRES;
        double eyeZ = camera.z() + 0.5 + forward.z() * HullCameraOptics.EYE_OFFSET_METRES;
        int blocked = 0;
        BlockCell nearest = null;
        double nearestMetres = Double.POSITIVE_INFINITY;
        for (int row = 0; row < ROWS; row++) {
            double v = tanVertical * (1.0 - 2.0 * row / (ROWS - 1.0));
            for (int column = 0; column < COLUMNS; column++) {
                double h = tanHorizontal * (-1.0 + 2.0 * column / (COLUMNS - 1.0));
                double dx = forward.x() + rightX * h + up.x() * v;
                double dy = forward.y() + rightY * h + up.y() * v;
                double dz = forward.z() + rightZ * h + up.z() * v;
                double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
                Hit hit = march(eyeX, eyeY, eyeZ, dx / length, dy / length, dz / length, rangeMetres, camera,
                        occupied);
                if (hit != null) {
                    blocked++;
                    if (hit.metres < nearestMetres) {
                        nearestMetres = hit.metres;
                        nearest = hit.cell;
                    }
                }
            }
        }
        return new Framing(ROWS * COLUMNS, blocked, Optional.ofNullable(nearest), nearestMetres);
    }

    private record Hit(BlockCell cell, double metres) {
    }

    /** Amanatides–Woo: every cell the ray passes through, in order, until one is occupied. */
    private static Hit march(double x, double y, double z, double dx, double dy, double dz, double range,
            BlockCell camera, Predicate<BlockCell> occupied) {
        int cellX = (int) Math.floor(x);
        int cellY = (int) Math.floor(y);
        int cellZ = (int) Math.floor(z);
        int stepX = dx > 0 ? 1 : dx < 0 ? -1 : 0;
        int stepY = dy > 0 ? 1 : dy < 0 ? -1 : 0;
        int stepZ = dz > 0 ? 1 : dz < 0 ? -1 : 0;
        double deltaX = stepX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double deltaY = stepY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double deltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);
        double nextX = stepX == 0 ? Double.POSITIVE_INFINITY
                : (stepX > 0 ? cellX + 1 - x : x - cellX) * deltaX;
        double nextY = stepY == 0 ? Double.POSITIVE_INFINITY
                : (stepY > 0 ? cellY + 1 - y : y - cellY) * deltaY;
        double nextZ = stepZ == 0 ? Double.POSITIVE_INFINITY
                : (stepZ > 0 ? cellZ + 1 - z : z - cellZ) * deltaZ;
        double travelled = 0.0;
        while (travelled <= range) {
            BlockCell cell = new BlockCell(cellX, cellY, cellZ);
            if (!cell.equals(camera) && occupied.test(cell)) {
                return new Hit(cell, travelled);
            }
            if (nextX <= nextY && nextX <= nextZ) {
                travelled = nextX;
                nextX += deltaX;
                cellX += stepX;
            } else if (nextY <= nextZ) {
                travelled = nextY;
                nextY += deltaY;
                cellY += stepY;
            } else {
                travelled = nextZ;
                nextZ += deltaZ;
                cellZ += stepZ;
            }
        }
        return null;
    }
}
