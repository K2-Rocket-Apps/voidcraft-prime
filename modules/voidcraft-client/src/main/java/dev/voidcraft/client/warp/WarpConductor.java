package dev.voidcraft.client.warp;

import static dev.voidcraft.client.warp.WarpScript.bell;
import static dev.voidcraft.client.warp.WarpScript.clamp;
import static dev.voidcraft.client.warp.WarpScript.easeIn;
import static dev.voidcraft.client.warp.WarpScript.easeOut;
import static dev.voidcraft.client.warp.WarpScript.lerp;
import static dev.voidcraft.client.warp.WarpScript.mix;
import static dev.voidcraft.client.warp.WarpScript.smooth;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.warp.WarpScript.Palette;
import dev.voidcraft.client.warp.WarpVisuals.Stage;
import java.util.Arrays;
import java.util.Objects;

/**
 * The warp effect's conductor (Issue #43, Boreshot): what the crew see from inside, as numbers. {@link WarpVisuals}
 * says when the warp is shown; this says how it looks at that moment: every uniform of the sky's shader, the light it
 * throws into the ship's rooms, and what it does to the view. It names no Minecraft type and draws nothing.
 *
 * <p>Two parts. {@link #conduct} is the prototype's own function ({@code verification/warp-visuals/boreshot}), a pure
 * function of its input, held to numbers the JavaScript wrote. {@link #frame} feeds it from the ship's records and adds
 * what a page that always plays the same film does not need: the picture eases in and out where a warp is joined or let
 * go, the view goes back as the bore does, the clocks wrap where the shader cannot show it, and with reduced flash the
 * light in the rooms changes no faster than {@link #ROOM_LIGHT_RATE}.
 *
 * <p>No object is made for a frame: {@link #frame} answers the same {@link Frame} every time. Not thread safe; the
 * client thread owns it.
 */
public final class WarpConductor {

    /** Rows of wall a second in steady transit. */
    static final double SPEED = 2.9;
    /** Rows the shot adds, and how fast that speed bleeds off, seconds. */
    static final double KICK = 120;
    static final double KICK_SECONDS = .62;
    /** Seconds from the exit's first frame to going through the muzzle: what a drop-out's sound has to land on. */
    public static final double MUZZLE_SECONDS = .46;
    /** With reduced flash, the most any channel of the room light changes in a second. */
    public static final double ROOM_LIGHT_RATE = 1.0;
    /** {@link Frame#pulse} comes round here: the grooves' pattern repeats every 100 of {@code pulse * 0.022}. */
    static final double PULSE_PERIOD = 100 / .022;
    /** {@link Frame#tracerTravel} comes round here, and the tracers are faded out over this much either side of it. */
    static final double TRACER_PERIOD = 65_536;
    static final double TRACER_FADE = 90;
    /** Seconds the picture takes to come up when nobody saw it begin, and to go when a warp is stood down. */
    static final double APPEAR_SECONDS = .5;
    /** A spin-up the server has not finished yet holds its last frame. */
    private static final double SPIN_SECONDS = WarpVisuals.SPIN_UP_NANOS / 1e9;
    /** The row the walls are counted from, as the prototype has it. */
    private static final int FIRST_ROW = 4000;
    /** Trips differ by where in the wall pattern they start: this many places. */
    private static final int SEEDS = 4096;

    /** What {@link #conduct} is told. Mutable, so that a frame makes no object. */
    static final class Input {
        Stage stage = Stage.NONE;
        /** Seconds in the stage. */
        double t;
        /** Seconds the picture has been up: what flickers and pulses run on. */
        double clock;
        /** How full the field is while charging, 0 to 1. */
        double charge;
        /** How far along the trip, 0 to 1. */
        double progress;
        /** Seconds the transit lasted, in the exit. */
        double duration;
        /** Seconds since turbulence struck, or a negative number for none. */
        double turbulence = -1;
        boolean emergency;
        /** The warp failed: an ordinary warp's exit is then as violent as an emergency one's. */
        boolean fault;
        boolean reducedMotion;
        boolean reducedFlash;
        boolean colorSafe;
        /** Rows added to the walls' count, so two trips do not look alike. */
        double seed;
        /** Where the pulses in the grooves were as she was shot. */
        double pulseAtShot;
        // The rest is for frame(), not for conduct().
        /** Her course in the world's horizontal plane, unit length, or zero for none. */
        double headingX;
        double headingZ;
        /** The warp's number, which picks its wall pattern. */
        long request;
        /** Seconds since the picture was put up from nothing. */
        double appeared;
        /** How far a charge or a spin-up that was stood down has gone, 0 to 1. */
        double lettingGo;
    }

