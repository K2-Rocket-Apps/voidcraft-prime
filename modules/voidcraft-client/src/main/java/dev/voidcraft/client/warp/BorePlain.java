package dev.voidcraft.client.warp;

/**
 * Boreshot without its shader, for a shader pack or a card that refuses it: the same barrel of dark glass blocks round
 * the ship, in the same places and lit by the same rules as {@code warp_sky.fsh}, as a bounded number of plain coloured
 * quads. The light is worked out at a quad's corners only, so it has no gloss between them, no ore, no cracks, no loose
 * cubes and nothing but haze behind the gaps.
 *
 * <p>Drawn from far to near and from deep to shallow, so that it needs no depth buffer. Client thread only: it keeps
 * its arrays and makes no object for a frame.
 */
public final class BorePlain {

    /** The most quads one picture is made of. */
    public static final int MOST_QUADS = 4000;

    /** Groups of four rows ahead of her, and how many of them have small blocks; astern the same. */
    private static final int GROUPS_AHEAD = 26;
    private static final int GROUPS_ASTERN = 7;
    private static final int GROUPS_FINE = 3;
    /** Block columns along one wall, four cells each; the outer two reach on into the corners. */
    private static final int COLUMNS = 4;
    /** How deep a block's sides are drawn, in cells. */
    private static final float SIDES = 7;
    /** Where everything that lies behind the walls is drawn, in cells. */
    private static final float BEHIND = 112;
    /** A cell as it is drawn: the farthest corner stays inside every far plane the game uses. */
    private static final float CELL = .5f;
    /** Right and up of each wall's outward direction, and of the direction along it: starboard, top, port, bottom. */
    private static final float[][] WALLS = {{1, 0, 0, 1}, {0, 1, -1, 0}, {-1, 0, 0, -1}, {0, -1, 1, 0}};
    /** The light round the muzzle: how far out each ring ends, in half sizes of it. */
    private static final float[] RINGS = {.6f, 1, 1.5f, 2.2f, 3.2f, 4.6f, 6.6f, 9.5f, 14};
    private static final int LANES = 72;
    /** {@code exp(-x)} from 0 to 16, and the screen's own curve by the square root of the light. */
    private static final float[] FALLS = new float[1025];
    private static final float[] SCREEN = new float[257];

    static {
        for (int i = 0; i < FALLS.length; i++) {
            FALLS[i] = (float) Math.exp(-i / 64.0);
        }
        for (int i = 0; i < SCREEN.length; i++) {
            SCREEN[i] = (float) Math.pow(i / 256.0, 2 / 2.2);
        }
    }

    /** Where the box of haze behind the walls has corners, in cells ahead of her. */
    private static final float[] STEPS = {-BEHIND, -40, -16, -6, 0, 6, 16, 40, BEHIND};

    /** Which of the game's own shaders draws the quads. */
    public enum Paint {
        /** The one for plain colours. */
        COLOUR,
        /** The one for lightning, which takes the same corners and colours. */
        LIGHTNING
    }

    /**
     * @param shaderPack whether a shader pack owns the picture: it paints its own sky over plain colours in the sky and
     *         lights them anywhere else, but it leaves lightning as it is
     * @return what the quads are drawn with
     */
    public static Paint paint(boolean shaderPack) {
        return shaderPack ? Paint.LIGHTNING : Paint.COLOUR;
    }

    /** Where the quads go, in the order they are to be drawn: what lies behind comes first. */
    public interface Sink {

        /**
         * @param corners four corners, x right, y up, z ahead of the ship; only lent
         * @param colours four times red, green, blue, cover, 0 to 1, cover not multiplied in; only lent
         */
        void quad(float[] corners, float[] colours);
    }

