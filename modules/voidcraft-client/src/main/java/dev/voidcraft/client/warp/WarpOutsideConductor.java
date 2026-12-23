package dev.voidcraft.client.warp;

import static dev.voidcraft.client.warp.WarpScript.clamp;
import static dev.voidcraft.client.warp.WarpScript.easeIn;
import static dev.voidcraft.client.warp.WarpScript.easeOut;
import static dev.voidcraft.client.warp.WarpScript.lerp;
import static dev.voidcraft.client.warp.WarpScript.mix;
import static dev.voidcraft.client.warp.WarpScript.smooth;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.warp.WarpScript.Palette;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.EventKind;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;

/**
 * The warp effect's outside conductor (Issue #43, Boreshot): what someone in space near a ship sees as she goes to warp
 * or comes out of it, as numbers. It keeps the server's {@link Warp.Event}s, at most {@link #MAX_SEEN} at once, and
 * answers for each a reused {@link Frame}: the uniforms of the prototype's cubes and the flat shapes of light round
 * them. It names no Minecraft type and draws nothing.
 *
 * <p>{@link #conduct} is the prototype's own function, held to numbers the JavaScript wrote. Round it: a picture is one
 * {@link Warp.Event#show}, from the cage that forms as her field fills to the last block of the shot, and begins
 * wherever it is when this player comes. It goes with her while she flies, waits for her at the end of the spin-up and
 * before the door, fades when the server ends it or says nothing for {@value #SILENCE_SECONDS} s, and is as large as
 * she is.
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
    /**
     * The longest a ship is in her own cage, half beams: a longer one gets a wider cage, or its collars would stand too
     * far apart to be one. And the shortest, or they would stand in one another.
     */
    private static final double LONGEST = 6 * HALF_BEAM;
    private static final double SHORTEST = 1.6 * HALF_BEAM;
    /** The flattest the light round her is, in this frame's units. */
    private static final double LOWEST = .3 * HALF_BEAM;
    private static final double TICK_NANOS = 50_000_000;
    /** Seconds a picture takes to go when the server ends it, and how long it waits for the next word from there. */
    static final double GONE_SECONDS = .6;
    static final double SILENCE_SECONDS = 2;
    /** Seconds the last blocks take to go at the end, and to come up when no flash covers their coming. */
    private static final double FADE_SECONDS = 1;
    private static final double COME_UP_SECONDS = .3;
    /** The end of a spin-up, and the breath a door holds, that a picture waits at until its ship goes or comes. */
    private static final double HELD_GOING = -.02;
    private static final double HELD_COMING = -.11;
    /** Seconds over which what is shown comes round to what the server says; the server says it every 0.25 s. */
    private static final double SETTLE_SECONDS = .15;
    private static final double BUILD_SECONDS = .3;
    /** How far off the prototype's camera is that a shot shakes, in the ship's own units. */
    private static final double KICK_FROM = 330;

    /** A flat shape of light: {@code warp_cards} draws it. {@code uCol2} is white for every one. */
    public static final class Card {
        /** {@link #kind}: a box of light from {@link #from} to {@link #to}. */
        public static final int BEAM = 0;
        /** {@link #kind}: a square ring at {@link #from}, {@link #to} its half sizes. */
        public static final int BLAST = 1;
        /** {@link #kind}: a glare that faces the eye, as wide as the first of {@link #to}. */
        public static final int GLARE = 2;
        /** {@link #kind}: the square door ahead of her or behind. It faces the eye, and only its width counts. */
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
     * {@code cubes} shader. Everything is in the prototype's ship's frame, where {@code +z} is her bow and half her
     * beam is 43: draw it at {@link #x}, {@link #y}, {@link #z}, turned by {@link #attitude} and {@link #scale} times
     * as large. Read it at once; do not keep or change it.
     */
    public static final class Frame {
        /** Where the middle of her box is, or was, in the world. */
        public double x;
        public double y;
        public double z;
        /** Her bow's direction in the world's horizontal plane. */
        public double headingX;
        public double headingZ;
        /** How the ship's frame lies in the world: a unit quaternion, x, y, z and w. */
        public final float[] attitude = {0, 0, 0, 1};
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
        /** {@code uEmg}: 1 for the emergency override, and for a ship thrown out of her warp. */
        public float distress;
        /** {@code uFade}: the blocks' strength; 0 as the last of them goes. */
        public float fade;
        /** {@code uSize}: her half beam, half height and half length, in this frame's units; first the prototype's. */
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

        private void card(int kind, double x0, double y0, double z0, double x1, double y1, double z1, double a0,
                double a1, double a2, double a3) {
            Card card = cards[cardCount++];
            card.kind = kind;
            WarpScript.set(card.from, x0, y0, z0);
            WarpScript.set(card.to, x1, y1, z1);
            System.arraycopy(shotColour, 0, card.colour, 0, 3);
            card.amounts[0] = (float) a0;
            card.amounts[1] = (float) a1;
            card.amounts[2] = (float) a2;
            card.amounts[3] = (float) a3;
        }

        /** Gives the last card a colour between the grooves' and the shot's. */
        private void tint(double t) {
            for (int c = 0; c < 3; c++) {
                cards[cardCount - 1].colour[c] = (float) lerp(grooves[c], shotColour[c], t);
            }
        }

        private void door(double at, double half, double light) {
            door[0] = (float) at;
            door[1] = (float) half;
            door[2] = (float) light;
            door[3] = 0;
        }

        private void light(float[] colour, double strength) {
            for (int c = 0; c < 3; c++) {
                light[c] = (float) (colour[c] * strength);
            }
        }
    }

    private static final double[] EMERGENCY_SHOT = WarpScript.colour("#FFB07C");
    private static final double[] HOT = WarpScript.colour("#FFCE84");
    private static final double[] HOT_EMERGENCY = WarpScript.colour("#FF5A24");
    private static final double[] HOT_SAFE = WarpScript.colour("#FFD890");
    private static final double[] HOT_SAFE_EMERGENCY = WarpScript.colour("#FFB400");

    /** One picture: what the server last said of it, when, and what was shown then. */
    private static final class Picture {
        final Frame frame = new Frame();
        long show;
        EventKind kind;
        Warp.Sighting ship;
        boolean emergency;
        double moment;
        /** When the server last spoke of it, when it was first seen waiting, and when the server ended it. */
        long told;
        long first;
        boolean waited;
        boolean over;
        long overAt;
        /** What was shown when the server last spoke, less what it said: it goes away in a moment. */
        double late;
        double x;
        double y;
        double z;
        /** How she was shown to lie then. */
        final double[] turned = new double[4];

        boolean fresh() {
            return !waited && !over;
        }
    }

    private final Picture[] pictures = new Picture[MAX_SEEN];
    private int seen;

    /** Nothing is seen yet. Every object it will ever answer is made here. */
    public WarpOutsideConductor() {
        for (int i = 0; i < MAX_SEEN; i++) {
            pictures[i] = new Picture();
        }
    }

    /**
     * What the server says of a ship that goes to warp or comes out of it where this player can see it.
     *
     * @param event the server's event
     * @param now the clock, nanoseconds: the one {@link #frame} is asked by
     * @return whether it changes what is seen; false for turbulence, which only her own crew are told of, and for the
     *     end of a picture that is not shown
     */
    public boolean add(Warp.Event event, long now) {
        Objects.requireNonNull(event, "event");
        if (event.kind() == EventKind.TURBULENCE) {
            return false;
        }
        count(now);
        Picture known = event.show() == 0 ? null : find(event.show());
        if (event.kind() == EventKind.OVER) {
            if (known == null || known.over) {
                return false;
            }
            known.over = true;
            known.overAt = now;
            return true;
        }
        if (known == null) {
            if (seen == MAX_SEEN) {
                remove(0);
            }
            known = pictures[seen++];
            known.show = event.show();
            known.first = now;
            known.waited = event.kind().waiting();
            known.over = false;
            known.late = 0;
            known.x = 0;
            known.y = 0;
            known.z = 0;
            known.turned[0] = event.ship().attitude().x();
            known.turned[1] = event.ship().attitude().y();
            known.turned[2] = event.ship().attitude().z();
            known.turned[3] = event.ship().attitude().w();
            hear(known, event, now);
            return true;
        }
        double seconds = seconds(known, now);
        double x = x(known, now);
        double y = y(known, now);
        double z = z(known, now);
        turn(known, now, known.turned);
        hear(known, event, now);
        known.over = false;
        // A shot is on the server's clock from its first moment; what leads up to it comes round to what is said.
        known.late = event.kind().waiting() ? seconds - seconds(known, now) : 0;
        known.x = x - event.x();
        known.y = y - event.y();
        known.z = z - event.z();
        double far = 4 * event.radius();
        if (known.x * known.x + known.y * known.y + known.z * known.z > far * far) {
            known.x = 0;
            known.y = 0;
            known.z = 0;
        }
        return true;
    }

    /**
     * @param event the server's event, not {@link #add}ed yet
     * @return whether it begins a picture, or another part of one, or ends one; false when it only says a wait goes on
     */
    public boolean news(Warp.Event event) {
        Picture known = event.show() == 0 ? null : find(event.show());
        if (event.kind() == EventKind.OVER) {
            return known != null && !known.over;
        }
        return known == null || known.kind != event.kind();
    }

    /**
     * What a client writes in its own log of an event: not where it is, which would give away a ship the player may
     * only have seen the light of.
     *
     * @param event the event
     * @param diagnostics whether this client runs with diagnostics, whose log says where as well
     * @return the line
     */
    public static String note(Warp.Event event, boolean diagnostics) {
        String line = "event=" + event.kind();
        return !diagnostics ? line : line + String.format(Locale.ROOT, " at=(%.1f, %.1f, %.1f) radius=%.1f", event.x(),
                event.y(), event.z(), event.radius());
    }

    private static void hear(Picture picture, Warp.Event event, long now) {
        picture.late = 0;
        picture.kind = event.kind();
        picture.ship = event.ship();
        picture.emergency = event.emergency() || event.kind() == EventKind.DROP_OUT;
        picture.moment = event.moment();
        picture.told = now;
    }

    private Picture find(long show) {
        for (int i = 0; i < seen; i++) {
            if (pictures[i].show == show) {
                return pictures[i];
            }
        }
        return null;
    }

    /** Forgets everything: a disconnect, a join, another dimension. */
    public void clear() {
        seen = 0;
    }

    /**
     * Drops what is over.
     *
     * @param now the clock
     * @return how many ships are seen going or coming now: {@link #frame} answers for 0 up to this
     */
    public int count(long now) {
        for (int i = seen - 1; i >= 0; i--) {
            Picture picture = pictures[i];
            boolean ended = !picture.kind.waiting()
                    && now - picture.told + (long) (picture.moment * TICK_NANOS) >= lasts(picture.kind);
            if (ended || going(picture, now) >= 1) {
                remove(i);
            }
        }
        return seen;
    }

    private void remove(int index) {
        Picture picture = pictures[index];
        System.arraycopy(pictures, index + 1, pictures, index, seen - index - 1);
        pictures[--seen] = picture;
    }

    private static long lasts(EventKind kind) {
        return kind == EventKind.DEPART ? DEPART_NANOS : ARRIVE_NANOS;
    }

    /** How far a picture the server ended, or forgot, is gone: 0 for one that goes on, 1 for one that is over. */
    private static double going(Picture picture, long now) {
        double since = -1;
        if (picture.over) {
            since = (now - picture.overAt) / 1e9;
        }
        if (picture.kind.waiting()) {
            since = Math.max(since, (now - picture.told) / 1e9 - SILENCE_SECONDS);
        }
        return clamp(since / GONE_SECONDS);
    }

    /** Seconds since the shot, negative before it. */
    private static double seconds(Picture picture, long now) {
        double since = Math.max(0, now - picture.told) / 1e9;
        double late = picture.late * Math.exp(-since / SETTLE_SECONDS);
        return switch (picture.kind) {
            // Her field fills steadily, and is told every quarter of a second: walk there from what was shown.
            case FORMING -> -10.5 + 7.5 * picture.moment / Warp.Event.MAX_MOMENT
                    + picture.late * (1 - clamp(since / BUILD_SECONDS));
            case SPINNING_UP -> Math.min(HELD_GOING, -3 + picture.moment / 20 + since + late);
            case OPENING -> Math.min(HELD_COMING, -3 + picture.moment / 20 + since + late);
            default -> picture.moment / 20 + since;
        };
    }

    private static double x(Picture picture, long now) {
        return place(picture, now, picture.ship.x(), picture.ship.velocityX(), picture.x);
    }

    private static double y(Picture picture, long now) {
        return place(picture, now, picture.ship.y(), picture.ship.velocityY(), picture.y);
    }

    private static double z(Picture picture, long now) {
        return place(picture, now, picture.ship.z(), picture.ship.velocityZ(), picture.z);
    }

    /** Where she is now if she flies on as the server last said; what she left behind stays where it is. */
    private static double place(Picture picture, long now, double at, double velocity, double off) {
        double since = Math.max(0, now - picture.told) / 1e9;
        return at + (picture.kind.waiting() ? velocity * Math.min(since, SILENCE_SECONDS) : 0)
                + off * Math.exp(-since / SETTLE_SECONDS);
    }

    /** Between how she lay when the server last spoke and how it says she lies. */
    private static void turn(Picture picture, long now, double[] out) {
        double[] from = picture.turned;
        Rotation to = picture.ship.attitude();
        double left = Math.exp(-Math.max(0, now - picture.told) / 1e9 / SETTLE_SECONDS);
        // The two signs of a quaternion are one attitude: go the short way round.
        double sign = from[0] * to.x() + from[1] * to.y() + from[2] * to.z() + from[3] * to.w() < 0 ? -1 : 1;
        double x = lerp(to.x(), sign * from[0], left);
        double y = lerp(to.y(), sign * from[1], left);
        double z = lerp(to.z(), sign * from[2], left);
        double w = lerp(to.w(), sign * from[3], left);
        double length = Math.sqrt(x * x + y * y + z * z + w * w);
        out[0] = x / length;
        out[1] = y / length;
        out[2] = z / length;
        out[3] = w / length;
    }

    private final double[] turned = new double[4];

    /**
     * One of the ships seen now.
     *
     * @param index which, below what {@link #count} answered for the same {@code now}
     * @param now the clock
     * @param access the viewer's settings
     * @return the frame, written over by the next call for the same index
     */
    public Frame frame(int index, long now, AccessibilityConfig access) {
        Objects.checkIndex(index, seen);
        Picture picture = pictures[index];
        Frame out = picture.frame;
        fit(picture.ship, out);
        double t = seconds(picture, now);
        boolean still = access.motionReduced();
        boolean dim = access.flashReduced();
        conduct(picture.kind.coming(), t, picture.emergency, still, dim, access.colorSafePalette(), out);
        if (picture.kind.waiting()) {
            if (picture.moment > 0 || picture.told != picture.first) {
                out.fade *= smooth(0, COME_UP_SECONDS, (now - picture.first) / 1e9);
            }
        } else {
            double end = lasts(picture.kind) / 1e9;
            out.fade *= 1 - smooth(end - FADE_SECONDS, end, t);
            if ((still || dim) && picture.fresh()) {
                // The flash hides the blocks' coming from everyone else.
                out.fade *= smooth(0, COME_UP_SECONDS, (now - picture.first) / 1e9);
            }
            if (!picture.kind.coming()) {
                shotLight(t, still, dim, out);
            }
        }
        double gone = going(picture, now);
        if (gone > 0) {
            weaken(out, 1 - gone);
        }
        if (access.shakeReduced()) {
            Arrays.fill(out.kick, 0);
        }
        out.x = x(picture, now);
        out.y = y(picture, now);
        out.z = z(picture, now);
        turn(picture, now, turned);
        for (int i = 0; i < 4; i++) {
            out.attitude[i] = (float) turned[i];
        }
        out.headingX = 2 * (turned[0] * turned[2] + turned[3] * turned[1]);
        out.headingZ = 1 - 2 * (turned[0] * turned[0] + turned[1] * turned[1]);
        return out;
    }

    /**
     * What the shots seen now do to the view of someone at a place.
     *
     * @param now the clock
     * @param access the viewer's settings
     * @param x where they are in the world
     * @param y the same
     * @param z the same
     * @param out the turn of their view, radians: to the side, and up
     */
    public void shake(long now, AccessibilityConfig access, double x, double y, double z, float[] out) {
        out[0] = 0;
        out[1] = 0;
        int shown = count(now);
        for (int i = 0; i < shown; i++) {
            if (pictures[i].kind.waiting()) {
                continue;
            }
            Frame frame = frame(i, now, access);
            double dx = (x - frame.x) / frame.scale;
            double dy = (y - frame.y) / frame.scale;
            double dz = (z - frame.z) / frame.scale;
            double turn = Math.min(1, KICK_FROM / Math.sqrt(dx * dx + dy * dy + dz * dz)) / KICK_FROM;
            out[0] += (float) (frame.kick[0] * turn);
            out[1] += (float) (frame.kick[1] * turn);
        }
    }

    /** Fits the prototype's cage to a real hull: how large its unit is, and how high and long she is in it. */
    private static void fit(Warp.Sighting ship, Frame out) {
        double scale = Math.max(Math.max(ship.halfBeam() / HALF_BEAM, ship.halfHeight() / HALF_HEIGHT),
                ship.halfLength() / LONGEST);
        out.scale = (float) scale;
        out.size[0] = (float) HALF_BEAM;
        out.size[1] = (float) Math.max(LOWEST, ship.halfHeight() / scale);
        out.size[2] = (float) Math.max(SHORTEST, ship.halfLength() / scale);
    }

    /**
     * The light the shot of a departure throws on the hulls beside it. The prototype has none, for its one hull is gone
     * by then; this is the light of its arrivals, the other way along her course.
     */
    private static void shotLight(double t, boolean still, boolean dim, Frame out) {
        double strength = still ? 1.2 * smooth(0, .5, t) * (1 - smooth(.6, 1.8, t))
                : 1.5 * Math.exp(-t / 1.5) + (dim ? 0 : 7 * Math.exp(-t / .35));
        out.light(out.shotColour, strength * out.fade * (dim ? .24 * smooth(0, .30, t) : 1));
        out.lightAt = still ? 0 : (float) lerp(-60, out.size[2] * 1.3, easeOut(t / 1.2, 3));
        out.lightReach = 170;
    }

    /** Takes {@code left} of everything it is, and all of its light. */
    private static void weaken(Frame out, double left) {
        out.fade *= left;
        out.glow *= left;
        out.shot *= left;
        out.door[2] *= left;
        for (int c = 0; c < 3; c++) {
            out.light[c] *= left;
        }
        for (int i = 0; i < out.cardCount; i++) {
            out.cards[i].amounts[0] *= left;
            if (out.cards[i].kind == Card.DOOR) {
                out.cards[i].amounts[1] *= left;
            }
        }
    }

    /**
     * The prototype's {@code conductOutside(o)}: a pure function of its input.
     *
     * @param arriving whether she comes rather than goes
     * @param t seconds since the shot, negative before it
     */
    static void conduct(boolean arriving, double t, boolean emergency, boolean still, boolean dim, boolean colorSafe,
            Frame out) {
        Palette palette = WarpScript.palette(emergency, colorSafe);
        double[] shot = emergency && !colorSafe ? EMERGENCY_SHOT : palette.fire[WarpScript.AHEAD];
        double[] hot = colorSafe ? emergency ? HOT_SAFE_EMERGENCY : HOT_SAFE : emergency ? HOT_EMERGENCY : HOT;
        double[] cool = palette.load[WarpScript.GROOVES];
        double[] shade = palette.load[WarpScript.ABEAM];
        double[] grooves = t < 0 ? cool : hot;
        mix(out.shotColour, shot, shot, 0, 1);
        mix(out.grooves, grooves, grooves, 0, 1);
        mix(out.shade, shade, shade, 0, 1);
        mix(out.cooled, cool, cool, 0, 1);
        out.seconds = (float) t;
        out.arriving = arriving ? 1 : 0;
        out.calm = still ? 1 : 0;
        out.distress = emergency ? 1 : 0;
        out.fade = 1;
        out.shot = 0;
        Arrays.fill(out.light, 0);
        out.lightAt = 0;
        out.lightReach = 120;
        out.cardCount = 0;
        double kick = still || t < 0 ? 0 : Math.exp(-t / .35);
        WarpScript.set(out.kick, kick * 1.6 * Math.sin(t * 47), kick * 2.2 * Math.sin(t * 39),
                kick * 1.2 * Math.sin(t * 33));
        double power = !dim ? 1 : .24 * (t < 0 ? 1 : smooth(0, .30, t));
        if (arriving) {
            arrive(t, still, dim, power, out);
        } else {
            depart(t, still, dim, power, out);
        }
    }

    private static void depart(double t, boolean still, boolean dim, double power, Frame out) {
        double beam = out.size[0];
        double height = out.size[1];
        double length = out.size[2];
        double c = clamp((t + 10.5) / 7.5);
        double s = t + 3;
        double spun = smooth(.2, 1.9, s);
        double hush = smooth(1.95, 2.3, s);
        double strike = smooth(2.8, 3, s);
        out.built = (float) (c * 1.03);
        out.locked = (float) (s < 0 ? 0
                : easeOut((s - .1) / .36, 3) + easeOut((s - .52) / .36, 3) + easeOut((s - .94) / .36, 3));
        out.glow = (float) ((.15 + .75 * c + 1.4 * spun) * (1 - hush * .97));
        double at = length * 16;
        double half = beam * 2.6;
        double wide = half / .62;
        if (t < 0) {
            double open = smooth(.9, 2.0, s);
            out.door(at, half, .9 * open * (1 - .82 * hush) + 1.6 * strike * (dim ? .3 : 1));
            if (open > 0) {
                out.card(Card.DOOR, 0, 0, at, wide * lerp(.02, 1, easeOut(open, 4)), wide, 0,
                        .75 * open * (1 - .93 * hush) + .7 * strike, .9 * open * (1 - .35 * hush), 0,
                        still ? 0 : s + 8 * strike);
                out.card(Card.GLARE, 0, 0, at - 2, half * 5, 0, 0,
                        .22 * open * (1 - .95 * hush) + .4 * strike * (dim ? .2 : 1), 1, 5, 0);
            }
            // Light gathers in her drives and along her axis.
            out.card(Card.BEAM, -15, -15, -length * 1.05, 15, 15,
                    lerp(-length, at, easeIn((s - .6) / 1.4, 2)), .16 * spun * (1 - hush), 3.2, 0, .6);
            out.tint(0);
            out.light(out.grooves, 2.2 * spun * (1 - hush) + .3 * c * (1 - hush));
            out.lightAt = (float) (-length * .6);
            if (strike > 0) {
                out.card(Card.BEAM, -beam * 1.05, -height * .62, -length * 1.05, beam * 1.05,
                        height * .62, lerp(-length, length * 1.05, strike),
                        (dim ? .08 : .55) * strike, 1.6, 0, 1.2);
            }
            return;
        }
        if (still) {
            // Nothing leaves: she is wrapped in light, and the light goes.
            double f = smooth(0, .5, t) * (1 - smooth(.6, 1.8, t));
            out.card(Card.BEAM, -beam * 1.5, -height * 1.2, -length * 1.5, beam * 1.5,
                    height * 1.2, length * 1.5, .6 * f * power, 1.5, -1, 1);
            out.shot = (float) (f * .4);
            out.door(at, half, .6 * (1 - smooth(.6, 2, t)));
            out.card(Card.DOOR, 0, 0, at, wide, wide * lerp(1, .02, smooth(.8, 2, t)), 0,
                    .5 * (1 - smooth(.8, 2, t)), .8 * (1 - smooth(1.2, 2.2, t)), 0, 0);
            return;
        }
        double speed = length * 26;
        double head = -length + speed * t + length * 2;
        double tail = -length + speed * Math.max(t - .05, 0);
        double slug = 1 - smooth(.24, .42, t);
        if (slug > 0) {
            out.card(Card.BEAM, -beam * .9, -height * .7, Math.min(tail, at - 60), beam * .9,
                    height * .7, Math.min(head, at), 2.4 * slug * power, 2.6, .35, 3);
        }
        // The wake: a square column that thins to a wire.
        double wake = Math.exp(-t / .55);
        double thin = beam * lerp(.55, .05, easeOut(t / 1.4, 3));
        out.card(Card.BEAM, -thin, -thin, -length, thin, thin, Math.min(head, at), 1.5 * wake * power, 2.2, 0,
                2.4);
        out.tint(wake);
        out.card(Card.BEAM, -beam * 2, -beam * 2, -length * 1.1, beam * 2, beam * 2,
                Math.min(head, at), .20 * (1 - smooth(0, .9, t)) * power, 2.6, 0, 0);
        out.tint(0);
        out.shot = (float) ((2.6 * Math.exp(-t / .16) + .5 * Math.exp(-t / .8)) * power);
        if (!dim) {
            out.card(Card.GLARE, 0, 0, -length * .3, length * 4.2 * (1 + t * 2), 0, 0,
                    1.5 * Math.exp(-t / .07), 1, 3.6, 0);
        }
        blast(out, t, dim, length * -1.06, 0, 1.5, 1);
        blast(out, t - .10, dim, length * 2.2, 0, 1.7, .8);
        double shut = 1 - smooth(.30, .62, t);
        out.door(at, half, 3 * Math.exp(-Math.max(t - .2, 0) / .12) * power * shut);
        if (shut > 0) {
            out.card(Card.DOOR, 0, 0, at, wide * shut, wide * (.02 + .98 * shut), 0, 1.6 * shut * power, 1.5, 0,
                    12 + t * 9);
        }
        double wink = Math.exp(-Math.pow((t - .26) / .11, 2));
        out.card(Card.GLARE, 0, 0, at, half * 9, 0, 0, 1.1 * wink * power, 1, 5, 0);
    }

    /** A square of light thrown off a collar, {@code x} seconds ago, that spreads and goes. */
    private static void blast(Frame out, double x, boolean dim, double z, double drift, double reach,
            double strength) {
        double f = (1 - smooth(.1, .95, x)) * Math.exp(-x * 1.8);
        if (x <= 0 || f <= 0) {
            return;
        }
        double r = out.size[0] * (1.6 + reach * 4.2 * (1 - Math.exp(-x * 1.15)));
        out.card(Card.BLAST, 0, 0, z + drift * (1 - Math.exp(-x * 2)), r, r, 0,
                strength * 1.5 * f * (dim ? .4 * smooth(0, .25, x) : 1), .085, .6, 2 / 56.0);
        out.tint(Math.exp(-x * 3));
    }

    private static void arrive(double t, boolean still, boolean dim, double power, Frame out) {
        double beam = out.size[0];
        double height = out.size[1];
        double length = out.size[2];
        double at = -length * 4.8;
        double half = beam * 2.1;
        double wide = half / .62;
        out.built = (float) (clamp((t + 1.5) / 1.25) * 1.03);
        out.locked = 3;
        out.glow = (float) (.9 * smooth(-1.6, -.4, t) * (1 - smooth(-.35, -.12, t)));
        if (t < 0) {
            // A hairline, a door, a held breath.
            double line = smooth(-2.9, -2.2, t);
            double open = smooth(-1.7, -.9, t);
            double hush = smooth(-.42, -.2, t);
            if (line > 0) {
                out.card(Card.DOOR, 0, 0, at, wide * Math.max(.012, easeOut(open, 4)), wide * line, 0,
                        .75 * open * (1 - .85 * hush), 1.1 * line * (1 - .4 * hush), 0, still ? 0 : -t * 1.5);
            }
            out.card(Card.GLARE, 0, 0, at + 2, half * 5, 0, 0, .24 * (.25 * line + open) * (1 - .9 * hush), 1, 5, 0);
            out.door(at, half, .9 * open * (1 - .85 * hush));
            double in = clamp((t + .10) / .10);
            if (in > 0 && !still) {
                out.card(Card.BEAM, -beam * .9, -height * .7, at, beam * .9, height * .7,
                        lerp(at, length * 1.05, in), 2.2 * power, 2.6, .35, 3);
            }
            return;
        }
        double drain = still ? smooth(0, 1.4, t) : easeOut(t / .42, 2);
        double bow = length * 1.08;
        double f = 1 - drain;
        if (f > 0) {
            out.card(Card.BEAM, -beam * 1.1, -height * .8, still ? -bow : lerp(at, -bow, smooth(0, .12, t)),
                    beam * 1.1, height * .8, lerp(bow, -length * .9, still ? 0 : drain),
                    (still ? .7 : 2.6) * f * power, 1.9, still ? -1 : 0, 2.2);
        }
        if (!still) {
            double wake = Math.exp(-t / .5);
            double thin = beam * lerp(.5, .04, easeOut(t / 1.2, 3));
            out.card(Card.BEAM, -thin, -thin, at, thin, thin, -length * .95, 1.5 * wake * power, 2.2, 0, 2.4);
            out.tint(wake);
        }
        out.shot = (float) ((still ? .3 * (1 - smooth(.5, 2, t))
                : 2.4 * Math.exp(-t / .18) + .55 * Math.exp(-t / 1.1)) * power);
        out.light(out.shotColour, (still ? 1.2 * (1 - smooth(.3, 2.4, t))
                : 7 * Math.exp(-t / .35) + 1.5 * Math.exp(-t / 1.5)) * power);
        out.lightAt = (float) lerp(60, -length * 1.3, easeOut(t / 1.2, 3));
        out.lightReach = 170;
        if (!dim && !still) {
            out.card(Card.GLARE, 0, 0, length * .7, length * 3.8 * (1 + t * 2), 0, 0,
                    1.5 * Math.exp(-t / .075), 1, 3.6, 0);
        }
        if (!still) {
            blast(out, t, dim, length * 1.02, length * .5, 1.6, 1);
        }
        double shut = 1 - smooth(.25, .9, t);
        out.door(at, half, 2.2 * shut * Math.exp(-t / .4) * power);
        if (shut > 0) {
            out.card(Card.DOOR, 0, 0, at, wide * (.02 + .98 * shut), wide * Math.min(1, shut * 1.6), 0,
                    1.6 * shut * power, 1.3 * shut, 0, still ? 0 : -t * 3);
        }
    }
}