    /**
     * One frame. Every field with a {@code u} name is that uniform of the prototype's {@code warp_sky.glsl}, ready to
     * set. Read it at once: the next call writes over it. Do not keep or change it.
     */
    public static final class Frame {
        /** Whether anything is shown. When false every other number is zero and nothing may be drawn. */
        public boolean shown;
        /** The stage the picture is in; {@link Stage#NONE} when nothing is shown. */
        public Stage stage = Stage.NONE;
        /** Her course in the world's horizontal plane, unit length: the bore's {@code +z}. */
        public double headingX;
        public double headingZ;
        /** {@code uK0}: the wall row she is in. A whole number, so a long trip loses no precision. */
        public int row;
        /** {@code uZf}: how far through that row, 0 to 1. */
        public float rowShare;
        /** {@code uLz}: how long a row is drawn, in cells: the shot's stretch. */
        public float rowLength;
        /** {@code uR}: the bore's half width, cells. */
        public float halfWidth;
        /** {@code uOpen}: how far the shot throws the walls open, cells. */
        public float thrownOpen;
        /** {@code uWave}: a wave through the walls: its row from her, height, width and light. */
        public final float[] wave = new float[4];
        /** {@code uPlace}: how much of the wall has been placed, 0 to 1. */
        public float placed;
        /** {@code uEnd}: the last row that exists, counted from hers; large when there is no end. */
        public int lastRow;
        /** {@code uGap}: how much of the wall stands open. */
        public float gap;
        /** {@code uRoll}: the bore's roll, radians. */
        public float roll;
        /** {@code uTime}: seconds the picture has been up. */
        public float time;
        /** {@code uCalm}: 1 when nothing may flicker. */
        public float calm;
        /** {@code uEmg}: 0 for an ordinary warp, 1 for an emergency one, up to 2 as the bore caves in. */
        public float distress;
        /** {@code uFog}. */
        public float fog;
        /** {@code uDeep}: 1 when what is behind the walls is subspace, 0 when it is the ordinary sky. */
        public float deep;
        /** {@code uVoid}: how far the sky ahead is blacked out. */
        public float blackout;
        /** {@code uColF}: the light ahead, linear RGB. */
        public final float[] ahead = new float[3];
        /** {@code uColG}: the light in the grooves. */
        public final float[] grooves = new float[3];
        /** {@code uColS}: the walls abeam. */
        public final float[] abeam = new float[3];
        /** {@code uColA}: astern. */
        public final float[] astern = new float[3];
        /** {@code uMuz}: how bright the square of light ahead is. */
        public float muzzle;
        /** {@code uHalo}: its glow. */
        public float halo;
        /** {@code uCore}: its solid middle. */
        public float core;
        /** {@code uMuzS}: its size. */
        public float muzzleSize;
        /** {@code uAim}: where it is, off her bow. */
        public final float[] aim = new float[2];
        /** {@code uGrv}: how bright the grooves are. */
        public float grooveLight;
        /** {@code uPulse}: how far the pulses in the grooves have run; it comes round without a jump. */
        public float pulse;
        /** {@code uLit}: the furthest row the charge has lit. */
        public float litRow;
        /** {@code uHeat}: how hot the walls glow. */
        public float heat;
        /** {@code uTrace}: how bright the tracers are. */
        public float tracers;
        /** {@code uTraceT}: how far the tracers have run; it comes round while they are faded out. */
        public float tracerTravel;
        /** {@code uFlash}: the white of the shot; always 0 with reduced flash. */
        public float flash;
        /** {@code uFront}: the shock front: its angle off the bow, radians, and its strength. */
        public final float[] front = new float[2];
        /** {@code uRim}: the light on the edges of the blocks near her. */
        public float rim;
        /** {@code uExpo}: how far the eye is stopped down: 1 is open. */
        public float exposure;
        /** {@code uAlpha}: the whole effect over the sky behind it. */
        public float alpha;
        /** {@code uDebris}: how much of the broken blocks is drawn. */
        public float debris;
        /** {@code uDebrisT}: how far they have flown. */
        public float debrisFlight;
        /** The light that comes in at the forward windows, linear RGB, its strength already in it. */
        public final float[] roomAhead = new float[3];
        /** The light that comes in at the side and top windows, linear RGB, its strength already in it. */
        public final float[] roomAbeam = new float[3];
        /** How strong the light in her rooms is: 0 none, about 0.7 in transit, above 3 for the shot's one frame. */
        public float room;
        /** What to add to the view's yaw, pitch and roll, radians. */
        public final float[] shake = new float[3];
        /** What to widen the field of view by: multiply it by {@code 1 + viewKick}. */
        public float viewKick;

