package dev.voidcraft.client.warp;

/**
 * Boreshot without its shader, for a shader pack or a card that refuses it: the same barrel of blocks round the ship,
 * with the same heights, rows and colours, as a bounded number of plain coloured quads. It has no gloss, no ore, no
 * cracks and no tracers.
 *
 * <p>The block sizes and chances are {@code warp_sky.fsh}'s own, at its coarsest step of four cells. Drawn from far to
 * near and from deep to shallow, so that it needs no depth buffer. Client thread only: it keeps its arrays.
 */
public final class BorePlain {

    /** The most quads one picture is made of. */
    public static final int MOST_QUADS = 1000;

    private static final int ROWS_AHEAD = 11;
    private static final int ROWS_ASTERN = 5;
    /** Block columns along one wall, four cells each; the outer two reach on into the corners. */
    private static final int COLUMNS = 4;
    /** How deep a block's sides are drawn, in cells. */
    private static final float SIDES = 7;
    /** Where everything that lies behind the walls is drawn, in cells: inside every far plane the game uses. */
    private static final float BEHIND = 56;
    /** Right and up of each wall's outward direction, and of the direction along it: starboard, top, port, bottom. */
    private static final float[][] WALLS = {{1, 0, 0, 1}, {0, 1, -1, 0}, {-1, 0, 0, -1}, {0, -1, 1, 0}};

    /** Where the quads go, in the order they are to be drawn: what lies behind comes first. */
    public interface Sink {

        /**
         * @param corners four corners, x right, y up, z ahead of the ship, in cells; only lent
         * @param colours four times red, green, blue, cover, 0 to 1, cover not multiplied in; only lent
         */
        void quad(float[] corners, float[] colours);
    }

    /** Which of the game's own shaders draws the quads. */
    public enum Paint {
        /** The one for plain colours. */
        COLOUR,
        /** The one for lightning, which takes the same corners and colours. */
        LIGHTNING
    }

    /** @return what the quads are drawn with */
    public static Paint paint(boolean shaderPack) {
        return Paint.COLOUR;
    }

    private final float[] corners = new float[12];
    private final float[] colours = new float[16];
    private final float[] light = new float[3];
    private final float[] body = new float[3];
    private final float[] heights = new float[COLUMNS];
    private final int[] order = new int[COLUMNS];
    private WarpConductor.Frame frame;
    private Sink to;
    private float turnedRight;
    private float turnedUp;
    private int quads;

    /** @param frame what the conductor says; @param to where the quads go; @return how many there were */
    public int build(WarpConductor.Frame frame, Sink to) {
        quads = 0;
        if (frame.alpha <= 0) {
            return 0;
        }
        this.frame = frame;
        this.to = to;
        turnedRight = (float) Math.cos(frame.roll);
        turnedUp = (float) Math.sin(frame.roll);
        behind();
        int first = Math.floorDiv(frame.row, 4);
        for (int group = ROWS_AHEAD; group >= 1; group--) {
            row(first + group);
        }
        for (int group = -ROWS_ASTERN; group <= 0; group++) {
            row(first + group);
        }
        flash();
        muzzle();
        this.frame = null;
        this.to = null;
        return quads;
    }

