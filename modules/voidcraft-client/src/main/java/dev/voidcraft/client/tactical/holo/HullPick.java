package dev.voidcraft.client.tactical.holo;

import dev.voidcraft.model.targeting.HullArea;
import java.util.Optional;

/** Perspective-correct picking against the same visible quads and cut height as the target table. */
public final class HullPick {
    private HullPick() {
    }

    public static Optional<HullArea> area(BoxMesh mesh, HoloCam camera, double x, double y, double cut) {
        double[][] p = new double[4][4];
        double nearest = Double.POSITIVE_INFINITY;
        double[] hit = new double[3];
        double[] span = new double[3];
        for (int face = 0; face < mesh.faces(); face++) {
            boolean visible = mesh.centre(face, 1) <= cut;
            for (int v = 0; v < 4; v++) {
                for (int axis = 0; axis < 3; axis++) {
                    span[axis] = Math.max(span[axis], Math.abs(mesh.at(face, v, axis)));
                }
                visible = visible && camera.project(mesh.at(face, v, 0), mesh.at(face, v, 1),
                        mesh.at(face, v, 2), p[v]);
            }
            if (!visible) {
                continue;
            }
            for (int v = 1; v <= 2; v++) {
                double[] a = p[0];
                double[] b = p[v];
                double[] c = p[v + 1];
                double denom = cross(a, b, c[0], c[1]);
                if (Math.abs(denom) < 1e-8) {
                    continue;
                }
                double wa = cross(b, c, x, y) / denom;
                double wb = cross(c, a, x, y) / denom;
                double wc = 1 - wa - wb;
                if (Math.min(wa, Math.min(wb, wc)) < -1e-7) {
                    continue;
                }
                wa /= a[2];
                wb /= b[2];
                wc /= c[2];
                double depth = 1 / (wa + wb + wc);
                if (depth >= nearest) {
                    continue;
                }
                nearest = depth;
                for (int axis = 0; axis < 3; axis++) {
                    hit[axis] = depth * (wa * mesh.at(face, 0, axis) + wb * mesh.at(face, v, axis)
                            + wc * mesh.at(face, v + 1, axis));
                }
            }
        }
        if (!Double.isFinite(nearest)) {
            return Optional.empty();
        }
        int axis = span[0] >= span[2] ? 0 : 2;
        double along = hit[axis] / Math.max(1.0e-6, span[axis]);
        return Optional.of(HullArea.of(along < -1.0 / 3 ? 0 : along > 1.0 / 3 ? 2 : 1, hit[1] >= 0));
    }

    private static double cross(double[] a, double[] b, double x, double y) {
        return (b[0] - a[0]) * (y - a[1]) - (b[1] - a[1]) * (x - a[0]);
    }
}
