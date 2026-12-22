package dev.voidcraft.client.warp;

import dev.voidcraft.client.bridge.AccessibilityConfig;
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
 * go, the clocks wrap where the shader cannot show it, and with reduced flash the light in the rooms changes no faster
 * than {@link #ROOM_LIGHT_RATE}.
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

    private final Frame frame = new Frame();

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
        frame.clear();
        return frame;
    }

    /** The prototype's {@code conduct(o)}: a pure function of its input. Not ported yet. */
    static void conduct(Input in, Frame out) {
        out.blank();
    }
}
