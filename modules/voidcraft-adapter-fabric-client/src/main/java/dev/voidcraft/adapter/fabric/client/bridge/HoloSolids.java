package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.client.tactical.holo.BoxMesh;
import dev.voidcraft.client.tactical.holo.HoloRotation;
import dev.voidcraft.client.tactical.holo.HexShell;
import dev.voidcraft.client.tactical.holo.HoloCam;
import java.util.Arrays;
import java.util.List;

/**
 * The Tactical holo console's solids (ADR-0135 Amendment 3): blocky hulls, rings and lines in a scene, and the
 * hex-cell shield shell, projected by a {@link HoloCam} and drawn by a {@link HoloPen}.
 *
 * <p>A hull's faces are culled, sorted far to near and lit on the CPU, then drawn as light: a faint fill and bright
 * edges where the surface turns. That is every renderer's path, a shader pack's included. Render thread only: the
 * scratch arrays are shared.
 */
final class HoloSolids {

    /** No rotation. */
    static final double[] IDENTITY = HoloRotation.IDENTITY;

    /** The light every hull is lit from, a unit vector. */
    private static final double[] LIGHT = {0.3906, 0.7813, -0.4883};

    private static final double[] SCRATCH = new double[4];
    private static final double[] SCRATCH_B = new double[4];
    private static final double[] POINT = new double[3];
    private static long[] order = new long[1024];
    private static double[] corners = new double[1024 * 8];
    private static float[] lights = new float[1024];
    private static final double[] RING_XY = new double[2 * 80];
    private static final double[] CELL_XY = new double[16];

    private HoloSolids() {
    }

    /**
     * How a hull is drawn.
     *
     * @param fill how strongly its faces are filled
     * @param edge how bright its edges are
     * @param width its edges' width, units
     * @param cut faces whose centre lies above this height, in the mesh's own units, are left out: a hull assembling
     *     from the keel up. {@code NaN} draws the whole hull
     * @param flash 0 to 1, how far the whole hull is washed white: a hit
     * @param solid drawn opaque and lit, as a hull in space, instead of as light
     */
    record Look(double fill, double edge, double width, double cut, double flash, boolean solid) {

        static Look holo(double fill, double edge, double width) {
            return new Look(fill, edge, width, Double.NaN, 0.0, false);
        }

        Look cut(double height) {
            return new Look(fill, edge, width, height, flash, solid);
        }

        Look flash(double amount) {
            return new Look(fill, edge, width, cut, amount, solid);
        }
    }

    /**
     * @param yaw the turn about the vertical, radians, from {@code +Z} toward {@code +X}
     * @param pitch the nose's drop, radians
     * @param roll the roll, radians
     * @return the rotation, row by row
     */
    static double[] rotation(double yaw, double pitch, double roll) {
        return HoloRotation.of(yaw, pitch, roll);
    }

    static void apply(double[] m, double x, double y, double z, double[] out) {
        HoloRotation.apply(m, x, y, z, out);
    }

    /** The rotation's inverse applied to a vector: world to ship. */
    static void applyInverse(double[] m, double x, double y, double z, double[] out) {
        HoloRotation.applyInverse(m, x, y, z, out);
    }