    /** What the gaps open on: a box of haze in the Deep, black in the hush, nothing over real space. */
    private void behind() {
        float cover = Math.max(frame.deep, frame.blackout);
        if (cover <= 0) {
            return;
        }
        // Past the muzzle there is real sky.
        boolean open = frame.lastRow < 200 && frame.blackout <= 0;
        float end = open ? clampTo((frame.lastRow + 1 - frame.rowShare) * frame.rowLength) : BEHIND;
        for (int wall = 0; wall < 4; wall++) {
            float[] w = WALLS[wall];
            for (int half = 0; half < 2; half++) {
                float near = half == 0 ? 0 : -BEHIND;
                float far = Math.min(half == 0 ? BEHIND : 0, end);
                if (near >= far) {
                    continue;
                }
                corner(0, w, BEHIND, -BEHIND, near);
                corner(1, w, BEHIND, BEHIND, near);
                corner(2, w, BEHIND, BEHIND, far);
                corner(3, w, BEHIND, -BEHIND, far);
                for (int i = 0; i < 4; i++) {
                    haze(i);
                    paint(i, light[0], light[1], light[2], half == 0 ? cover : frame.deep);
                }
                send();
            }
        }
        for (int way = -1; way <= (open ? -1 : 1); way += 2) {
            for (int i = 0; i < 4; i++) {
                corner(i, WALLS[0], i == 0 || i == 3 ? -BEHIND : BEHIND, i < 2 ? -BEHIND : BEHIND, way * BEHIND);
                haze(i);
                paint(i, light[0], light[1], light[2], way > 0 ? cover : frame.deep);
            }
            send();
        }
    }

    /** One row of blocks, four cells long, on all four walls. */
    private void row(int group) {
        int k = group * 4 - frame.row;
        if (k > frame.lastRow) {
            return;
        }
        // The shot stretches a row to many times its length: what lies past the backdrop is not drawn.
        float near = clampTo((k - frame.rowShare) * frame.rowLength);
        float far = clampTo((k + 4 - frame.rowShare) * frame.rowLength);
        if (near >= far) {
            return;
        }
        for (int wall = 0; wall < 4; wall++) {
            for (int column = 0; column < COLUMNS; column++) {
                heights[column] = height(wall, column, group, k);
                order[column] = column;
            }
            // Deep ones first: a neighbour that stands further in covers them.
            for (int i = 1; i < COLUMNS; i++) {
                for (int j = i; j > 0 && heights[order[j]] > heights[order[j - 1]]; j--) {
                    int swap = order[j];
                    order[j] = order[j - 1];
                    order[j - 1] = swap;
                }
            }
            for (int column : order) {
                if (heights[column] < BEHIND - SIDES) {
                    block(wall, column, group, k, heights[column], near, far);
                }
            }
        }
    }

    private void block(int wall, int column, int group, int k, float height, float near, float far) {
        float[] w = WALLS[wall];
        float left = column == 0 ? -14 : column * 4 - 8;
        float right = column == COLUMNS - 1 ? 14 : column * 4 - 4;
        int hash = hash(wall * 8 + column, group, 3);
        float shade = .75f + .5f * part(hash, 24);
        float deep = height + SIDES;
        // The end that faces her, then the side that faces the axis, then the face.
        float end = near > 0 ? near : far;
        corner(0, w, height, left, end);
        corner(1, w, height, right, end);
        corner(2, w, deep, right, end);
        corner(3, w, deep, left, end);
        lit(shade * (near > 0 ? .30f : .16f), .35f);
        float side = column < COLUMNS / 2 ? right : left;
        corner(0, w, height, side, near);
        corner(1, w, height, side, far);
        corner(2, w, deep, side, far);
        corner(3, w, deep, side, near);
        lit(shade * .55f, .45f);
        corner(0, w, height, left, near);
        corner(1, w, height, right, near);
        corner(2, w, height, right, far);
        corner(3, w, height, left, far);
        lit(shade, 1);
        // A groove of light runs along the wall between some blocks, as in the shader.
        int groove = Math.floorMod(wall * 16 + column * 4 + group, 16);
        if (groove < 4 && k < frame.litRow && frame.grooveLight > 0) {
            float at = Math.max(left, -8) + groove;
            float raised = height - .02f;
            corner(0, w, raised, at, near);
            corner(1, w, raised, at + .7f, near);
            corner(2, w, raised, at + .7f, far);
            corner(3, w, raised, at, far);
            for (int i = 0; i < 4; i++) {
                float seen = 1 - fog(i);
                paint(i, frame.grooves[0] * 1.6f, frame.grooves[1] * 1.6f, frame.grooves[2] * 1.6f,
                        Math.min(1, frame.grooveLight * .8f) * seen);
            }
            send();
        }
    }