        private double z;
        /** The last row of the bore, counted like {@link #z}, or NaN for none. */
        private double end;

        void clear() {
            shown = false;
            stage = Stage.NONE;
            headingX = 0;
            headingZ = 0;
            blank();
        }

        private void blank() {
            row = 0;
            rowShare = 0;
            rowLength = 0;
            halfWidth = 0;
            thrownOpen = 0;
            Arrays.fill(wave, 0);
            placed = 0;
            lastRow = 0;
            gap = 0;
            roll = 0;
            time = 0;
            calm = 0;
            distress = 0;
            fog = 0;
            deep = 0;
            blackout = 0;
            Arrays.fill(ahead, 0);
            Arrays.fill(grooves, 0);
            Arrays.fill(abeam, 0);
            Arrays.fill(astern, 0);
            muzzle = 0;
            halo = 0;
            core = 0;
            muzzleSize = 0;
            Arrays.fill(aim, 0);
            grooveLight = 0;
            pulse = 0;
            litRow = 0;
            heat = 0;
            tracers = 0;
            tracerTravel = 0;
            flash = 0;
            Arrays.fill(front, 0);
            rim = 0;
            exposure = 0;
            alpha = 0;
            debris = 0;
            debrisFlight = 0;
            Arrays.fill(roomAhead, 0);
            Arrays.fill(roomAbeam, 0);
            room = 0;
            Arrays.fill(shake, 0);
            viewKick = 0;
        }
    }

    private static final double[] BREECH_BEATS = {.10, .52, .94};
    /** The colour of the light ahead before she has any of her own. */
    private static final double[] STARLIGHT = WarpScript.colour("#BFDCFF");

    private final Input input = new Input();
    private final Frame frame = new Frame();
    /** The room light last answered, ahead, abeam and its strength, and when: what reduced flash follows on from. */
    private final float[] lastRoom = new float[7];
    private long lastRoomAt;
    private boolean lastRoomHeld;

    /**
     * The frame to draw now.
     *
     * @param visuals what the ship's records say
     * @param now the clock the records were accepted by ({@link WarpClock}), nanoseconds
     * @param access the viewer's settings: reduced motion, reduced flash, the colour-safe palette and reduced shake
     * @return the frame, the same object every time; when {@link Frame#shown} is false draw nothing
     */
    public Frame frame(WarpVisuals visuals, long now, AccessibilityConfig access) {
        Objects.requireNonNull(access, "access");
        Input in = input;
        if (!visuals.feed(now, in) || in.headingX == 0 && in.headingZ == 0) {
            frame.clear();
            lastRoomHeld = false;
            return frame;
        }
        boolean exit = in.stage == Stage.EXIT;
        if (in.stage == Stage.SPIN) {
            in.t = Math.min(in.t, SPIN_SECONDS);
        }
        in.reducedMotion = access.motionReduced();
        in.reducedFlash = access.flashReduced();
        in.colorSafe = access.colorSafePalette();
        in.seed = Math.floorMod(in.request * 2_654_435_761L >>> 12, (long) SEEDS);
        // The pulses run on through the shot from where the spin-up left them.
        in.pulseAtShot = 6 * Math.max(0, in.clock - in.duration - in.t) + (in.reducedMotion ? 8.4 : 70);
        conduct(in, frame);
        frame.shown = true;
        frame.stage = in.stage;
        frame.headingX = in.headingX;
        frame.headingZ = in.headingZ;
        double presence = smooth(0, APPEAR_SECONDS, in.appeared) * (1 - in.lettingGo);
        frame.alpha *= presence;
        dimRoom(exit ? presence * (1 - smooth(1.3, WarpVisuals.EXIT_NANOS / 1e9, in.t)) : presence);
        // The view goes with the bore: held wide, narrow or shaking after it, it would snap back in the last frame.
        frame.viewKick *= frame.alpha;
        for (int turn = 0; turn < 3; turn++) {
            frame.shake[turn] = access.shakeReduced() ? 0 : frame.shake[turn] * frame.alpha;
        }
        steadyRoom(now, access.flashReduced());
        return frame;
    }

