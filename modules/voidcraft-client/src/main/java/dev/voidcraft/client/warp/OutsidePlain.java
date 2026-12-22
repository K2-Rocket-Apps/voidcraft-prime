package dev.voidcraft.client.warp;

import static dev.voidcraft.client.warp.WarpScript.clamp;
import static dev.voidcraft.client.warp.WarpScript.lerp;
import static dev.voidcraft.client.warp.WarpScript.smooth;

import dev.voidcraft.client.warp.WarpOutsideConductor.Card;
import dev.voidcraft.client.warp.WarpOutsideConductor.Frame;

/**
 * A ship going to warp drawn with nothing but coloured faces (Issue #43, Boreshot): for a shader pack, which owns the
 * frame, and for a driver that refuses the shaders. The same blocks in the same places as {@code warp_cubes}'s coarse
 * cage and the same shapes of light as {@code warp_cards}, without their fine light: no cut edges, no glow in depth. It
 * names no Minecraft type, makes no object for a frame, and writes at most what it is allowed.
 */
public final class OutsidePlain {

    /** The most faces of all pictures together in one view. */
    public static final int MAX_FACES = 6_000;

    /** Where a face's corners go, four at a time. */
    public interface Faces {

        /**
         * One corner.
         *
         * @param x metres from the camera along the world's x
         * @param y the same
         * @param z the same
         * @param red 0 to 1, as shown
         * @param green the same
         * @param blue the same
         * @param alpha the same
         */
        void corner(double x, double y, double z, float red, float green, float blue, float alpha);
    }

    private final double[] at = new double[3];
    private final double[] middle = new double[3];
    private final double[] half = new double[3];
    private final float[] rgb = new float[3];
    private Faces to;
    private int left;

    /**
     * Writes the blocks: opaque, one layer of every collar and some grit, three faces at most each.
     *
     * @param frame the picture
     * @param view how it lies in this view
     * @param allowed the most faces
     * @param faces where they go
     * @return how many it wrote
     */
    public int blocks(Frame frame, OutsideView view, int allowed, Faces faces) {
        to = faces;
        left = allowed;
        if (frame.fade <= 0 || frame.built <= 0) {
            return 0;
        }
        for (int number = 0; number < OutsideCubes.COUNT && left >= 3; number++) {
            if (OutsideCubes.coarse(number)) {
                block(frame, view, number);
            }
        }
        return allowed - left;
    }

    private static int hash(int a, int b) {
        int h = a * 0x8da6b343 ^ b * 0xd8163841;
        h ^= h >>> 15;
        h *= 0x2c1b3c6d;
        h ^= h >>> 12;
        h *= 0x297a2d39;
        return h ^ h >>> 15;
    }

    private static double part(int h, int shift) {
        return (h >>> shift & 255) / 255.0;
    }

    private static double out(double x) {
        double y = 1 - clamp(x);
        return 1 - y * y * y;
    }

