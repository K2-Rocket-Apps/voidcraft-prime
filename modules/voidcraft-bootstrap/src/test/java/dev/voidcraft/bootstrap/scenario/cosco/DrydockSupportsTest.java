package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The drydock pylons a scenario raises under a capital hull (Issue #337). The Cosco's six are unchanged; the
 * Tempest, let go of on the Cosco's arrangement, slid 8 m, yawed 11° and rested 7° nose-down, so a compact hull
 * takes a wider base. What is asserted is geometry, which a test can hold: every pylon meets the hull and the
 * hull's weight stands inside the base with room.
 */
class DrydockSupportsTest {

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyPylonMeetsABlockOfTheHullAndNothingElseSupportsHer(HullProfile profile) {
        CoscoRaster raster = CoscoRaster.of(profile);
        for (CoscoHull.SupportColumn column : raster.hull.supportColumns()) {
            int x = column.top().x();
            int z = column.top().z();
            int first = Integer.MIN_VALUE;
            for (int y = raster.minY; y < raster.minY + raster.sizeY; y++) {
                if (raster.at(x, y, z) != null) {
                    first = y;
                    break;
                }
            }
            assertEquals(column.top().y() + 1, first, profile + " " + column.bearing() + " pylon at " + x + ", " + z
                    + " meets the first block of the hull above it, with no air between");
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void herWeightStandsInsideTheBaseWithRoom(HullProfile profile) {
        CoscoHull hull = new CoscoHull(profile);
        List<double[]> base = new ArrayList<>();
        for (CoscoHull.SupportColumn column : hull.supportColumns()) {
            base.add(new double[] {column.top().x(), column.top().z()});
        }
        double[] centre = hull.centreOfMass();
        double margin = marginInside(base, centre[0], centre[2]);
        assertTrue(margin > 0.04 * profile.length(), profile + ": her centre of mass is " + margin
                + " m inside the base, against " + 0.04 * profile.length() + " m at least");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = HullProfile.class, names = "COSCO")
    void theCoscosColumnsAreWhatTheyWere(HullProfile profile) {
        List<BlockCell> tops = new CoscoHull(profile).supportColumns().stream()
                .map(CoscoHull.SupportColumn::top).toList();
        assertEquals(List.of(new BlockCell(36, 108, 157), new BlockCell(-37, 108, 157), new BlockCell(-6, 3, 22),
                new BlockCell(5, 3, 22), new BlockCell(-6, 2, 106), new BlockCell(5, 2, 106)), tops);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = HullProfile.class, names = "TEMPEST")
    void aCompactHullStandsOnTheWiderBase(HullProfile profile) {
        List<CoscoHull.SupportColumn> columns = new CoscoHull(profile).supportColumns();
        long saucer = columns.stream().filter(c -> c.bearing().equals("saucer")).count();
        long keel = columns.stream().filter(c -> c.bearing().equals("keel")).count();
        assertEquals(6, saucer, "the Cosco's pair and a square of four on the saucer's own centre");
        assertEquals(8, keel, "the Cosco's two pairs and two more");
        double west = columns.stream().filter(c -> c.bearing().equals("saucer")).mapToInt(c -> c.top().x()).min()
                .orElseThrow();
        double east = columns.stream().filter(c -> c.bearing().equals("saucer")).mapToInt(c -> c.top().x()).max()
                .orElseThrow();
        assertTrue(east - west >= 0.6 * new CoscoShape(profile.length(), profile.tuning()).saucer().radius(),
                "the saucer's columns span " + (east - west) + " m across");
    }

    /** The distance from a point to the nearest edge of the convex hull of a set of points, negative outside. */
    private static double marginInside(List<double[]> points, double px, double pz) {
        List<double[]> hull = convexHull(points);
        double nearest = Double.MAX_VALUE;
        for (int i = 0; i < hull.size(); i++) {
            double[] a = hull.get(i);
            double[] b = hull.get((i + 1) % hull.size());
            double ex = b[0] - a[0];
            double ez = b[1] - a[1];
            double cross = ex * (pz - a[1]) - ez * (px - a[0]);
            nearest = Math.min(nearest, cross / Math.hypot(ex, ez));
        }
        return nearest;
    }

    /** Andrew's monotone chain, counter-clockwise. */
    private static List<double[]> convexHull(List<double[]> points) {
        List<double[]> sorted = new ArrayList<>(points);
        sorted.sort((a, b) -> a[0] != b[0] ? Double.compare(a[0], b[0]) : Double.compare(a[1], b[1]));
        List<double[]> hull = new ArrayList<>();
        for (int pass = 0; pass < 2; pass++) {
            int start = hull.size();
            for (double[] p : sorted) {
                while (hull.size() >= start + 2 && turn(hull.get(hull.size() - 2), hull.get(hull.size() - 1), p) <= 0) {
                    hull.remove(hull.size() - 1);
                }
                hull.add(p);
            }
            hull.remove(hull.size() - 1);
            java.util.Collections.reverse(sorted);
        }
        return hull;
    }

    private static double turn(double[] o, double[] a, double[] b) {
        return (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0]);
    }
}