    private void dimRoom(double by) {
        frame.room *= by;
        for (int c = 0; c < 3; c++) {
            frame.roomAhead[c] *= by;
            frame.roomAbeam[c] *= by;
        }
    }

    /** With reduced flash the room light follows no faster than {@link #ROOM_LIGHT_RATE}, whatever the stages do. */
    private void steadyRoom(long now, boolean reducedFlash) {
        if (!lastRoomHeld) {
            Arrays.fill(lastRoom, 0);
            lastRoomAt = now;
        }
        float most = reducedFlash ? (float) (ROOM_LIGHT_RATE * Math.max(0, now - lastRoomAt) / 1e9)
                : Float.MAX_VALUE;
        for (int c = 0; c < 3; c++) {
            frame.roomAhead[c] = lastRoom[c] = follow(lastRoom[c], frame.roomAhead[c], most);
            frame.roomAbeam[c] = lastRoom[3 + c] = follow(lastRoom[3 + c], frame.roomAbeam[c], most);
        }
        frame.room = lastRoom[6] = follow(lastRoom[6], frame.room, most);
        lastRoomAt = now;
        lastRoomHeld = true;
    }

    private static float follow(float from, float to, float most) {
        return from + Math.max(-most, Math.min(most, to - from));
    }

    /**
     * The prototype's {@code conduct(o)}: a pure function of its input. It answers the prototype's numbers but in three
     * places. Reduced motion does not narrow the view in the spin-up. A trip cut short after a second or two runs into
     * its exit without a jump, where the prototype only ever ran 34 seconds. And an ordinary warp can fail
     * ({@link Input#fault}).
     */
    static void conduct(Input in, Frame out) {
        out.blank();
        Palette palette = WarpScript.palette(in.emergency, in.colorSafe);
        out.z = FIRST_ROW + in.seed;
        out.end = Double.NaN;
        out.lastRow = 9999;
        out.rowLength = 1.7f;
        out.halfWidth = 9.2f;
        out.wave[2] = .2f;
        out.placed = 1;
        out.fog = .010f;
        out.muzzleSize = .030f;
        out.litRow = 999;
        out.exposure = 1;
        out.alpha = 1;
        out.time = (float) in.clock;
        out.distress = in.emergency ? 1 : 0;
        out.calm = in.reducedMotion || in.reducedFlash && in.emergency ? 1 : 0;
        double room = switch (in.stage) {
            case CHARGE -> charge(in, palette, out);
            case SPIN -> spin(in, palette, out);
            case TRANSIT, EXIT -> transit(in, palette, out);
            case NONE -> 0;
        };
        double row = Math.floor(out.z);
        out.row = (int) row;
        out.rowShare = (float) (out.z - row);
        if (!Double.isNaN(out.end)) {
            out.lastRow = (int) (out.end - row);
        }
        out.room = (float) room;
        double windows = .75 + .25 * clamp(out.muzzle);
        double sides = room * .95 * Math.max(out.exposure, .2);
        for (int c = 0; c < 3; c++) {
            out.roomAhead[c] = (float) ((out.ahead[c] * windows + out.grooves[c] * .12) * room * 1.25);
            out.roomAbeam[c] = (float) ((out.grooves[c] * .30 + out.abeam[c] * 1.8) * sides);
        }
    }