    /** How far out one block's face is: {@code column()} in the shader, at its coarsest. */
    private float height(int wall, int column, int group, int k) {
        double at = group * 4;
        double half = frame.halfWidth + 1.5 * Math.sin(at * .0171 + 1) + .9 * Math.sin(at * .0437 + 2.6);
        half = Math.floor(half * 2) * .5;
        int hash = hash(wall * 8 + column, group, 3);
        if (part(hash, 16) < frame.gap * (.6 + .6 * Math.sin(at * .0113 + wall * 1.7))) {
            return BEHIND;
        }
        float chance = part(hash, 8);
        double height = half - 1.7 + (hash >>> 4 & 3) * .75;
        height += frame.distress * (part(hash, 20) - .4) * 1.3;
        height += frame.thrownOpen * (.35 + 1.3 * chance);
        double ring = (k + 2 - frame.rowShare - frame.wave[0]) * frame.wave[2];
        height -= frame.wave[1] * Math.exp(-ring * ring) * (.35 + .9 * chance);
        height = Math.max(height, column == 0 || column == COLUMNS - 1 ? 8 : 5.5);
        if (frame.placed < 1) {
            double wait = .40 * chance + .50 * clamp((Math.abs(k) - 3) / 40.0);
            double away = 1 - clamp((frame.placed * 1.12 - wait) * 7);
            height += away * away * away * 60;
        }
        return (float) Math.min(height, BEHIND);
    }

    /** Paints the quad in hand as dark glass, lit from ahead and abeam, and sends it. */
    private void lit(float shade, float face) {
        for (int i = 0; i < 4; i++) {
            haze(i);
            float fog = fog(i);
            float z = corners[i * 3 + 2];
            float key = frame.muzzle * (z > 0 ? 1 : (float) Math.exp(z * .045)) * .20f * shade * face;
            float hot = frame.heat * .05f * shade;
            for (int c = 0; c < 3; c++) {
                // As in the shader, a broad face takes the bore's own colour and only a little of the gold.
                float gold = frame.ahead[c] * frame.ahead[c];
                float own = gold * (key * .25f + hot)
                        + (frame.grooves[c] * .38f + frame.abeam[c] * 1.4f) * (key * .75f + .012f * shade)
                        + frame.abeam[c] * .05f * shade;
                body[c] = own + (light[c] - own) * fog;
            }
            paint(i, body[0], body[1], body[2], 1);
        }
        send();
    }

    /** The shot, all round her: strongest ahead. */
    private void flash() {
        if (frame.flash <= 0) {
            return;
        }
        for (int i = 0; i < 4; i++) {
            place(i, i == 0 || i == 3 ? -BEHIND : BEHIND, i < 2 ? -BEHIND : BEHIND, BEHIND / 2);
            paint(i, frame.ahead[0] * 2, frame.ahead[1] * 2, frame.ahead[2] * 2, frame.flash * .75f);
        }
        send();
    }

    /** The light ahead: squares inside squares, the brightest last. */
    private void muzzle() {
        float strength = Math.min(1, frame.muzzle);
        if (strength <= 0) {
            return;
        }
        for (int step = 0; step < 5; step++) {
            float size = frame.muzzleSize * switch (step) {
                case 0 -> 8;
                case 1 -> 4.5f;
                case 2 -> 2.6f;
                case 3 -> 1;
                default -> .6f;
            };
            float cover = step < 3 ? strength * frame.halo * (.10f + .08f * step) : frame.core;
            float white = step < 3 ? 0 : .35f + .4f * (step - 3);
            float reach = Math.min(size * BEHIND, BEHIND * .9f);
            for (int i = 0; i < 4; i++) {
                float right = (i == 0 || i == 3 ? -reach : reach) + frame.aim[0] * BEHIND;
                float up = (i < 2 ? -reach : reach) + frame.aim[1] * BEHIND;
                place(i, clampTo(right), clampTo(up), BEHIND);
                float strong = step < 3 ? 1.2f : 2.6f;
                paint(i, (frame.ahead[0] + (1 - frame.ahead[0]) * white) * strong,
                        (frame.ahead[1] + (1 - frame.ahead[1]) * white) * strong,
                        (frame.ahead[2] + (1 - frame.ahead[2]) * white) * strong, cover);
            }
            send();
        }
    }