    /**
     * Draws a hull.
     *
     * @param pen the pen
     * @param cam the scene's camera
     * @param mesh the hull
     * @param px where its origin stands
     * @param py where its origin stands
     * @param pz where its origin stands
     * @param scale scene units per mesh unit
     * @param rot its rotation
     * @param rgb its colour
     * @param look how it is drawn
     */
    static void mesh(HoloPen pen, HoloCam cam, BoxMesh mesh, double px, double py, double pz, double scale,
            double[] rot, int rgb, Look look) {
        int faces = mesh.faces();
        if (faces == 0) {
            return;
        }
        if (order.length < faces) {
            order = new long[faces];
            corners = new double[faces * 8];
            lights = new float[faces];
        }
        double[][] normals = new double[6][3];
        for (int n = 0; n < 6; n++) {
            apply(rot, BoxMesh.normalComponent(n, 0), BoxMesh.normalComponent(n, 1), BoxMesh.normalComponent(n, 2),
                    normals[n]);
        }
        double ex = cam.eyeX();
        double ey = cam.eyeY();
        double ez = cam.eyeZ();
        boolean cutting = !Double.isNaN(look.cut());
        int shown = 0;
        for (int face = 0; face < faces; face++) {
            if (cutting && mesh.centre(face, 1) > look.cut()) {
                continue;
            }
            double[] normal = normals[mesh.normal(face)];
            apply(rot, mesh.centre(face, 0), mesh.centre(face, 1), mesh.centre(face, 2), POINT);
            double cx = px + POINT[0] * scale;
            double cy = py + POINT[1] * scale;
            double cz = pz + POINT[2] * scale;
            if (normal[0] * (ex - cx) + normal[1] * (ey - cy) + normal[2] * (ez - cz) <= 0.0) {
                continue;
            }
            double depth = 0.0;
            boolean whole = true;
            for (int corner = 0; corner < 4 && whole; corner++) {
                apply(rot, mesh.at(face, corner, 0), mesh.at(face, corner, 1), mesh.at(face, corner, 2), POINT);
                whole = cam.project(px + POINT[0] * scale, py + POINT[1] * scale, pz + POINT[2] * scale, SCRATCH);
                corners[shown * 8 + corner * 2] = SCRATCH[0];
                corners[shown * 8 + corner * 2 + 1] = SCRATCH[1];
                depth += SCRATCH[2];
            }
            if (!whole) {
                continue;
            }
            lights[shown] = (float) (0.3 + 0.7 * Math.max(0.0,
                    normal[0] * LIGHT[0] + normal[1] * LIGHT[1] + normal[2] * LIGHT[2]));
            // The face rides in the key's high bits so the edge mask can be read back after the sort.
            order[shown] = ((long) Float.floatToIntBits((float) depth) << 32) | ((long) face << 12) | shown;
            shown++;
        }
        Arrays.sort(order, 0, shown);
        double flash = Math.max(0.0, Math.min(1.0, look.flash()));
        if (look.solid()) {
            pen.normal();
        } else {
            pen.additive();
        }
        for (int i = shown - 1; i >= 0; i--) {
            int slot = (int) (order[i] & 0xFFF);
            int face = (int) (order[i] >> 12 & 0xFFFFF);
            int at = slot * 8;
            double lit = lights[slot];
            if (look.solid()) {
                pen.quad(corners[at], corners[at + 1], corners[at + 2], corners[at + 3], corners[at + 4],
                        corners[at + 5], corners[at + 6], corners[at + 7], shade(rgb, lit, flash), 1.0);
            } else {
                pen.quad(corners[at], corners[at + 1], corners[at + 2], corners[at + 3], corners[at + 4],
                        corners[at + 5], corners[at + 6], corners[at + 7], rgb, look.fill() * lit + flash * 0.35);
                int ink = flash > 0.1 ? HoloPen.WHITE : rgb;
                double strength = Math.min(1.0, look.edge() * (0.55 + 0.45 * lit) + flash);
                for (int corner = 0; corner < 4; corner++) {
                    if (!mesh.outlined(face, corner)) {
                        continue;
                    }
                    int next = (corner + 1) % 4;
                    pen.line(corners[at + corner * 2], corners[at + corner * 2 + 1], corners[at + next * 2],
                            corners[at + next * 2 + 1], ink, strength, look.width());
                }
            }
        }
    }

    private static int shade(int rgb, double lit, double flash) {
        int r = (int) Math.round(((rgb >> 16 & 0xFF) * lit) * (1 - flash) + 255 * flash);
        int g = (int) Math.round(((rgb >> 8 & 0xFF) * lit) * (1 - flash) + 240 * flash);
        int b = (int) Math.round(((rgb & 0xFF) * lit) * (1 - flash) + 200 * flash);
        return Math.min(255, r) << 16 | Math.min(255, g) << 8 | Math.min(255, b);
    }

