package dev.voidcraft.client.warp;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.warp.Warp;

/**
 * The warp effect's outside conductor (Issue #43, Boreshot): what someone in space near a ship sees as she goes to warp
 * or comes out of it, as numbers. It keeps the server's {@link Warp.Event}s, at most {@link #MAX_SEEN} at once, and
 * answers for each a reused {@link Frame}: the uniforms of the prototype's cubes and the flat shapes of light round
 * them. It names no Minecraft type and draws nothing.
 *
 * <p>{@link #conduct} is the prototype's own function, held to numbers the JavaScript wrote. It also knows the seconds
 * before the shot; the server says nothing until she goes or arrives, so what {@link #frame} answers begins there.
 *
 * <p>Not thread safe; the client thread owns it.
 */
public final class WarpOutsideConductor {

    /** The most ships going or coming that are shown at once; one more takes the place of the oldest. */
    public static final int MAX_SEEN = 8;
    /** The most flat shapes of light one of them has at once. */
    public static final int MAX_CARDS = 8;
    /** How long a departure is shown, and an arrival or a drop-out. */
    public static final long DEPART_NANOS = 6_500_000_000L;
    public static final long ARRIVE_NANOS = 8_000_000_000L;
    /** The prototype's ship, metres: half her beam, half her height and half her length. */
    private static final double HALF_BEAM = 43;
    private static final double HALF_HEIGHT = 46;
    private static final double HALF_LENGTH = 150;

    /** A flat shape of light: {@code warp_cards} draws it. {@code uCol2} is white for every one. */
    public static final class Card {
        /** {@link #kind}: a box of light from {@link #from} to {@link #to}. */
        public static final int BEAM = 0;
        /** {@link #kind}: a square ring at {@link #from}, {@link #to} its half sizes. */
        public static final int BLAST = 1;
        /** {@link #kind}: a glare that faces the eye. */
        public static final int GLARE = 2;
        /** {@link #kind}: the square door ahead of her or behind. */
        public static final int DOOR = 3;

        /** {@code uKind}. */
        public int kind;
        /** {@code uB0}, in the ship's frame. */
        public final float[] from = new float[3];
        /** {@code uB1}, in the ship's frame. */
        public final float[] to = new float[3];
        /** {@code uCol}, linear RGB. */
        public final float[] colour = new float[3];
        /** {@code uA}: how bright it is first, then what the kind makes of the rest. */
        public final float[] amounts = new float[4];
    }

    /**
     * One ship going or coming, now. Every field with a {@code u} name is that uniform of the prototype's
     * {@code cubes} shader. Everything is in the prototype's ship's frame, where {@code +z} is her course and she is
     * 300 long: draw it at {@link #x}, {@link #y}, {@link #z}, turned to her heading and {@link #scale} times as large.
     * Read it at once; do not keep or change it.
     */
    public static final class Frame {
        /** Where it happened, in the world. */
        public double x;
        public double y;
        public double z;
        /** Her course in the world's horizontal plane, unit length. */
        public double headingX;
        public double headingZ;
        /** Metres to one unit of the ship's frame. */
        public float scale;
        /** {@code uT}: seconds since the shot. */
        public float seconds;
        /** {@code uArr}: 1 for an arrival, 0 for a departure. */
        public float arriving;
        /** {@code uBuild}: how much of the collars is assembled. */
        public float built;
        /** {@code uLock}: how many of the three beats have locked. */
        public float locked;
        /** {@code uCalm}: 1 with reduced motion. */
        public float calm;
        /** {@code uEmg}: 1 for a ship thrown out of her warp. */
        public float distress;
        /** {@code uFade}: the blocks' strength; 0 as the last of them goes. */
        public float fade;
        /** {@code uSize}: the prototype's ship, half beam, half height and half length. */
        public final float[] size = {(float) HALF_BEAM, (float) HALF_HEIGHT, (float) HALF_LENGTH};
        /** {@code uColF}: the light of the shot, linear RGB. */
        public final float[] shotColour = new float[3];
        /** {@code uColG}: the light in the grooves; hot metal after the shot. */
        public final float[] grooves = new float[3];
        /** {@code uColS}: the blocks' shade. */
        public final float[] shade = new float[3];
        /** {@code uColC}: the grooves' own colour, once they have cooled. */
        public final float[] cooled = new float[3];
        /** {@code uGlow}: how bright the grooves are. */
        public float glow;
        /** {@code uShot}: how much of the shot's light falls on the blocks. */
        public float shot;
        /** {@code uDoor}: the door's place on her course, its half size, its light, and nothing. */
        public final float[] door = new float[4];
        /** The light she throws on what is near her, linear RGB with its strength in it. */
        public final float[] light = new float[3];
        /** Where on her course that light is, and how far it reaches. */
        public float lightAt;
        public float lightReach;
        /** What the shot does to the eye of someone some 330 m off, metres. */
        public final float[] kick = new float[3];
        /** How many of {@link #cards} there are now. */
        public int cardCount;
        /** The shapes of light, drawn in this order after the blocks. */
        public final Card[] cards = new Card[MAX_CARDS];

        Frame() {
            for (int i = 0; i < MAX_CARDS; i++) {
                cards[i] = new Card();
            }
        }
    }

    /**
     * A ship went or came where this player can see it.
     *
     * @param event the server's event
     * @param now the clock, nanoseconds: the one {@link #frame} is asked by
     * @return whether there is anything to see; false for turbulence, which only her own crew are told of
     */
    public boolean add(Warp.Event event, long now) {
        return false;
    }

    /** Forgets everything: a disconnect, a join, another dimension. */
    public void clear() {
        // Nothing is kept yet.
    }

    /**
     * Drops what is over.
     *
     * @param now the clock
     * @return how many ships are seen going or coming now: {@link #frame} answers for 0 up to this
     */
    public int count(long now) {
        return 0;
    }

    /**
     * One of the ships seen now.
     *
     * @param index which, below what {@link #count} answered for the same {@code now}
     * @param now the clock
     * @param access the viewer's settings
     * @return the frame, written over by the next call for the same index
     */
    public Frame frame(int index, long now, AccessibilityConfig access) {
        return new Frame();
    }

    /**
     * The prototype's {@code conductOutside(o)}: a pure function of its input.
     *
     * @param arriving whether she comes rather than goes
     * @param t seconds since the shot, negative before it
     */
    static void conduct(boolean arriving, double t, boolean emergency, boolean still, boolean dim, boolean colorSafe,
            Frame out) {
        // Not ported yet.
    }
}
