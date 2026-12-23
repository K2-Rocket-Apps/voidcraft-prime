package dev.voidcraft.client.warp;

import static dev.voidcraft.client.warp.WarpScript.clamp;
import static dev.voidcraft.client.warp.WarpScript.lerp;
import static dev.voidcraft.client.warp.WarpScript.smooth;

import dev.voidcraft.client.warp.WarpOutsideConductor.Card;
import dev.voidcraft.client.warp.WarpOutsideConductor.Frame;

/**
 * A ship going to warp drawn with nothing but coloured faces (Issue #43, Boreshot): for a shader pack, which owns the
 * frame, and for a driver that refuses the shaders. The same blocks in the same places as {@code warp_cubes}'s coarse
 * cage, in the same colours from corner to corner, and the same shapes of light as {@code warp_cards}, without their
 * fine light: no cut edges, no glow in depth. It names no Minecraft type, makes no object for a frame, and writes at
 * most what it is allowed.
 */
public final class OutsidePlain {

    /** The most faces of all pictures together in one view. */
    public static final int MAX_FACES = 6_000;

    /** What the night adds to the shot's light on the glass. */
    private static final double[] SKY = {.55, .62, .80};

    /**
     * What the picture's alpha becomes where a block of this is drawn: 0 tells the space sunlight pass that it is lit
     * already, as {@code warp_cubes} does. A shader pack turns that pass off, and may throw away what has no alpha.
     */
    public static float blockAlpha(boolean shaderPack) {
        return shaderPack ? 1 : 0;
    }

    /**
     * Whether a block writes how deep it is. A shader pack lays its fog over everything that does, and past the view
     * distance that is all fog; what writes nothing it leaves alone, as it does the light. Then the farthest block has
     * to be drawn first ({@link FarFirst}).
     */
    public static boolean blockDepth(boolean shaderPack) {
        return !shaderPack;
    }

    /** How many squares of light one front has: two fronts, the door, the shot and the glares keep within 240 faces. */
    private static final int CHIPS = 60;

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
    private final double[] half = new double[3];
    /** The way a block's three edges point and how long half of each is, one after the other. */
    private final double[] edges = new double[9];
    private final double[] axis = new double[3];
    private final double[] base = new double[3];
    private final double[] struck = new double[3];
    private final float[] rgb = new float[3];
    private double near;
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