    // ---- small parts -----------------------------------------------------------------------------------------------

    private static float clampTo(float reach) {
        return Math.max(-BEHIND, Math.min(BEHIND, reach));
    }

    /** Puts a corner on a wall: so far out, so far along it, so far ahead. */
    private void corner(int i, float[] wall, float out, float along, float ahead) {
        float right = wall[0] * out + wall[2] * along;
        float up = wall[1] * out + wall[3] * along;
        place(i, right * turnedRight - up * turnedUp, right * turnedUp + up * turnedRight, ahead);
    }

    private void place(int i, float right, float up, float ahead) {
        corners[i * 3] = right;
        corners[i * 3 + 1] = up;
        corners[i * 3 + 2] = ahead;
    }

    private float away(int i) {
        float x = corners[i * 3];
        float y = corners[i * 3 + 1];
        float z = corners[i * 3 + 2];
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    private float fog(int i) {
        return 1 - (float) Math.exp(-frame.fog * away(i) * 1.6);
    }

    /** The haze in a corner's direction, into {@link #light}: {@code haze()} in the shader. */
    private void haze(int i) {
        float c = corners[i * 3 + 2] / Math.max(away(i), 1e-3f);
        float close = (float) Math.exp((c - 1) * 70);
        float wide = (float) Math.exp((c - 1) * 11);
        float abeam = (1 - c * c * .8f) * .30f * (c > 0 ? 1 : 1 + c * .6f);
        float past = (float) clamp((c + 1) / 1.15);
        float astern = (1 - past * past * (3 - 2 * past)) * .35f;
        for (int j = 0; j < 3; j++) {
            float rich = frame.ahead[j] * frame.ahead[j];
            float far = frame.grooves[j] * frame.grooves[j] * .8f + frame.abeam[j];
            float mixed = rich * frame.ahead[j] + (far - rich * frame.ahead[j]) * .55f * (1 - close);
            light[j] = frame.muzzle * (rich * close * .85f + mixed * wide * .13f) + frame.abeam[j] * abeam
                    + frame.astern[j] * astern;
        }
    }

    /** Colours a corner: linear light in, the screen's own curve out ({@code grade()} in the shader). */
    private void paint(int i, float red, float green, float blue, float cover) {
        float r = Math.max(0, red * frame.exposure);
        float g = Math.max(0, green * frame.exposure);
        float b = Math.max(0, blue * frame.exposure);
        float most = Math.max(r, Math.max(g, b));
        colours[i * 4] = curve(r, most);
        colours[i * 4 + 1] = curve(g, most);
        colours[i * 4 + 2] = curve(b, most);
        colours[i * 4 + 3] = (float) clamp(cover * frame.alpha);
    }

    private static float curve(float x, float most) {
        float keepsHue = x / (1 + most * .72f);
        float own = x / (1 + x * .72f);
        return (float) Math.pow(clamp((keepsHue + (own - keepsHue) * .55f) * 1.32f), 1 / 2.2);
    }

    private void send() {
        if (quads < MOST_QUADS && colours[3] + colours[7] + colours[11] + colours[15] > 0) {
            quads++;
            to.quad(corners, colours);
        }
    }

    private static int hash(int a, int b, int c) {
        int h = a * 0x8da6b343 ^ b * 0xd8163841 ^ c * 0xcb1ab31f;
        h ^= h >>> 15;
        h *= 0x2c1b3c6d;
        h ^= h >>> 12;
        h *= 0x297a2d39;
        return h ^ h >>> 15;
    }

    private static float part(int hash, int shift) {
        return (hash >>> shift & 255) / 255f;
    }

    private static double clamp(double x) {
        return Math.min(1, Math.max(0, x));
    }
}