    /** The walls are placed round her, ring by ring, as the field fills. */
    private static double charge(Input in, Palette palette, Frame out) {
        double c = clamp(in.charge);
        double hurt = in.emergency ? 1 : 0;
        out.placed = (float) c;
        out.lastRow = 44;
        out.fog = .004f;
        out.grooveLight = (float) ((.35 + .75 * c)
                * (1 - .13 * hurt * (1 - Math.sin(in.clock * 2.1) * (1 - smooth(.9, 1, c)))));
        out.litRow = (float) (-4 + 54 * c);
        out.muzzle = .20f;
        out.pulse = wrap(in.clock * 6, PULSE_PERIOD);
        mix(out.ahead, STARLIGHT, palette.load[WarpScript.AHEAD], hurt * .5, 1);
        load(palette, .55, .5, out);
        return .10 + .10 * c;
    }

    /** The breech locks in three beats, the light gathers to a point, everything goes dark, and it strikes. */
    private static double spin(Input in, Palette palette, Frame out) {
        double s = in.t;
        boolean still = in.reducedMotion;
        out.lastRow = 44;
        out.fog = .004f;
        double half = 9.2;
        for (double beat : BREECH_BEATS) {
            double x = (s - beat) / .42;
            if (x > 0) {
                half -= .42 * easeOut(x * 2.2, 3);
                if (x < 1.15) {
                    wave(out, lerp(-34, 46, x), still ? .35 : 1.25, still ? .10 : .22,
                            (in.reducedFlash ? .5 : 1) * 1.5 * (1 - smooth(.75, 1.15, x)));
                }
            }
        }
        double spun = smooth(.2, 1.9, s);
        double hush = smooth(1.95, 2.30, s);
        double strike = smooth(2.80, 3.0, s);
        mix(out.ahead, STARLIGHT, palette.load[WarpScript.AHEAD],
                Math.max(in.emergency ? .5 : 0, smooth(.55, 1.05, s)), 1);
        out.grooveLight = (float) (lerp(in.emergency ? .96 : 1.10, 2.0, spun) * (1 - hush));
        out.pulse = wrap(in.clock * 6 + 70 * spun * spun * (still ? .12 : 1), PULSE_PERIOD);
        out.blackout = (float) smooth(.95, 1.5, s);
        load(palette, lerp(.55, .9, spun) * (1 - .93 * hush), .5 * (1 - .9 * hush), out);
        out.muzzle = (float) ((.20 * (1 - smooth(.6, 1.2, s)) + .40 * smooth(.9, 1.9, s)) * (1 - hush));
        boolean starlit = s < .90;
        out.halo = starlit ? 0 : 1;
        out.core = starlit ? 0 : 1;
        out.muzzleSize = (float) lerp(lerp(.006, .090, easeOut((s - .90) / .62, 3)), .012, smooth(2.2, 2.9, s));
        out.rim = (float) (.7 * smooth(1.5, 2.1, s) * (1 - .72 * hush) + (in.reducedFlash ? .5 : 2.2) * strike);
        if (!still) {
            half -= .6 * hush;
            WarpScript.set(out.shake, .0012 * spun * (1 - hush) * Math.sin(in.clock * 61),
                    .0010 * spun * (1 - hush) * Math.sin(in.clock * 53 + 1), 0);
            // The prototype's notes say reduced motion never moves the view; its code left this one in.
            out.viewKick = (float) (-.05 * hush);
        }
        out.halfWidth = (float) half;
        return lerp(lerp(.20, .62, spun), .035, hush) + .10 * strike;
    }

