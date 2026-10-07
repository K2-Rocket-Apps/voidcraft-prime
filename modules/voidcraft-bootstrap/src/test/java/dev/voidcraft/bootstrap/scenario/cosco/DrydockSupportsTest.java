package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The drydock pylons a scenario raises under a capital hull (Issue #337). Each hull stands on six columns: two under
 * the saucer and four down the keel. The Cosco's are where they always were and she settles level. The Tempest's
 * centre of mass is as high over her keel as the Cosco's over a base a fifth as wide, and on the Cosco's
 * arrangement she rocked or rested pitched by up to 12° and rolled by up to 10° after she was let go; her saucer
 * pylons now stand at 0.45 of the saucer's radius instead of 0.28 and her keel pylons twelve cells out instead of six,
 * and she rested level to a third of a degree, at the moment she was called at rest, in each of three dedicated-server
 * runs (she then slid; see ADR-0110 D9's amendment). (A base of fourteen columns was
 * tried earlier and left her stuck on her pylons under full lift; the six, wider, did not.) What is asserted is
 * geometry, which a test can hold: every pylon meets the hull, the hull's weight stands inside the base with room,
 * and the columns are where they are.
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

    /**
     * Where each hull's six pylons stand: two under the saucer and four down the keel. The Cosco's are what they
     * were before the Tempest; the Tempest's are what ADR-0110 D9 records (a wider base of fourteen was tried and
     * taken out).
     */
    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void theColumnsAreWhatTheyAre(HullProfile profile) {
        List<BlockCell> tops = new CoscoHull(profile).supportColumns().stream()
                .map(CoscoHull.SupportColumn::top).toList();
        List<BlockCell> expected = switch (profile) {
            case COSCO -> List.of(new BlockCell(36, 108, 157), new BlockCell(-37, 108, 157),
                    new BlockCell(-6, 3, 22), new BlockCell(5, 3, 22), new BlockCell(-6, 2, 106),
                    new BlockCell(5, 2, 106));
            case TEMPEST -> List.of(new BlockCell(28, 47, 76), new BlockCell(-29, 47, 76), new BlockCell(-12, 7, 11),
                    new BlockCell(11, 7, 11), new BlockCell(-12, 7, 52), new BlockCell(11, 7, 52));
        };
        assertEquals(expected, tops, profile + " columns");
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