    /** {@code warp_cubes}' own path of one block, without its tumbling. */
    private void block(Frame frame, OutsideView view, int number) {
        int c = number / OutsideCubes.PER;
        int n = number % OutsideCubes.PER;
        int h = hash(number, 1);
        int h2 = hash(number, 2);
        int h3 = hash(number, 3);
        boolean loose = c >= OutsideCubes.RINGS;
        boolean comes = frame.arriving > .5;
        double beam = frame.size[0];
        double length = frame.size[2];
        double s = beam * .215;
        double reach = s * 7.5;
        double x;
        double y;
        double z;
        double order = 0;
        int step = -1;
        if (loose) {
            if (frame.calm > .5 || comes && frame.seconds <= 0) {
                return;
            }
            x = (part(h2, 0) - .5) * 2;
            y = (part(h2, 8) - .5) * 2;
            double out = reach * (.35 + .8 * part(h2, 16)) / Math.max(Math.max(Math.abs(x), Math.abs(y)), .2);
            x *= out;
            y *= out;
            z = length * (comes ? lerp(.6, 1.3, part(h2, 24)) : lerp(-1.2, 3.2, part(h2, 24)));
            double g = part(h3, 0);
            double size = s * (.05 + .3 * g * g * g);
            half[0] = size;
            half[1] = size;
            half[2] = size * (1 + part(h3, 8));
        } else {
            int side = n / 15;
            int i = n % 15;
            step = (i + c * 2) % 15;
            boolean lamp = step == 3 || step == 4;
            if (!lamp && (comes ? c >= 8 : c > 1 && part(h2, 26) < .1)
                    || !lamp && frame.distress > .5 && part(h3, 24) < .24) {
                return;
            }
            double along = (i - 7) * s + s * .5;
            double from = reach + s * (.5 + (h >>> 9 & 3) * .25);
            double size = s * .47 * (.78 + .24 * part(h3, 16));
            half[0] = size;
            half[1] = size;
            half[2] = size * (1 + (h >>> 4 & 3) * .5);
            z = length * (comes ? -4.3 + c * .36
                    : c < 3 ? -1.06 + c * 1.06 : 1.06 + (c - 2) * .55 + (c - 2) * (c - 2) * .115)
                    + ((h >>> 14 & 3) - 1.5) * s * .22;
            if (frame.distress > .5) {
                from += (part(h2, 0) - .5) * s * 1.6;
                along += (part(h2, 8) - .5) * s * .8;
                z += (part(h2, 16) - .5) * s * 3;
            }
            x = side == 0 ? from : side == 1 ? -along : side == 2 ? -from : along;
            y = side == 0 ? along : side == 1 ? from : side == 2 ? -along : -from;
            order = .6 * c / OutsideCubes.RINGS + .34 * part(h, 20);
        }
        double b = out((frame.built - order) / .07);
        double size = b * frame.fade;
        double spread = lerp(2 + 1.4 * part(h2, 4), 1, b);
        x *= spread;
        y *= spread;
        z -= (1 - b) * length * (.25 + .5 * part(h2, 12));
        double turn = 0;
        if (!loose) {
            double o = c % 3 * .2;
            double lock = out(frame.locked - o) * .34 + out(frame.locked - 1 - o) * .33
                    + out(frame.locked - 2 - o) * .33;
            turn = .105 * c * (comes ? -1 : 1) + (1 - lock) * .55 * ((c & 1) == 0 ? 1 : -1) * (1 - frame.calm);
            double close = lerp(1.1, 1, lock);
            double cos = Math.cos(turn) * close;
            double sin = Math.sin(turn) * close;
            double turned = cos * x - sin * y;
            y = sin * x + cos * y;
            x = turned;
        }
        double since = frame.seconds - Math.max(z + length * (comes ? 4 : 1), 0) / (length * (comes ? 32 : 26))
                - (loose ? .02 : 0);
        double heat = 0;
        if (since > 0 && frame.calm > .5) {
            double open = 1 + .1 * out(since / 3);
            x *= open;
            y *= open;
            size *= 1 - smooth(.4, 2.6, since - .8 * part(h3, 4));
            heat = .45 * Math.exp(-since * 1.2);
        } else if (since > 0) {
            double drag = 1.2 + part(h3, 12);
            double go = (1 - Math.exp(-since * drag)) / drag;
            double off = Math.max(Math.hypot(x, y), 1);
            double v = beam * (.7 + 5.5 * Math.pow(part(h2, 0), 3)) * go / off;
            x += x * v + (part(h2, 16) - .5) * beam * 1.5 * go;
            y += y * v + (part(h2, 24) - .5) * beam * 1.5 * go;
            z += beam * ((comes ? 1.6 : 1.2) + (comes ? 12 : 9) * Math.pow(part(h2, 8), 3)) * go;
            heat = Math.exp(-since * (.38 + .75 * part(h3, 24)));
            size *= 1 - smooth(2.2, 5.6, since + 2.2 * part(h3, 4));
            size *= loose ? 1 : lerp(1, .28 + .72 * Math.pow(part(h2, 20), 3), out(since * 5));
        } else if (loose) {
            size *= smooth(-2.9, -.6, frame.seconds);
        }
        if (!(size > .01)) {
            return;
        }
        boolean lit = (step == 3 || step == 4) && since <= 0;
        middle[0] = x;
        middle[1] = y;
        middle[2] = z;
        for (int i = 0; i < 3; i++) {
            half[i] *= size;
        }
        double away = Math.max(Math.hypot(x, y), 1);
        double cos = Math.cos(turn);
        double sin = Math.sin(turn);
        for (int face = 0; face < 6; face++) {
            int axis = face / 2;
            double sign = (face & 1) == 0 ? -1 : 1;
            double nx = axis == 0 ? cos * sign : axis == 1 ? -sin * sign : 0;
            double ny = axis == 0 ? sin * sign : axis == 1 ? cos * sign : 0;
            double nz = axis == 2 ? sign : 0;
            double toward = nx * (view.eye[0] - x) + ny * (view.eye[1] - y) + nz * (view.eye[2] - z);
            if (toward <= half[axis]) {
                continue;
            }
            shade(frame, view, nx, ny, nz, Math.max(0, -(nx * x + ny * y) / away), heat, lit);
            left--;
            for (int i = 0; i < 4; i++) {
                double u = i == 1 || i == 2 ? 1 : -1;
                double v = i >= 2 ? 1 : -1;
                double ox = (axis == 0 ? sign : axis == 1 ? v : u) * half[0];
                double oy = (axis == 1 ? sign : axis == 2 ? v : u) * half[1];
                double oz = (axis == 2 ? sign : axis == 0 ? v : u) * half[2];
                view.place(x + cos * ox - sin * oy, y + sin * ox + cos * oy, z + oz, at);
                to.corner(at[0], at[1], at[2], rgb[0], rgb[1], rgb[2], 1);
            }
        }
    }