    /** The shot, the trip, and the way out. */
    private static double transit(Input in, Palette palette, Frame out) {
        boolean exiting = in.stage == Stage.EXIT;
        boolean still = in.reducedMotion;
        boolean dim = in.reducedFlash;
        boolean hurt = in.emergency;
        // In the exit the trip's own clock has stopped: what it had come to is what the exit starts from.
        double tau = exiting ? in.duration : in.t;
        double p = clamp(in.progress);
        double hot = Math.exp(-tau / 1.5);
        double caveIn = exiting && (hurt || in.fault) ? smooth(0, .42, in.t) : 0;
        tripColours(palette, WarpScript.palette(true, in.colorSafe), in, p, hot, caveIn, out);
        double speed = still ? .22 : SPEED * (hurt ? 1.25 : 1);
        double z = FIRST_ROW + in.seed + speed * tau + (still ? 0 : KICK * (1 - Math.exp(-tau / KICK_SECONDS)));
        out.rowLength = (float) (still ? 1.25 : 1.7 + 15 * Math.exp(-tau / .42));
        out.deep = 1;
        double gap = lerp(0, hurt ? .50 : .46, smooth(.4, 3, tau));
        double fog = lerp(.0045, hurt ? .020 : .0155, smooth(.3, 3, tau));
        // The walls are thrown open by the shot, overshoot, and close to the running bore.
        out.thrownOpen = (float) (still ? 0 : 7 * Math.exp(-tau * 2.1) * (Math.cos(tau * 4.2) * .6 + .4)
                * (1 - Math.exp(-tau * 26)));
        double half = 9.2;
        double roll = still ? 0 : (.17 + .20 * Math.sin(tau * .071 + .4) + .07 * Math.sin(tau * .193))
                * smooth(0, 5, tau);
        double sway = still ? 0 : smooth(1, 6, tau);
        double aimX = .012 * Math.sin(tau * .23) * sway;
        double aimY = .010 * Math.sin(tau * .31 + 1) * sway;
        double breathe = 1 + .10 * Math.sin(tau * .37) + .06 * Math.sin(tau * .91);
        double muzzle = (.78 + .5 * smooth(.75, 1, p)) * breathe * (1 + 1.3 * Math.exp(-tau / .7));
        double muzzleSize = .032 + .05 * Math.exp(-tau / .5) + .012 * smooth(.85, 1, p);
        double grooveLight = (hurt ? .95 : 1.05) * (1 + .8 * hot);
        double pulse = in.pulseAtShot + (still ? 1.6 : 26) * tau + (still ? 0 : 60 * (1 - Math.exp(-tau / .8)));
        double heat = 1.5 * Math.exp(-tau / 1.5);
        double tracers = still ? 0 : .85 + 1.2 * Math.exp(-tau / .8);
        double travel = (hurt ? 70 : 58) * tau + 90 * (1 - Math.exp(-tau / .7));
        double room = (hurt ? .62 : .70) * breathe * lerp(.9, 1.15, smooth(.7, 1, p));
        double shakeX = 0;
        double shakeY = 0;
        double shakeZ = 0;
        if (hurt) {
            // The ship is hurting itself: the light ahead swings and gutters.
            aimX = still ? .02 : .045 * Math.sin(tau * .83) + .02 * Math.sin(tau * 2.3);
            aimY = still ? -.012 : .035 * Math.sin(tau * .71 + 2) + .015 * Math.sin(tau * 3.1);
            double gutter = dim || still ? 1 : .80 + .20 * Math.sin(tau * 7.3) * Math.sin(tau * 2.9 + 1);
            muzzle *= .72 * gutter;
            grooveLight *= gutter;
            room *= gutter;
            fog *= 1.25;
            if (!still) {
                shakeX = .0010 * Math.sin(tau * 47);
                shakeY = .0012 * Math.sin(tau * 39 + 1);
                shakeZ = .0008 * Math.sin(tau * 31);
            }
        }
        // The shot. It runs on into an exit that comes right behind it, which the prototype's trip never had.
        double shot = exiting ? in.duration + in.t : in.t;
        double exposure = 1;
        double kick = 0;
        if (still) {
            double dark = 1 - smooth(0, 1.6, shot);
            exposure = lerp(1, .05, dark);
            room *= 1 - .92 * dark;
            out.placed = (float) lerp(.55, 1, smooth(0, 2.6, shot));
            heat *= .5;
        } else {
            double hit = Math.exp(-shot / .023);
            out.flash = (float) (dim ? 0 : 2.4 * hit * (1 - smooth(.035, .085, shot)));
            out.front[0] = (float) (Math.PI * easeOut(shot / .55, 1.7));
            out.front[1] = (float) ((dim ? .22 : 2.6) * (1 - smooth(.34, .58, shot)));
            // The eye stops down after the flash, then opens: black, gold shards, then the bore.
            exposure = dim ? lerp(.25, 1, smooth(0, 1.3, shot)) : 1 - .62 * bell(shot - .26, .24);
            room = room * exposure + (dim ? 0 : 3.2 * hit) + (dim ? .25 : .9) * Math.exp(-shot / .45);
            double k = Math.exp(-shot / .33);
            shakeX += .020 * k * Math.sin(shot * 58);
            shakeY += .026 * k * Math.cos(shot * 49);
            shakeZ += .016 * k * Math.sin(shot * 41);
            kick = .24 * Math.exp(-shot / .42);
            out.debris = (float) (1 - smooth(.9, 1.5, shot));
            out.debrisFlight = (float) (shot * .62);
        }
        double struck = in.turbulence;
        if (struck >= 0 && struck < 1.6) {
            double x = struck / 1.6;
            double swell = smooth(0, .06, x) * (1 - smooth(.55, 1, x));
            wave(out, lerp(46, -46, Math.pow(x, .75) * 1.05), still ? .5 : 3.8, still ? .07 : .27,
                    (dim ? .35 : still ? .6 : 1.7) * swell);
            exposure *= 1 - (still || dim ? .25 : .42) * bell(x - .42, .22);
            room *= 1 - .45 * bell(x - .42, .22);
            if (!still) {
                double k = Math.exp(-struck * 2.4) * smooth(0, .08, struck);
                shakeX += .014 * k * Math.sin(struck * 31);
                shakeY += .018 * k * Math.sin(struck * 27 + 1);
                shakeZ += .020 * k * Math.sin(struck * 19);
                roll += .16 * swell * Math.sin(struck * 5.2);
                aimX += .05 * k * Math.sin(struck * 9);
                aimY += .04 * k * Math.sin(struck * 11 + 1);
                out.debris = (float) (smooth(.10, .2, x) * (1 - smooth(.7, 1, x)));
                out.debrisFlight = (float) (struck * .62);
            }
        }
        double open = 0;
        if (exiting && still) {
            // The bore is taken down around her, block by block, and the sky is already there.
            double e = in.t;
            double gone = smooth(0, 1.2, e);
            out.placed *= 1 - .8 * gone;
            muzzle *= 1 - smooth(.1, .8, e);
            open = smooth(.1, .8, e);
            grooveLight *= 1 - .7 * gone;
            out.alpha = (float) (1 - smooth(.05, 1.1, e));
            fog *= 1 - gone;
            room *= lerp(1, .3, gone);
        } else if (exiting) {
            double e = in.t;
            boolean violent = hurt || in.fault;
            // The end of the bore is a fixed place: the ship runs at it and through it.
            out.end = Math.floor(z + 48);
            z += e < MUZZLE_SECONDS ? 48 * Math.pow(clamp(e / MUZZLE_SECONDS), 1.8)
                    : 48 + 85 * easeOut((e - MUZZLE_SECONDS) / .95, 2.2);
            out.rowLength = (float) (out.rowLength + 2.6 * bell(e - .42, .30) * smooth(0, .2, e));
            travel += 95 * e;
            pulse += 70 * e;
            // The light swells, clears, and there is a sky in the square: then the square goes by.
            double swell = smooth(0, .16, e);
            double clear = smooth(.12, .27, e);
            double gone = smooth(.44, .54, e);
            muzzle *= (1 + .9 * swell * (1 - clear)) * (1 - .72 * clear) * (1 - gone);
            muzzleSize = lerp(muzzleSize, .16, easeIn(e / .27, 1.6));
            open = clear;
            out.blackout = (float) (1 - clear);
            tracers *= (1 + 1.5 * smooth(0, .30, e)) * (1 - smooth(.40, .52, e));
            grooveLight *= 1 + smooth(0, .3, e) - smooth(.6, 1.2, e);
            heat += (violent ? 1.4 : .9) * smooth(.05, .3, e) * (1 - smooth(.6, 1.1, e));
            fog *= 1 - .75 * clear;
            out.flash += (float) (dim ? 0 : (violent ? .70 : .24) * bell(e - .47, .028));
            out.front[0] = (float) (Math.PI * easeOut((e - .45) / .42, 1.4));
            out.front[1] = (float) ((dim ? .12 : violent ? 2.4 : 1.3) * smooth(.45, .46, e)
                    * (1 - smooth(.62, .80, e)));
            out.alpha = (float) (1 - smooth(.9, 1.5, e));
            out.debris = (float) (smooth(.42, .5, e) * (1 - smooth(1.0, 2.2, e)));
            out.debrisFlight = (float) (.10 + .42 * easeOut((e - .42) / 2.0, 1.6));
            double k = Math.exp(-Math.max(e - .44, 0) / .30) * smooth(.30, .46, e) * (violent ? 1.9 : 1);
            double settle = 1 - smooth(.4, .8, e);
            shakeX = shakeX * settle + .013 * k * Math.sin(e * 57);
            shakeY = shakeY * settle + .017 * k * Math.cos(e * 46);
            shakeZ = shakeZ * settle + (violent ? .024 : .008) * k * Math.sin(e * 37);
            kick += .12 * smooth(0, .4, e)
                    - .30 * smooth(.4, .5, e) * Math.exp(-Math.max(e - .45, 0) / .35);
            if (violent) {
                // The bore gives way before the ship is out of it.
                half -= 1.6 * caveIn;
                // Past a half the shader breaks blocks up and lets them flicker: not on a sudden with reduced flash.
                out.distress = (float) (hurt ? 1 + caveIn : dim ? .5 * caveIn : 2 * caveIn);
                wave(out, lerp(34, -30, e / .6), 3.6 * (1 - smooth(.5, .8, e)), .20,
                        1.0 * (1 - smooth(.5, .9, e)) * (dim ? .4 : 1));
                gap = hurt ? .25 : lerp(gap, .25, caveIn);
            }
            room = room * (1 - smooth(.45, .8, e))
                    + (dim ? .3 : violent ? 2.4 : 1.6) * bell(e - MUZZLE_SECONDS, .09) + .34 * smooth(.6, 1.3, e);
        }
        out.z = z;
        out.gap = (float) gap;
        out.fog = (float) fog;
        out.halfWidth = (float) half;
        out.roll = (float) roll;
        out.aim[0] = (float) aimX;
        out.aim[1] = (float) aimY;
        out.muzzle = (float) muzzle;
        out.muzzleSize = (float) muzzleSize;
        out.halo = (float) (1 - open);
        out.core = (float) (clamp(muzzle * 3) * (1 - open));
        out.grooveLight = (float) grooveLight;
        out.pulse = wrap(pulse, PULSE_PERIOD);
        out.heat = (float) heat;
        out.tracerTravel = wrap(travel, TRACER_PERIOD);
        // A tracer is drawn from its own number, so its clock cannot come round unseen: they go out while it does.
        double round = Math.min(out.tracerTravel, TRACER_PERIOD - out.tracerTravel);
        out.tracers = (float) (travel < TRACER_PERIOD / 2 ? tracers : tracers * smooth(0, TRACER_FADE, round));
        out.exposure = (float) exposure;
        if (!still) {
            WarpScript.set(out.shake, shakeX, shakeY, shakeZ);
            out.viewKick = (float) kick;
        }
        return room;
    }