    /** {@code warp_cubes}' own path of one block. */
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
        double drawn = 0;
        double angle = (1 - b) * (1.5 + 3 * part(h3, 8));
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
            double flies = (comes ? 1.6 : 1.2) + (comes ? 12 : 9) * Math.pow(part(h2, 8), 3);
            z += beam * flies * go;
            drawn = Math.exp(-since * 5) * flies * .35;
            angle += (1 + 5 * part(h3, 20)) * (1 - Math.exp(-since * .7)) / .7 * smooth(0, .5, since);
            heat = Math.exp(-since * (.38 + .75 * part(h3, 24)));
            size *= 1 - smooth(2.2, 5.6, since + 2.2 * part(h3, 4));
            size *= loose ? 1 : lerp(1, .28 + .72 * Math.pow(part(h2, 20), 3), out(since * 5));
        } else if (loose) {
            // An arrival's grit is only seen once the shot has reached it.
            size *= comes ? 0 : smooth(-2.9, -.6, frame.seconds);
        }
        if (!(size > .01)) {
            return;
        }
        boolean lit = (step == 3 || step == 4) && since <= 0;
        for (int i = 0; i < 3; i++) {
            half[i] *= size;
        }
        turn(turn, angle, h3, 1 + drawn);
        double away = Math.max(Math.hypot(x, y), 1);
        light(frame, away, heat, heat * (.45 + .55 * part(h2, 28)));
        for (int face = 0; face < 6; face++) {
            int out = face / 2 * 3;
            int u = (out + 3) % 9;
            int v = (out + 6) % 9;
            double sign = (face & 1) == 0 ? -1 : 1;
            // Straight out of the face, whatever the shot has drawn it into.
            double nx = sign * (edges[u + 1] * edges[v + 2] - edges[u + 2] * edges[v + 1]);
            double ny = sign * (edges[u + 2] * edges[v] - edges[u] * edges[v + 2]);
            double nz = sign * (edges[u] * edges[v + 1] - edges[u + 1] * edges[v]);
            double toward = nx * (view.eye[0] - x - sign * edges[out]) + ny * (view.eye[1] - y - sign * edges[out + 1])
                    + nz * (view.eye[2] - z - sign * edges[out + 2]);
            if (toward <= 0) {
                continue;
            }
            double one = 1 / Math.max(Math.sqrt(nx * nx + ny * ny + nz * nz), 1e-12);
            shade(frame, view, nx * one, ny * one, nz * one, Math.max(0, -(nx * x + ny * y) * one / away), lit);
            left--;
            for (int i = 0; i < 4; i++) {
                double du = i == 1 || i == 2 ? 1 : -1;
                double dv = i >= 2 ? 1 : -1;
                view.place(x + sign * edges[out] + du * edges[u] + dv * edges[v],
                        y + sign * edges[out + 1] + du * edges[u + 1] + dv * edges[v + 1],
                        z + sign * edges[out + 2] + du * edges[u + 2] + dv * edges[v + 2], at);
                double side = out == 0 ? sign : u == 0 ? du : dv;
                double along = out == 6 ? sign : u == 6 ? du : dv;
                shown(Math.pow(clamp(.5 - .5 * (along * .8 + side * .35)), 2.5));
                to.corner(at[0], at[1], at[2], rgb[0], rgb[1], rgb[2], 1);
            }
        }
    }

    /** Points a block's {@link #edges}: turned with its collar, tumbled about an axis of its own, then drawn out. */
    private void turn(double turn, double angle, int h3, double drawn) {
        axis[0] = .3 + part(h3, 0);
        axis[1] = part(h3, 8) - .5;
        axis[2] = part(h3, 16) - .2;
        double one = 1 / Math.sqrt(axis[0] * axis[0] + axis[1] * axis[1] + axis[2] * axis[2]);
        for (int i = 0; i < 3; i++) {
            axis[i] *= one;
        }
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        for (int i = 0; i < 3; i++) {
            double x = i == 0 ? Math.cos(turn) : i == 1 ? -Math.sin(turn) : 0;
            double y = i == 0 ? Math.sin(turn) : i == 1 ? Math.cos(turn) : 0;
            double z = i == 2 ? 1 : 0;
            double dot = (axis[0] * x + axis[1] * y + axis[2] * z) * (1 - cos);
            edges[i * 3] = half[i] * (x * cos + (axis[1] * z - axis[2] * y) * sin + axis[0] * dot);
            edges[i * 3 + 1] = half[i] * (y * cos + (axis[2] * x - axis[0] * z) * sin + axis[1] * dot);
            edges[i * 3 + 2] = half[i] * (z * cos + (axis[0] * y - axis[1] * x) * sin + axis[2] * dot) * drawn;
        }
    }

    /**
     * What a struck block glows with, on the side that was hit: white, gold, ember, black, and last a little of the
     * glass's own light. A small one glows all through, a large one mostly at its edges, which are not drawn here.
     */
    private void light(Frame frame, double away, double heat, double hot) {
        double beam = frame.size[0];
        double small = smooth(beam * .13, beam * .03, Math.min(half[0], half[2]));
        double gold = smooth(.4, 1, hot);
        double much = 1.9 * smooth(.42, .95, hot) + 2.2 * Math.max(small, .6) * smooth(.1, .55, hot);
        double cooled = .3 * smooth(0, .1, heat) * smooth(.62, .22, heat);
        for (int c = 0; c < 3; c++) {
            double metal = frame.grooves[c];
            struck[c] = lerp(metal * metal * metal * 1.5, lerp(frame.shotColour[c], 1, .45), gold) * much
                    + frame.cooled[c] * cooled;
        }
        near = 4 * beam * beam / (2 * beam * beam + away * away);
    }

    /** The light that falls on a whole face, as {@code warp_cubes} has it. */
    private void shade(Frame frame, OutsideView view, double nx, double ny, double nz, double inward, boolean lit) {
        double sun = Math.max(0, nx * view.sun[0] + ny * view.sun[1] + nz * view.sun[2]);
        double glow = frame.glow * inward * .22 + (lit ? frame.glow * .9 : 0);
        double door = Math.max(0, frame.door[0] > 0 ? nz : -nz) * frame.door[2] * .08;
        double shot = frame.shot * (inward * .9 + .05) * near * .4;
        for (int c = 0; c < 3; c++) {
            double fire = frame.shotColour[c] * frame.shotColour[c];
            base[c] = .004 + .035 * sun + frame.grooves[c] * glow + fire * door + lerp(fire, SKY[c], .35) * shot;
        }
    }

    /** {@link #rgb} where a face takes this much of the glow, with the shaders' own curve. */
    private void shown(double glow) {
        double most = 0;
        for (int c = 0; c < 3; c++) {
            most = Math.max(most, base[c] + struck[c] * glow);
        }
        for (int c = 0; c < 3; c++) {
            double light = base[c] + struck[c] * glow;
            light = lerp(light / (1 + most * .72), light / (1 + light * .72), .55) * 1.32;
            rgb[c] = (float) Math.pow(clamp(light), 1 / 2.2);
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
            paint(card, 1, 0);
            double strength = card.amounts[0];
            switch (card.kind) {
                case Card.BEAM -> beam(view, card, strength);
                case Card.BLAST -> front(view, card, strength);
                case Card.GLARE -> heart(view, card, .5, strength * .5, 0);
                default -> {
                    // The door: orange to its hard square rim, and white far inside it.
                    paint(card, 2, 0);
                    heart(view, card, .62, strength * .6, .7);
                    paint(card, 1, .3);
                    heart(view, card, .34, strength * .5, 0);
                    ring(view, card, .58, .62, .66, card.amounts[1] * .8);
                }
            }
        }
        return allowed - left;
    }

    /** {@link #rgb} in a card's colour: deeper with a higher power, and some way to white. */
    private void paint(Card card, double power, double white) {
        for (int c = 0; c < 3; c++) {
            rgb[c] = (float) Math.pow(lerp(Math.pow(clamp(card.colour[c]), power), 1, white), 1 / 2.2);
        }
    }

    /** A front: a soft ring, and squares of light in it that stay in their places while it grows. */
    private void front(OutsideView view, Card card, double strength) {
        ring(view, card, .66, .8, .93, strength * .32);
        paint(card, 1, .3);
        double block = card.amounts[3];
        int across = (int) Math.round(.8 / block);
        for (int i = 0; i < CHIPS; i++) {
            int h = hash(i, 7);
            int off = (int) Math.round(1 - 7 * part(h, 8) * part(h, 16));
            double along = (Math.floor((part(h, 0) * 2 - 1) * across) + .5) * block;
            double out = (across + off + .5) * block;
            float alpha = (float) clamp(strength * (.35 + .65 * part(h, 24)) * (off < -1 ? .6 : 1));
            if (alpha <= 0 || !take()) {
                return;
            }
            int side = i & 3;
            double u = side == 0 ? out : side == 1 ? -along : side == 2 ? -out : along;
            double v = side == 0 ? along : side == 1 ? out : side == 2 ? -along : -out;
            double half = block * (part(h, 4) > .6 ? 1.5 : .8);
            for (int corner = 0; corner < 4; corner++) {
                put(view, card.from[0] + card.to[0] * (u + (corner == 1 || corner == 2 ? half : -half)),
                        card.from[1] + card.to[1] * (v + (corner >= 2 ? half : -half)), card.from[2], alpha);
            }
        }
    }

    /** Two boxes in one another, their four long sides, bright in the middle and dark at both ends. */
    private void beam(OutsideView view, Card card, double strength) {
        for (int box = 0; box < 2; box++) {
            double wide = box == 0 ? .35 : .62;
            float alpha = (float) clamp(strength * (box == 0 ? .4 : .07));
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

    /** A square ring, dark at its inner edge and its outer one. */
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

    /** Four faces from a bright middle to a darker edge. */
    private void heart(OutsideView view, Card card, double wide, double strength, double left) {
        float alpha = (float) clamp(strength);
        for (int side = 0; side < 4 && alpha > 0 && take(); side++) {
            put(view, card.from[0], card.from[1], card.from[2], alpha);
            put(view, card.from[0], card.from[1], card.from[2], alpha);
            edge(view, card, side, wide, (float) (alpha * left), false);
        }
    }

    /** One side of a square: across her axis for a front, facing the eye for a glare and a door. */
    private void edge(OutsideView view, Card card, int side, double wide, float alpha, boolean back) {
        for (int i = 0; i < 2; i++) {
            int corner = side + (back ? 1 - i : i) & 3;
            double u = corner == 0 || corner == 3 ? -wide : wide;
            double v = corner < 2 ? -wide : wide;
            if (card.kind == Card.BLAST) {
                put(view, card.from[0] + card.to[0] * u, card.from[1] + card.to[1] * v, card.from[2], alpha);
            } else {
                u *= card.to[0];
                v *= card.to[0];
                put(view, card.from[0] + view.right[0] * u + view.up[0] * v,
                        card.from[1] + view.right[1] * u + view.up[1] * v,
                        card.from[2] + view.right[2] * u + view.up[2] * v, alpha);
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