    private final float[] corners = new float[12];
    private final float[] colours = new float[16];
    /** The corners once more as the wall has them: how far out, how far along it, how far ahead. */
    private final float[] placed = new float[12];
    private final float[] light = new float[3];
    private final float[] shine = new float[3];
    private final float[] gold = new float[3];
    private final float[] own = new float[3];
    private final float[] hot = new float[3];
    private final float[] glass = new float[3];
    private final float[] heights = new float[COLUMNS * 2];
    private final int[] hashes = new int[COLUMNS * 2];
    private final int[] order = new int[COLUMNS * 2];
    private WarpConductor.Frame frame;
    private Sink to;
    private float turnedRight;
    private float turnedUp;
    private int quads;
    /** The block in hand: three chances of its own, how deep it stands, how much of it is there, how far it is lit. */
    private float one;
    private float two;
    private float three;
    private float depth;
    private float there;
    private float lit;
    /** Where the groove of the row in hand runs, along the wall. */
    private float groove;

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
        for (int c = 0; c < 3; c++) {
            float f = frame.ahead[c];
            gold[c] = f * f * (.5f + .5f * f);
            own[c] = frame.grooves[c] * .38f + frame.abeam[c] * 1.4f;
        }
        behind();
        int first = Math.floorDiv(frame.row, 4);
        for (int group = GROUPS_AHEAD; group >= 1; group--) {
            row(first + group, group <= GROUPS_FINE);
        }
        for (int group = -GROUPS_ASTERN; group <= 0; group++) {
            row(first + group, group > -GROUPS_FINE);
        }
        tracers();
        front();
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
        // Past the muzzle there is real sky. The box stands where the shader's march through the walls ends.
        boolean open = frame.lastRow < 200 && frame.blackout <= 0;
        float end = open ? clampTo((frame.lastRow + 1 - frame.rowShare) * frame.rowLength) : BEHIND;
        float out = frame.halfWidth + 9 + frame.thrownOpen;
        for (float[] wall : WALLS) {
            for (int i = 0; i + 1 < STEPS.length; i++) {
                float far = Math.min(STEPS[i + 1], end);
                if (STEPS[i] < far) {
                    band(wall, out, -out, out, STEPS[i], far);
                    hazed(STEPS[i] >= 0 ? cover : frame.deep);
                }
            }
        }
        for (int way = -1; way <= (open ? -1 : 1); way += 2) {
            for (int i = 0; way * BEHIND <= end && i < 4; i++) {
                corner(i, WALLS[0], i == 0 || i == 3 ? -out : out, i < 2 ? -out : out, way * BEHIND);
            }
            hazed(way > 0 ? cover : frame.deep);
        }
    }

    private void hazed(float cover) {
        for (int i = 0; i < 4; i++) {
            haze(placed[i * 3 + 2] / Math.max(away(i), 1e-3f), light);
            paint(i, light[0], light[1], light[2], cover);
        }
        send();
    }

    // ---- the walls -------------------------------------------------------------------------------------------------

    /** Four rows of blocks on all four walls: one block to four cells, or close by two halves of it both ways. */
    private void row(int group, boolean fine) {
        int k = group * 4 - frame.row;
        if (k > frame.lastRow) {
            return;
        }
        lit = 1 - smooth(frame.litRow - 3, frame.litRow + 3, k);
        groove = Math.floorMod(-group, 16) - 8;
        boolean ahead = k * frame.rowLength > 0;
        for (int wall = 0; wall < 4; wall++) {
            if (fine) {
                blocks(wall, group, ahead ? k + 2 : k, 2);
                blocks(wall, group, ahead ? k : k + 2, 2);
            } else {
                blocks(wall, group, k, 4);
            }
            groove(wall, group, k);
        }
        int segment = Math.floorDiv(group, 6);
        int collar = hash(segment, 91, 5);
        if (group == segment * 6 + Integer.remainderUnsigned(collar, 6)) {
            collar(collar, k);
        }
    }

    /** One line of blocks along a wall, from row k on, so many cells long: deep ones first. */
    private void blocks(int wall, int group, int k, int length) {
        // The shot stretches a row to many times its length: what lies past the backdrop is not drawn.
        float near = clampTo((k - frame.rowShare) * frame.rowLength);
        float far = clampTo((k + length - frame.rowShare) * frame.rowLength);
        if (near >= far) {
            return;
        }
        int many = COLUMNS * 4 / length;
        for (int at = 0; at < many; at++) {
            heights[at] = height(wall, at * length, group, k, length);
            order[at] = at;
            for (int j = at; j > 0 && heights[order[j]] > heights[order[j - 1]]; j--) {
                int swap = order[j];
                order[j] = order[j - 1];
                order[j - 1] = swap;
            }
        }
        // Past here the shader's march ends, and what flies in or out has faded.
        float last = frame.halfWidth + 9 + frame.thrownOpen;
        for (int i = 0; i < many; i++) {
            int at = order[i];
            float shown = 1 - smooth(last - 5, last, heights[at]);
            there = shown + (1 - shown) * frame.deep;
            if (heights[at] < last && there > .01f) {
                int hash = hashes[at];
                float height = heights[at];
                // Only what stands further in than the block beside it, or before it, shows that side.
                int beside = at * 2 >= many ? at - 1 : at + 1;
                int before = near + far > 0 ? k - length : k + length;
                boolean end = height(wall, at * length, Math.floorDiv(before + frame.row, 4), before, length) > height;
                hashes[at] = hash;
                block(WALLS[wall], at * length - 8, length, height, hash, near, far, heights[beside] > height, end);
            }
        }
    }

    private void block(float[] wall, float from, int length, float height, int hash, float near, float far,
            boolean showsSide, boolean showsEnd) {
        float left = from <= -8 ? -14 : from;
        float right = from + length >= 8 ? 14 : from + length;
        one = part(hash, 8);
        two = part(hash, 16);
        three = part(hash, 24);
        float foot = height + SIDES;
        depth = falls(Math.max(height - frame.halfWidth + 1.2 - frame.thrownOpen, 0) * .42);
        // The end that faces her, then the side that faces the axis, then the face with its cut edges.
        if (showsEnd) {
            boolean ahead = near + far > 0;
            float end = ahead ? near : far;
            corner(0, wall, height, left, end);
            corner(1, wall, height, right, end);
            corner(2, wall, foot, right, end);
            corner(3, wall, foot, left, end);
            for (int i = 0; i < 4; i++) {
                glass(i, 0, 0, ahead ? -1 : 1, 0, 0, 0, i < 2 ? .7f : .02f, 1);
            }
            send();
        }
        if (showsSide) {
            float way = left + right > 0 ? -1 : 1;
            float side = way < 0 ? left : right;
            corner(0, wall, height, side, near);
            corner(1, wall, height, side, far);
            corner(2, wall, foot, side, far);
            corner(3, wall, foot, side, near);
            for (int i = 0; i < 4; i++) {
                glass(i, 0, way, 0, 0, 0, 0, i < 2 ? .7f : .02f, 1);
            }
            send();
        }
        band(wall, height, left, right, near, far);
        for (int i = 0; i < 4; i++) {
            glass(i, -1, 0, 0, 0, 0, 0, depth, 1);
        }
        send();
        // An edge is never thinner than the eye can hold on to: far ones are wider and fainter.
        float away = Math.min(Math.abs(near), Math.abs(far));
        float wide = Math.min(.075f + .045f * length, .24f);
        float drawn = Math.max(wide, .0045f * (away + height));
        float faint = Math.min(1, wide / drawn) * (1 - smooth(50, 90, away));
        if (faint < .05f) {
            return;
        }
        float raised = height - .01f;
        float across = Math.min(drawn, (far - near) * .4f);
        edge(wall, raised, left, right, far - across, far, 0, 1, faint);
        if (away > 45) {
            return;
        }
        edge(wall, raised, left, right, near, near + across, 0, -1, faint);
        edge(wall, raised, left, left + drawn, near, far, -1, 0, faint);
        edge(wall, raised, right - drawn, right, near, far, 1, 0, faint);
    }

    private void edge(float[] wall, float out, float left, float right, float near, float far, float along,
            float ahead, float faint) {
        band(wall, out, left, right, near, far);
        for (int i = 0; i < 4; i++) {
            glass(i, -1, 0, 0, 0, along, ahead, depth, faint);
        }
        send();
    }

    /** A groove of light runs along the wall between some blocks, and lights what stands beside it. */
    private void groove(int wall, int group, int k) {
        float strength = frame.grooveLight * lit;
        float near = clampTo((k - frame.rowShare) * frame.rowLength);
        float far = clampTo((k + 4 - frame.rowShare) * frame.rowLength);
        if (strength <= .01f || near >= far) {
            return;
        }
        // It lies on whatever block its cell belongs to.
        int column = (int) groove + 8 >> 2;
        float height = height(wall, column * 4, group, k, 4) - .03f;
        if (height > frame.halfWidth + 6 + frame.thrownOpen) {
            return;
        }
        double phase = (k + frame.row + frame.pulse) * .022;
        double first = phase + wall * .25 - Math.floor(phase + wall * .25);
        double second = phase * .41 + .3 - Math.floor(phase * .41 + .3);
        float pulse = (float) (.30 + 1.5 * Math.pow(1 - first, 5) + .7 * Math.pow(1 - second, 7));
        float left = Math.max(-8, column * 4 - 8);
        float glow = Math.min(1, strength * (.20f + .16f * pulse));
        float middle = groove + .5f;
        spill(wall, height, middle, Math.max(left, middle - 3), near, far, glow);
        spill(wall, height, middle, Math.min(left + 4, middle + 3), near, far, glow);
        band(WALLS[wall], height, groove + .12f, groove + .88f, near, far);
        for (int i = 0; i < 4; i++) {
            float seen = 1 - fog(i);
            float white = .35f * Math.min(pulse, 1);
            paint(i, (frame.grooves[0] * 1.5f + white) * strength * (.55f + pulse),
                    (frame.grooves[1] * 1.5f + white) * strength * (.55f + pulse),
                    (frame.grooves[2] * 1.5f + white) * strength * (.55f + pulse), seen);
        }
        send();
    }

    private void spill(int wall, float height, float from, float upTo, float near, float far, float glow) {
        corner(0, WALLS[wall], height, from, near);
        corner(1, WALLS[wall], height, upTo, near);
        corner(2, WALLS[wall], height, upTo, far);
        corner(3, WALLS[wall], height, from, far);
        for (int i = 0; i < 4; i++) {
            float cover = i == 0 || i == 3 ? glow * (1 - fog(i)) : 0;
            paint(i, frame.grooves[0], frame.grooves[1], frame.grooves[2], cover);
        }
        send();
    }

    /** A square frame round the bore, with light let into its lip. */
    private void collar(int hash, int k) {
        float height = 8 + (hash >>> 8 & 1) * .5f + frame.thrownOpen;
        float near = clampTo((k - frame.rowShare) * frame.rowLength);
        float far = clampTo((k + 1 - frame.rowShare) * frame.rowLength);
        if (near >= far || frame.placed < 1 && height + 15 * (1 - frame.placed) > frame.halfWidth + 6) {
            return;
        }
        one = .5f;
        two = part(hash, 16);
        three = .5f;
        depth = .8f;
        there = 1;
        float on = (hash & 3) < 2 ? 1 : .22f;
        float strength = on * 1.6f * frame.grooveLight * lit;
        float thin = Math.max(.10f, .003f * (Math.abs(near) + height));
        for (float[] wall : WALLS) {
            float end = near > 0 ? near : far;
            corner(0, wall, height, -height, end);
            corner(1, wall, height, height, end);
            corner(2, wall, height + 4, height + 4, end);
            corner(3, wall, height + 4, -height - 4, end);
            for (int i = 0; i < 4; i++) {
                glass(i, 0, 0, near > 0 ? -1 : 1, 0, 0, 0, i < 2 ? .3f : .02f, 1);
            }
            send();
            band(wall, height, -height, height, near, far);
            for (int i = 0; i < 4; i++) {
                glass(i, -1, 0, 0, 0, 0, 0, depth, 1);
            }
            send();
            float middle = (near + far) / 2;
            band(wall, height - .02f, -height, height, middle - thin, middle + thin);
            for (int i = 0; i < 4; i++) {
                float seen = 1 - fog(i);
                paint(i, frame.grooves[0] * strength, frame.grooves[1] * strength, frame.grooves[2] * strength, seen);
            }
            send();
        }
    }

    /** How far out one block's face is: {@code column()} in the shader. Its hash goes into {@link #hashes}. */
    private float height(int wall, int cell, int group, int k, int length) {
        double at = group * 4;
        double half = frame.halfWidth + 1.5 * Math.sin(at * .0171 + 1) + .9 * Math.sin(at * .0437 + 2.6);
        half = Math.floor(half * 2) * .5;
        int column = cell >> 2;
        int big = hash(wall * 8 + column, group, 3);
        boolean whole = length == 4 || (big & 7) < 3;
        int hash = whole ? big : hash(wall * 64 + cell - 8, k + frame.row, 11);
        hashes[cell / length] = hash;
        if (part(big, 16) < frame.gap * (.6 + .6 * Math.sin(at * .0113 + wall * 1.7))) {
            return BEHIND;
        }
        float chance = part(hash, 8);
        double height = half - 1.7 + (big >>> 4 & 3) * .75 + (whole ? 0 : (hash >>> 6 & 3) * .5);
        height += frame.distress * (part(hash, 20) - .4) * 2.2 * (whole ? .6 : 1);
        height += frame.thrownOpen * (.35 + 1.3 * chance);
        double ring = (k + length * .5 - frame.rowShare - frame.wave[0]) * frame.wave[2];
        height -= frame.wave[1] * falls(ring * ring) * (.35 + .9 * chance);
        height = Math.max(height, column == 0 || column == COLUMNS - 1 ? 8 : 5.5);
        if (frame.placed < 1) {
            double wait = .40 * chance + .50 * clamp((Math.abs(k) - 3) / 40.0);
            double away = 1 - clamp((frame.placed * 1.12 - wait) * 7);
            height += away * away * away * 15;
        }
        return (float) Math.min(height, BEHIND);
    }

    /**
     * Lights one corner of the quad in hand as {@code wall()} in the shader lights a pixel there: dark glass, the light
     * ahead, the grooves beside it, gloss, heat and haze.
     *
     * @param tOut, tAlong, tAhead the way a cut edge leans, all nothing on a broad face
     * @param open how much light gets there, 0 to 1
     * @param cover how solid it is
     */
    private void glass(int i, float nOut, float nAlong, float nAhead, float tOut, float tAlong, float tAhead,
            float open, float cover) {
        float away = Math.max(away(i), 1e-3f);
        float vOut = placed[i * 3] / away;
        float vAlong = placed[i * 3 + 1] / away;
        float vAhead = placed[i * 3 + 2] / away;
        float ahead = placed[i * 3 + 2];
        boolean broad = nOut < 0;
        float out = nOut + tOut * .85f + (one - .5f) * .1f;
        float along = nAlong + tAlong * .85f + (two - .5f) * .1f;
        float on = nAhead + tAhead * .85f + (three - .5f) * .1f;
        float length = (float) Math.sqrt(out * out + along * along + on * on);
        out /= length;
        along /= length;
        on /= length;
        float cut = Math.min(1, Math.abs(tOut) + Math.abs(tAlong) + Math.abs(tAhead));
        float facing = -(vOut * out + vAlong * along + vAhead * on);
        float grazing = 1 - Math.max(facing, 0);
        float gloss = .045f + .955f * grazing * grazing * grazing * grazing * grazing;
        float mirrored = vAhead + 2 * facing * on;
        float fade = ahead < 0 ? falls(ahead * -.045) : 1;
        float key = (Math.max(on, 0) * .75f + Math.max(tAhead, 0) * 1.15f + Math.max(on + .25f, 0) * .04f)
                * frame.muzzle * 4.4f * fade * (.3f + .7f * open);
        float beside = Math.abs(placed[i * 3 + 1] - groove - .5f) % 16;
        beside = Math.min(beside, 16 - beside);
        float lamp = falls(beside * .62) * (broad ? .8f : 1) * frame.grooveLight * lit;
        lamp = lamp * lamp * 9.5f * (.35f + .65f * open) * (1 + cut * 1.6f);
        float bore = open * (.5f + .5f * Math.max(-out, 0));
        float shiny = gloss * open * fade;
        float spot = mirrored < .85f ? 0 : (float) Math.pow(mirrored, 60) * frame.muzzle * shiny * 1.7f;
        float sharp = one * one * one;
        float rim = cut * (Math.max(tAhead, 0) * .9f + .05f + .34f * sharp) * frame.muzzle * .17f
                * (.35f + .65f * open) * fade * (broad ? 1 : .45f);
        float warm = (Math.min(1, Math.abs(tOut) + Math.abs(tAlong)) * .95f + .05f * cut) * frame.heat
                * (.05f + 2.8f * sharp) * (.4f + .6f * open);
        float mixed = smooth(.25f, .75f, one);
        float dark = (one > .9f ? 1.8f : 1) * there;
        float far = ahead > 60 ? 1 - smooth(60, 90, ahead) * .85f * (frame.deep < .5f ? 1 : 0) : 1;
        double ring = (ahead / frame.rowLength - frame.wave[0]) * frame.wave[2];
        float crest = frame.wave[3] > 0 ? falls(ring * ring) * frame.wave[3] : 0;
        float shadow = frame.wave[3] > 0
                ? 1 - Math.min(frame.wave[3] * .5f, .8f) * falls((ring - 1.9) * (ring - 1.9) * .5625) : 1;
        haze(Math.min(1, Math.max(-1, mirrored)), shine);
        haze(vAhead, light);
        float fog = fog(i);
        for (int c = 0; c < 3; c++) {
            float f = frame.ahead[c];
            float g = frame.grooves[c];
            float stone = (c == 0 ? .030f + .025f * two : c == 1 ? .036f + .014f * two : .050f + .012f * two) * dark;
            float leaves = (1 - cut) * .75f;
            float col = stone * (gold[c] + (own[c] - gold[c]) * leaves) * key + stone * g * lamp
                    + stone * (frame.abeam[c] * .85f + frame.astern[c] * .3f) * bore
                    + shine[c] * shiny * 1.5f + f * spot + gold[c] * rim;
            hot[c] = f * (f + (1 - f) * one * one * .5f);
            col += (g * g + (hot[c] - g * g) * mixed) * warm;
            col = col * shadow + (stone * g * g * 5 * (broad ? .35f + .65f * two : .3f)
                    + g * .45f * cut * (.04f + .96f * sharp)) * crest * (.2f + .8f * open);
            glass[c] = col * far * (1 - fog) + light[c] * fog;
        }
        paint(i, glass[0], glass[1], glass[2], cover * there);
    }

    // ---- what is laid over them ------------------------------------------------------------------------------------

    /** Tracers: thin bars of light, nearer and faster than the walls. */
    private void tracers() {
        if (frame.tracers <= 0) {
            return;
        }
        for (int lane = 0; lane < LANES; lane++) {
            int hash = hash(lane, 0, 201);
            float length = 16 + 34 * part(hash, 0);
            double run = frame.tracerTravel * (1 + .5 * part(hash, 8)) / length + part(hash, 16) * 7;
            int first = (int) Math.floor(-24 / length + run);
            int last = (int) Math.floor(60 / length + run);
            for (int at = first; at <= last; at++) {
                if (part(hash(lane, at, 202), 8) > .055f) {
                    continue;
                }
                float near = (float) ((at - run) * length);
                float along = (lane % 18 + .5f) / 9 - 1;
                float wide = .012f + .010f * part(hash, 24);
                band(WALLS[lane / 18], 3, 3 * (along - wide), 3 * (along + wide), near, near + length * .5f);
                for (int i = 0; i < 4; i++) {
                    float gone = placed[i * 3 + 2] > near + 1e-3f ? 0 : 1;
                    float share = .35f + .5f * (near > 0 ? 1 : .3f);
                    paint(i, frame.grooves[0] + (frame.ahead[0] - frame.grooves[0]) * share + .3f,
                            frame.grooves[1] + (frame.ahead[1] - frame.grooves[1]) * share + .3f,
                            frame.grooves[2] + (frame.ahead[2] - frame.grooves[2]) * share + .3f,
                            Math.min(1, frame.tracers) * gone);
                }
                send();
            }
        }
    }

    /** The square front of a shot as it passes her: a bright frame with loose squares of light behind it. */
    private void front() {
        float strength = frame.front[1];
        if (strength <= .01f) {
            return;
        }
        double at = frame.front[0];
        int first = (int) Math.floor(at * 13);
        for (int row = Math.max(0, first - 7); row < first; row++) {
            float tail = (float) Math.exp(((row + .5) / 13 - at) * 8);
            for (int wall = 0; wall < 4; wall++) {
                for (int column = 0; column < 12; column++) {
                    float chance = part(hash(wall * 12 + column, row, 211), 8);
                    if (chance < 1 - tail * 1.05f) {
                        continue;
                    }
                    frontal(wall, column / 6f - 1, (column + 1) / 6f - 1, row / 13.0, (row + 1) / 13.0);
                    float cover = Math.min(1, tail * .55f * (.3f + .7f * chance) * strength * 1.6f);
                    for (int i = 0; i < 4; i++) {
                        paint(i, gold[0] * 1.2f, gold[1] * 1.2f, gold[2] * 1.2f, cover);
                    }
                    send();
                }
            }
        }
        for (int wall = 0; wall < 4; wall++) {
            for (int side = 0; side < 2; side++) {
                frontal(wall, -1, 1, side == 0 ? at - .09 : at + .035, at);
                for (int i = 0; i < 4; i++) {
                    float cover = i < 2 ? 0 : Math.min(1, strength);
                    paint(i, frame.ahead[0] * .65f + .9f, frame.ahead[1] * .65f + .9f, frame.ahead[2] * .65f + .9f,
                            cover);
                }
                send();
            }
        }
    }

    /** A piece of a wall as seen from her: between two shares along it and two angles off the bow. */
    private void frontal(int wall, float from, float upTo, double angle, double other) {
        for (int i = 0; i < 4; i++) {
            double turn = Math.min(Math.PI, Math.max(0, i < 2 ? angle : other));
            float out = (float) Math.sin(turn) * 40;
            corner(i, WALLS[wall], out, out * (i == 0 || i == 3 ? from : upTo), (float) Math.cos(turn) * 40);
        }
    }

    /** The shot, all round her: white down the bore, gold abeam. */
    private void flash() {
        if (frame.flash <= 0) {
            return;
        }
        float wide = Math.min(1, frame.flash * 1.4f);
        for (int step = 0; step < 6; step++) {
            for (int wall = 0; wall < 4; wall++) {
                frontal(wall, -1, 1, step * Math.PI / 6, (step + 1) * Math.PI / 6);
                for (int i = 0; i < 4; i++) {
                    double angle = (i < 2 ? step : step + 1) * Math.PI / 6;
                    float down = (float) Math.exp((Math.cos(angle) - 1) * (15 - 12.4 * wide));
                    float strong = .10f * wide + 1.55f * down;
                    paint(i, (gold[0] + (1 - gold[0]) * .75f * down) * 2, (gold[1] + (1 - gold[1]) * .75f * down) * 2,
                            (gold[2] + (1 - gold[2]) * .75f * down) * 2, Math.min(1, frame.flash * strong));
                }
                send();
            }
        }
    }

    /** The light ahead: square light round a bright square, or the lit rim of a way out. The brightest comes last. */
    private void muzzle() {
        float strength = frame.muzzle * frame.halo;
        for (int ring = strength > .01f ? RINGS.length - 1 : 0; ring > 0; ring--) {
            float inner = RINGS[ring - 1] * frame.muzzleSize;
            float outer = RINGS[ring] * frame.muzzleSize;
            for (float[] wall : WALLS) {
                for (int i = 0; i < 4; i++) {
                    float size = i < 2 ? inner : outer;
                    square(i, wall, size, i == 0 || i == 3 ? -size : size);
                    float x = Math.max(size / frame.muzzleSize - .6f, 0);
                    float glow = (float) (1 / (1 + x * x * .55) + .35 * Math.exp(-x * .33)) * .42f * strength;
                    glow *= ring == RINGS.length - 1 && i >= 2 ? 0 : 1;
                    float rich = Math.min(1, x * .2f);
                    paint(i, frame.ahead[0] * (1 - rich + rich * frame.ahead[0]) * 1.3f,
                            frame.ahead[1] * (1 - rich + rich * frame.ahead[1]) * 1.3f,
                            frame.ahead[2] * (1 - rich + rich * frame.ahead[2]) * 1.3f, glow / (glow + .45f));
                }
                send();
            }
        }
        if (frame.rim > .01f) {
            for (float[] wall : WALLS) {
                for (int side = 0; side < 2; side++) {
                    for (int i = 0; i < 4; i++) {
                        float size = frame.muzzleSize * (i < 2 ? 1 : side == 0 ? 1.06f : .97f);
                        square(i, wall, size, i == 0 || i == 3 ? -size : size);
                        paint(i, frame.grooves[0] * .7f + .5f, frame.grooves[1] * .7f + .5f,
                                frame.grooves[2] * .7f + .5f, i < 2 ? Math.min(1, frame.rim) : 0);
                    }
                    send();
                }
            }
        }
        if (frame.core <= 0 || frame.muzzle <= 0) {
            return;
        }
        for (int step = 0; step < 3; step++) {
            float size = frame.muzzleSize * (step == 0 ? 1 : step == 1 ? .66f : .34f);
            float white = .30f + .22f * step;
            float strong = (1.25f + frame.muzzle * 1.7f) * (.62f + .4f * step);
            for (int i = 0; i < 4; i++) {
                square(i, WALLS[0], i == 0 || i == 3 ? -size : size, i < 2 ? -size : size);
                paint(i, (frame.ahead[0] + (1 - frame.ahead[0]) * white) * strong,
                        (frame.ahead[1] + (1 - frame.ahead[1]) * white) * strong,
                        (frame.ahead[2] + (1 - frame.ahead[2]) * white) * strong, frame.core);
            }
            send();
        }
    }

    /** Puts a corner straight ahead, so far off the middle of the light, in tangents. It does not turn with her. */
    private void square(int i, float[] wall, float out, float along) {
        float right = wall[0] * out + wall[2] * along + frame.aim[0];
        float up = wall[1] * out + wall[3] * along + frame.aim[1];
        place(i, clampTo(right * BEHIND), clampTo(up * BEHIND), BEHIND);
    }

    // ---- small parts -----------------------------------------------------------------------------------------------

    private static float clampTo(float reach) {
        return Math.max(-BEHIND, Math.min(BEHIND, reach));
    }

    /** A strip that lies on a wall: its first two corners at one end of it, the others at the other. */
    private void band(float[] wall, float out, float left, float right, float near, float far) {
        corner(0, wall, out, left, near);
        corner(1, wall, out, right, near);
        corner(2, wall, out, right, far);
        corner(3, wall, out, left, far);
    }

    /** Puts a corner on a wall: so far out, so far along it, so far ahead. */
    private void corner(int i, float[] wall, float out, float along, float ahead) {
        placed[i * 3] = out;
        placed[i * 3 + 1] = along;
        placed[i * 3 + 2] = ahead;
        float right = wall[0] * out + wall[2] * along;
        float up = wall[1] * out + wall[3] * along;
        place(i, right * turnedRight - up * turnedUp, right * turnedUp + up * turnedRight, ahead);
    }

    private void place(int i, float right, float up, float ahead) {
        corners[i * 3] = right * CELL;
        corners[i * 3 + 1] = up * CELL;
        corners[i * 3 + 2] = ahead * CELL;
    }

    private float away(int i) {
        float x = placed[i * 3];
        float y = placed[i * 3 + 1];
        float z = placed[i * 3 + 2];
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    private float fog(int i) {
        return 1 - falls(frame.fog * away(i) * (placed[i * 3 + 2] < 0 ? 1.35f : 1));
    }

    /** The haze in a direction, by how far ahead it looks: {@code haze()} in the shader. */
    private void haze(float c, float[] into) {
        float down = Math.max(1 - c, 0);
        float close = falls(down * 70);
        float wide = falls(down * 11);
        float abeam = (1 - c * c * .8f) * .30f * (c > 0 ? 1 : 1 + c * .6f);
        float astern = (1 - smooth(-1, .15f, c)) * .35f;
        for (int j = 0; j < 3; j++) {
            float rich = frame.ahead[j] * frame.ahead[j];
            float far = frame.grooves[j] * frame.grooves[j] * .8f + frame.abeam[j];
            float mixed = rich * frame.ahead[j] + (far - rich * frame.ahead[j]) * .55f * (1 - close);
            into[j] = frame.muzzle * (rich * close * .85f + mixed * wide * .13f) + frame.abeam[j] * abeam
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
        float at = (float) Math.sqrt(Math.min(1, (keepsHue + (own - keepsHue) * .55f) * 1.32f)) * 256;
        int low = Math.min((int) at, 255);
        return SCREEN[low] + (SCREEN[low + 1] - SCREEN[low]) * (at - low);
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

    /** {@code exp(-x)} for x of 0 or more. */
    private static float falls(double x) {
        float at = (float) x * 64;
        int low = (int) at;
        return low >= 1024 ? 0 : FALLS[low] + (FALLS[low + 1] - FALLS[low]) * (at - low);
    }

    private static float smooth(float from, float upTo, float x) {
        float t = (float) clamp((x - from) / (upTo - from));
        return t * t * (3 - 2 * t);
    }

    private static double clamp(double x) {
        return Math.min(1, Math.max(0, x));
    }
}