    private static void tripColours(Palette palette, Palette alarm, Input in, double p, double hot, double caveIn,
            Frame out) {
        double shot = clamp(hot * 1.15);
        // An ordinary warp that fails takes the alarm's colours as the bore caves in, not in one frame.
        double alarmed = in.fault && !in.emergency ? caveIn : 0;
        for (int band = 0; band < 4; band++) {
            float[] to = band == WarpScript.AHEAD ? out.ahead : band == WarpScript.GROOVES ? out.grooves
                    : band == WarpScript.ABEAM ? out.abeam : out.astern;
            for (int c = 0; c < 3; c++) {
                double colour = lerp(palette.trip(p, band, c), palette.fire[band][c], shot);
                to[c] = (float) (alarmed == 0 ? colour : lerp(colour, alarm.trip(p, band, c), alarmed));
            }
        }
    }

    private static void load(Palette palette, double abeam, double astern, Frame out) {
        mix(out.grooves, palette.load[WarpScript.GROOVES], palette.load[WarpScript.GROOVES], 0, 1);
        mix(out.abeam, palette.load[WarpScript.ABEAM], palette.load[WarpScript.ABEAM], 0, abeam);
        mix(out.astern, palette.load[WarpScript.ASTERN], palette.load[WarpScript.ASTERN], 0, astern);
    }

    private static void wave(Frame out, double row, double height, double width, double light) {
        out.wave[0] = (float) row;
        out.wave[1] = (float) height;
        out.wave[2] = (float) width;
        out.wave[3] = (float) light;
    }

    private static float wrap(double x, double period) {
        return (float) (x - Math.floor(x / period) * period);
    }
}