    /**
     * A ring, or an arc of one, lying level in the scene.
     *
     * @param from the arc's start, radians from {@code +Z} toward {@code +X}
     * @param to the arc's end
     */
    static void ring(HoloPen pen, HoloCam cam, double cx, double cy, double cz, double r, double from, double to,
            int rgb, double strength, double width) {
        int steps = Math.max(6, (int) Math.ceil(Math.abs(to - from) / (2 * Math.PI) * 64));
        boolean had = false;
        double lastX = 0;
        double lastY = 0;
        for (int i = 0; i <= steps; i++) {
            double angle = from + (to - from) * i / steps;
            boolean ok = cam.project(cx + Math.sin(angle) * r, cy, cz + Math.cos(angle) * r, SCRATCH);
            if (ok && had) {
                pen.line(lastX, lastY, SCRATCH[0], SCRATCH[1], rgb, strength, width);
            }
            had = ok;
            lastX = SCRATCH[0];
            lastY = SCRATCH[1];
        }
    }

    /** A whole level ring. */
    static void ring(HoloPen pen, HoloCam cam, double cx, double cy, double cz, double r, int rgb, double strength,
            double width) {
        ring(pen, cam, cx, cy, cz, r, 0.0, 2 * Math.PI, rgb, strength, width);
    }

    /** A line between two points of the scene. */
    static boolean segment(HoloPen pen, HoloCam cam, double ax, double ay, double az, double bx, double by,
            double bz, int rgb, double strength, double width) {
        if (!cam.project(ax, ay, az, SCRATCH) || !cam.project(bx, by, bz, SCRATCH_B)) {
            return false;
        }
        pen.line(SCRATCH[0], SCRATCH[1], SCRATCH_B[0], SCRATCH_B[1], rgb, strength, width);
        return true;
    }

    /** A drifting dashed line between two points of the scene. */
    static void dashed(HoloPen pen, HoloCam cam, double ax, double ay, double az, double bx, double by, double bz,
            int rgb, double strength, double phase) {
        if (cam.project(ax, ay, az, SCRATCH) && cam.project(bx, by, bz, SCRATCH_B)) {
            pen.dashed(SCRATCH[0], SCRATCH[1], SCRATCH_B[0], SCRATCH_B[1], rgb, strength, 5.0, phase);
        }
    }

    /**
     * One wave crossing a shell from where it was struck.
     *
     * @param dx the strike's direction from the shell's middle, in the shell's own frame, a unit vector
     * @param dy the strike's direction
     * @param dz the strike's direction
     * @param atMs when it struck
     * @param strength how hard, about 1
     */
    record Ripple(double dx, double dy, double dz, long atMs, double strength) {

        /** How long a wave shows. */
        static final long LIFE_MS = 1_600;
    }

    /**
     * How a shell is drawn.
     *
     * @param rgb its colour
     * @param base how bright its cells are at the rim
     * @param faces each face's charge, 0 to 1, in {@code ShieldRegion}'s order; null draws every face alike. A face at
     *     0 is drawn holed and red
     * @param window a face with an aperture open in it, or -1
     * @param ripples the waves crossing it
     * @param nowMs the frame's time
     * @param width its lines' width
     */
    record ShellLook(int rgb, double base, double[] faces, int window, List<Ripple> ripples, long nowMs,
            double width) {
    }

    private static final double[][] FACE_AXES = {{0, 0, 1}, {0, 0, -1}, {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}};

