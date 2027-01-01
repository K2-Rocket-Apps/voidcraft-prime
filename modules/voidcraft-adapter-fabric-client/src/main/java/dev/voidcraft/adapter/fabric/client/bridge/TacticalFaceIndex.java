package dev.voidcraft.adapter.fabric.client.bridge;

import java.util.Arrays;

/** Addresses the exposed faces of one Tactical grid by cell. Never indexes hidden interior blocks. */
final class TacticalFaceIndex {
    private final double unit, x0, y0, z0;
    private final long[] faces;

    TacticalFaceIndex(int count, double unit, double[] bound) {
        this.unit = unit;
        x0 = bound[0];
        y0 = bound[1];
        z0 = bound[2];
        faces = new long[count];
    }

    // The close-up mesh has at most 160 cells per axis. Leave the low word for the face number.
    private static long address(int x, int y, int z) {
        return ((long) x << 48) | ((long) y << 40) | ((long) z << 32);
    }

    void add(int face, double x, double y, double z) {
        faces[face] = address((int) Math.floor((x + x0) / unit), (int) Math.floor((y + y0) / unit),
                (int) Math.floor((z + z0) / unit)) | face;
    }

    void finish() {
        Arrays.sort(faces);
    }

    void paint(int[] materials, double x, double y, double z, int colour) {
        // A marker on a sampled grid boundary can colour both neighbours, just as a half-cell test does.
        double u = (x + x0) / unit, v = (y + y0) / unit, w = (z + z0) / unit;
        for (int i = (int) Math.floor(u - .01); i <= u + .01; i++) {
            for (int j = (int) Math.floor(v - .01); j <= v + .01; j++) {
                for (int k = (int) Math.floor(w - .01); k <= w + .01; k++) {
                    if (i < 0 || j < 0 || k < 0 || i >= 160 || j >= 160 || k >= 160) {
                        continue;
                    }
                    long base = address(i, j, k);
                    int first = Arrays.binarySearch(faces, base);
                    for (int pos = first < 0 ? ~first : first;
                            pos < faces.length && (faces[pos] >>> 32) == (base >>> 32); pos++) {
                        materials[(int) faces[pos]] = colour;
                    }
                }
            }
        }
    }
}