    private void shade(Frame frame, OutsideView view, double nx, double ny, double nz, double inward, double heat,
            boolean lit) {
        double sun = Math.max(0, nx * view.sun[0] + ny * view.sun[1] + nz * view.sun[2]);
        double glow = frame.glow * inward * .22 + (lit ? frame.glow * .9 : 0);
        double door = Math.max(0, frame.door[0] > 0 ? nz : -nz) * frame.door[2] * .08;
        double hot = heat * heat * 1.6;
        for (int c = 0; c < 3; c++) {
            double light = .004 + .05 * sun + frame.grooves[c] * (glow + hot)
                    + frame.shotColour[c] * (door + frame.shot * inward * .5);
            rgb[c] = (float) Math.pow(clamp(light / (1 + light * .5)), 1 / 2.2);
        }
    }

    /**
     * Writes the shapes of light, to be added to what is behind them.
     *
     * @param frame the picture
     * @param view how it lies in this view
     * @param allowed the most faces
     * @param faces where they go
     * @return how many it wrote
     */
    public int light(Frame frame, OutsideView view, int allowed, Faces faces) {
        to = faces;
        left = allowed;
        for (int i = 0; i < frame.cardCount; i++) {
            Card card = frame.cards[i];
            for (int c = 0; c < 3; c++) {
                rgb[c] = (float) Math.pow(clamp(card.colour[c]), 1 / 2.2);
            }
            double strength = card.amounts[0];
            switch (card.kind) {
                case Card.BEAM -> beam(view, card, strength);
                case Card.BLAST -> ring(view, card, .72, .82, 1, strength * .5);
                case Card.GLARE -> glare(view, card, strength * .5);
                default -> {
                    // The door: its light, and its hard square rim.
                    square(view, card, .62, strength * .45);
                    ring(view, card, .58, .62, .66, card.amounts[1] * .8);
                }
            }
        }
        return allowed - left;
    }