    /**
     * The shell that holds a hull: centred on the hull's own bounds as it is turned, and grown until every corner of
     * the hull is inside it with a margin, so no part of a tall or long hull ever pokes through its shield.
     *
     * @param mesh the hull
     * @param rot how it is turned, as drawn
     * @param scale how it is scaled, as drawn
     * @param margin how far outside the hull the shell stands, in the drawing's units
     * @return {@code {cx, cy, cz, rx, ry, rz}}: the shell's centre from the hull's origin, and its three radii
     */
    static double[] enclosing(BoxMesh mesh, double[] rot, double scale, double margin) {
        // The answer only changes with the hull, its turn and its scale: kept for the last one asked.
        if (mesh == fitMesh && java.util.Arrays.equals(rot, fitRot) && scale == fitScale && margin == fitMargin) {
            return fitShell;
        }
        double[] shell = enclose(mesh, rot, scale, margin);
        fitMesh = mesh;
        fitRot = rot.clone();
        fitScale = scale;
        fitMargin = margin;
        fitShell = shell;
        return shell;
    }

    private static BoxMesh fitMesh;
    private static double[] fitRot;
    private static double fitScale;
    private static double fitMargin;
    private static double[] fitShell;

    private static double[] enclose(BoxMesh mesh, double[] rot, double scale, double margin) {
        double[] low = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE};
        double[] high = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        double[] at = new double[3];
        int faces = mesh.faces();
        for (int face = 0; face < faces; face++) {
            for (int corner = 0; corner < 4; corner++) {
                apply(rot, mesh.at(face, corner, 0) * scale, mesh.at(face, corner, 1) * scale,
                        mesh.at(face, corner, 2) * scale, at);
                for (int axis = 0; axis < 3; axis++) {
                    low[axis] = Math.min(low[axis], at[axis]);
                    high[axis] = Math.max(high[axis], at[axis]);
                }
            }
        }
        if (faces == 0) {
            return new double[] {0, 0, 0, scale, scale, scale};
        }
        double[] shell = new double[6];
        for (int axis = 0; axis < 3; axis++) {
            shell[axis] = (low[axis] + high[axis]) / 2.0;
            shell[3 + axis] = (high[axis] - low[axis]) / 2.0 * 1.2 + margin;
        }
        // Grow it, keeping its shape, until the farthest corner is inside.
        double reach = 0.0;
        for (int face = 0; face < faces; face++) {
            for (int corner = 0; corner < 4; corner++) {
                apply(rot, mesh.at(face, corner, 0) * scale, mesh.at(face, corner, 1) * scale,
                        mesh.at(face, corner, 2) * scale, at);
                double sum = 0.0;
                for (int axis = 0; axis < 3; axis++) {
                    double d = (at[axis] - shell[axis]) / shell[3 + axis];
                    sum += d * d;
                }
                reach = Math.max(reach, Math.sqrt(sum));
            }
        }
        if (reach > 1.0) {
            for (int axis = 0; axis < 3; axis++) {
                shell[3 + axis] = shell[3 + axis] * reach + margin * 0.5;
            }
        }
        return shell;
    }

    /**
     * Draws a hex-cell shell: an ellipsoid of cells, brightest at its rim, with waves crossing it.
     *
     * @param rx its half-width
     * @param ry its half-height
     * @param rz its half-length
     */
    static void shell(HoloPen pen, HoloCam cam, double px, double py, double pz, double rx, double ry, double rz,
            double[] rot, List<HexShell.Cell> cells, ShellLook look) {
        if (!cam.project(px, py, pz, SCRATCH)) {
            return;
        }
        double middle = SCRATCH[2];
        double reach = Math.max(rx, Math.max(ry, rz));
        pen.additive();
        for (HexShell.Cell cell : cells) {
            double[] d = cell.direction();
            apply(rot, d[0] * rx, d[1] * ry, d[2] * rz, POINT);
            if (!cam.project(px + POINT[0], py + POINT[1], pz + POINT[2], SCRATCH)) {
                continue;
            }
            double toward = Math.max(-1.0, Math.min(1.0, (middle - SCRATCH[2]) / reach));
            boolean front = toward > 0.0;
            double rim = 1.0 - Math.abs(toward);
            int rgb = look.rgb();
            double strength = look.base() * (0.22 + 0.78 * rim * rim) * (front ? 1.0 : 0.32);
            boolean down = false;
            if (look.faces() != null) {
                double charge = look.faces()[cell.face()];
                double[] axis = FACE_AXES[cell.face()];
                if (look.window() == cell.face() && d[0] * axis[0] + d[1] * axis[1] + d[2] * axis[2] > 0.9) {
                    continue;
                }
                if (charge <= 0.0) {
                    if (cell.jitter() > 0.16) {
                        continue;
                    }
                    rgb = HoloPen.RED;
                    strength = 0.5 * (front ? 1.0 : 0.4);
                    down = true;
                } else {
                    strength *= 0.22 + 0.78 * Math.min(1.0, charge);
                }
            }
            double wave = 0.0;
            for (Ripple ripple : look.ripples()) {
                long age = look.nowMs() - ripple.atMs();
                if (age < 0 || age > Ripple.LIFE_MS) {
                    continue;
                }
                double seconds = age / 1000.0;
                double angle = Math.acos(Math.max(-1.0, Math.min(1.0,
                        d[0] * ripple.dx() + d[1] * ripple.dy() + d[2] * ripple.dz())));
                double off = (angle - seconds * 2.3) / 0.2;
                wave += Math.exp(-off * off) * (1.0 - seconds / 1.6) * ripple.strength();
            }
            if (strength < 0.012 && wave < 0.02) {
                continue;
            }
            double[][] ring = cell.corners();
            int count = Math.min(ring.length, CELL_XY.length / 2);
            boolean whole = true;
            for (int i = 0; i < count && whole; i++) {
                apply(rot, ring[i][0] * rx, ring[i][1] * ry, ring[i][2] * rz, POINT);
                whole = cam.project(px + POINT[0], py + POINT[1], pz + POINT[2], SCRATCH_B);
                CELL_XY[i * 2] = SCRATCH_B[0];
                CELL_XY[i * 2 + 1] = SCRATCH_B[1];
            }
            if (!whole) {
                continue;
            }
            if (wave > 0.03) {
                pen.polygon(CELL_XY, count, HoloPen.WHITE, wave * (front ? 0.42 : 0.15));
            }
            if (down && front) {
                pen.polygon(CELL_XY, count, HoloPen.RED, 0.12);
            }
            double lit = Math.min(1.0, strength + wave * 0.8);
            for (int i = 0; i < count; i++) {
                int j = (i + 1) % count;
                pen.hair(CELL_XY[i * 2], CELL_XY[i * 2 + 1], CELL_XY[j * 2], CELL_XY[j * 2 + 1], rgb, lit);
            }
        }
    }

    /**
     * A contact's mark by its disclosed relation: a triangle for hostile or suspect, a square for friendly, a diamond
     * for neutral, a circle when no relation was disclosed.
     *
     * @param shape 0 hostile, 1 friendly, 2 neutral, 3 unknown
     */
    static void glyph(HoloPen pen, double x, double y, double r, int shape, int rgb, double strength) {
        switch (shape) {
            case 0 -> {
                pen.line(x, y - r, x + r * 0.9, y + r * 0.75, rgb, strength);
                pen.line(x + r * 0.9, y + r * 0.75, x - r * 0.9, y + r * 0.75, rgb, strength);
                pen.line(x - r * 0.9, y + r * 0.75, x, y - r, rgb, strength);
            }
            case 1 -> {
                double h = r * 0.8;
                pen.line(x - h, y - h, x + h, y - h, rgb, strength);
                pen.line(x + h, y - h, x + h, y + h, rgb, strength);
                pen.line(x + h, y + h, x - h, y + h, rgb, strength);
                pen.line(x - h, y + h, x - h, y - h, rgb, strength);
            }
            case 2 -> {
                pen.line(x, y - r, x + r, y, rgb, strength);
                pen.line(x + r, y, x, y + r, rgb, strength);
                pen.line(x, y + r, x - r, y, rgb, strength);
                pen.line(x - r, y, x, y - r, rgb, strength);
            }
            default -> pen.ring(x, y, r * 0.9, rgb, strength, Math.max(pen.px, 0.7));
        }
    }
}