    /** Two boxes in one another, their four long sides, bright in the middle and dark at both ends. */
    private void beam(OutsideView view, Card card, double strength) {
        for (int box = 0; box < 2; box++) {
            double wide = box == 0 ? .35 : .7;
            float alpha = (float) clamp(strength * (box == 0 ? .4 : .12));
            for (int side = 0; side < 4 && alpha > 0; side++) {
                for (int piece = 0; piece < 3 && take(); piece++) {
                    double from = piece == 0 ? 0 : piece == 1 ? .2 : .8;
                    double to1 = piece == 0 ? .2 : piece == 1 ? .8 : 1;
                    along(view, card, side, wide, from, piece == 0 ? 0 : alpha, false);
                    along(view, card, side, wide, to1, piece == 2 ? 0 : alpha, true);
                }
            }
        }
    }

    private void along(OutsideView view, Card card, int side, double wide, double z, float alpha, boolean back) {
        for (int i = 0; i < 2; i++) {
            int corner = side + (back ? 1 - i : i) & 3;
            double x = corner == 0 || corner == 3 ? -wide : wide;
            double y = corner < 2 ? -wide : wide;
            put(view, lerp(card.from[0], card.to[0], x * .5 + .5), lerp(card.from[1], card.to[1], y * .5 + .5),
                    lerp(card.from[2], card.to[2], z), alpha);
        }
    }

    /** A square ring across the axis, dark at its inner edge and its outer one. */
    private void ring(OutsideView view, Card card, double inner, double bright, double outer, double strength) {
        float alpha = (float) clamp(strength);
        for (int side = 0; side < 4 && alpha > 0; side++) {
            if (take()) {
                edge(view, card, side, inner, 0, false);
                edge(view, card, side, bright, alpha, true);
            }
            if (take()) {
                edge(view, card, side, bright, alpha, false);
                edge(view, card, side, outer, 0, true);
            }
        }
    }

    private void edge(OutsideView view, Card card, int side, double at1, float alpha, boolean back) {
        for (int i = 0; i < 2; i++) {
            int corner = side + (back ? 1 - i : i) & 3;
            put(view, card.from[0] + card.to[0] * (corner == 0 || corner == 3 ? -at1 : at1),
                    card.from[1] + card.to[1] * (corner < 2 ? -at1 : at1), card.from[2], alpha);
        }
    }

    private void square(OutsideView view, Card card, double wide, double strength) {
        float alpha = (float) clamp(strength);
        for (int side = 0; side < 4 && alpha > 0 && take(); side++) {
            put(view, card.from[0], card.from[1], card.from[2], alpha);
            put(view, card.from[0], card.from[1], card.from[2], alpha);
            edge(view, card, side, wide, alpha * .4f, false);
        }
    }

    /** Four faces from a bright middle to a dark edge, facing the eye. */
    private void glare(OutsideView view, Card card, double strength) {
        float alpha = (float) clamp(strength);
        double wide = card.to[0] * .5;
        for (int side = 0; side < 4 && alpha > 0 && take(); side++) {
            put(view, card.from[0], card.from[1], card.from[2], alpha);
            put(view, card.from[0], card.from[1], card.from[2], alpha);
            for (int i = 0; i < 2; i++) {
                int corner = side + i & 3;
                double u = corner == 0 || corner == 3 ? -wide : wide;
                double v = corner < 2 ? -wide : wide;
                put(view, card.from[0] + view.right[0] * u + view.up[0] * v,
                        card.from[1] + view.right[1] * u + view.up[1] * v,
                        card.from[2] + view.right[2] * u + view.up[2] * v, 0);
            }
        }
    }

    private boolean take() {
        if (left <= 0) {
            return false;
        }
        left--;
        return true;
    }

    private void put(OutsideView view, double x, double y, double z, float alpha) {
        view.place(x, y, z, at);
        to.corner(at[0], at[1], at[2], rgb[0], rgb[1], rgb[2], alpha);
    }
}
