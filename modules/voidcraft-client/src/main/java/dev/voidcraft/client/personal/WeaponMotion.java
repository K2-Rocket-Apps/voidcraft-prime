package dev.voidcraft.client.personal;

import dev.voidcraft.model.personal.PersonalWeaponFamily;
import java.util.Objects;

/**
 * How one holder's weapon moves: the phaser pistol, the phaser rifle and the AX-07 alike, in their own hands and in
 * everybody else's view of them.
 *
 * <p>Once a tick {@link #step} is told what the holder is doing. Any number of times a frame {@link #sample} says
 * where that has carried the weapon. Every channel is a {@link MotionSpring}, so nothing in a pose can jump: a change
 * of mind turns a motion round where it is, and a shot strikes the weapon from wherever the last one left it.
 */
public final class WeaponMotion {

    /** What a weapon weighs in the hands. Stiffnesses are radians a tick; kicks are for a shot of strength 1. */
    public enum Feel {
        /** Light: quick to the eye, snappy, flips at the muzzle. */
        PISTOL(1.15, 0.62, 1.25, 0.85, 0.050, 8.0, 0.66, 1.0),
        /** Shouldered: pushes back more than it climbs. */
        RIFLE(1.0, 0.50, 1.05, 0.72, 0.068, 5.0, 0.56, 1.0),
        /** The AX-07: slow to start, slow to stop. */
        HEAVY(0.88, 0.42, 0.85, 0.58, 0.072, 4.4, 0.44, 0.8);

        final double aim;
        final double raise;
        final double kick;
        final double climb;
        final double kickBlocks;
        final double climbDegrees;
        final double sway;
        final double bob;

        Feel(double aim, double raise, double kick, double climb, double kickBlocks, double climbDegrees, double sway,
                double bob) {
            this.aim = aim;
            this.raise = raise;
            this.kick = kick;
            this.climb = climb;
            this.kickBlocks = kickBlocks;
            this.climbDegrees = climbDegrees;
            this.sway = sway;
            this.bob = bob;
        }

        /**
         * @param family a phaser's family
         * @return how it feels
         */
        public static Feel of(PersonalWeaponFamily family) {
            return family == PersonalWeaponFamily.RIFLE ? RIFLE : PISTOL;
        }
    }

    /**
     * What the holder is doing this tick.
     *
     * @param pace 0 standing to 1 at a full walk, as their legs show it
     * @param grounded whether they stand on something
     * @param rise how far they went up this tick, blocks; only read in the air
     * @param strafe -1 stepping left to 1 stepping right
     * @param sprinting whether they sprint
     * @param aiming whether they hold the aim
     * @param crouching whether they crouch
     * @param firing whether they are shooting, or have just shot: the muzzle stays on the look
     * @param beaming whether a continuous beam is leaving the weapon
     * @param reloading whether the cell is out
     * @param tripped whether the weapon vents after overheating
     * @param heat 0 cold to 1 at its trip line
     * @param yaw the look's yaw, degrees
     * @param pitch the look's pitch, degrees, down positive
     */
    public record Drive(double pace, boolean grounded, double rise, double strafe, boolean sprinting, boolean aiming,
            boolean crouching, boolean firing, boolean beaming, boolean reloading, boolean tripped, double heat,
            double yaw, double pitch) {
    }

    /**
     * Where the motion has carried the weapon at one moment. Blends run 0 to 1; kicks, sway and lift go both ways
     * and rest at 0.
     *
     * @param aim 0 at the hip to 1 at the eye
     * @param brace how far the muzzle is on the look, brought there by aiming or by shooting from the hip
     * @param cup how far the other hand has come to an aimed pistol
     * @param carry how far a rifle has swung into its moving carry
     * @param sprint the sprint
     * @param walk how strongly the steps show
     * @param crouch the crouch
     * @param raise 0 just drawn to 1 up
     * @param kick how far the last shots have pushed it back
     * @param climb how far they have lifted the muzzle
     * @param twist how far they have rolled it
     * @param reload how far it is lowered for its cell
     * @param flick the hand's turn of the selector
     * @param trip how far it is canted to vent
     * @param heat the heat
     * @param lift the jump and the landing: negative while it lags below the holder
     * @param pan how far it trails a turn, degrees, positive when the muzzle trails to the left
     * @param tilt how far it trails a look up or down, degrees, positive when the muzzle trails above
     * @param lean how far a sidestep cants it
     * @param rumble how hard a continuous beam shakes it
     * @param life how much the holder's breathing shows
     * @param phase where in the stride they are, radians; a foot lands at every multiple of pi
     * @param time a running clock, ticks
     */
    public record Pose(double aim, double brace, double cup, double carry, double sprint, double walk, double crouch,
            double raise, double kick, double climb, double twist, double reload, double flick, double trip,
            double heat, double lift, double pan, double tilt, double lean, double rumble, double life,
            double phase, double time) {

        /**
         * A left-handed hold is the mirror image of this one's. Which way the holder turned, stepped and put their
         * foot is not mirrored with it, so those go in the other way round.
         *
         * @return the pose to mirror for the left hand
         */
        public Pose mirrored() {
            return new Pose(aim, brace, cup, carry, sprint, walk, crouch, raise, kick, climb, twist, reload, flick,
                    trip, heat, lift, -pan, tilt, -lean, rumble, life, phase + Math.PI, time);
        }
    }

    /** Ticks off the ground before it counts as a jump or a fall: stairs and slabs are walked, not fallen down. */
    private static final int AIRBORNE_AFTER = 2;

    /** The furthest a kick builds up when shots come faster than the weapon settles. */
    private static final double MOST_KICK = 1.6;

    /** How fast the muzzle comes onto the look. */
    private static final double UP = 0.95;

    private final Feel feel;
    private final MotionSpring aim;
    private final MotionSpring brace = new MotionSpring(UP, 1.0);
    private final MotionSpring cup = new MotionSpring(0.8, 1.0);
    private final MotionSpring carry = new MotionSpring(0.4, 1.0);
    private final MotionSpring sprint = new MotionSpring(0.48, 1.0);
    private final MotionSpring walk = new MotionSpring(0.5, 1.0);
    private final MotionSpring crouch = new MotionSpring(0.6, 1.0);
    private final MotionSpring raise;
    private final MotionSpring kick;
    private final MotionSpring climb;
    private final MotionSpring twist;
    private final MotionSpring reload = new MotionSpring(0.62, 1.0);
    private final MotionSpring flick = new MotionSpring(0.7, 0.8);
    private final MotionSpring trip = new MotionSpring(0.45, 1.0);
    private final MotionSpring heat = new MotionSpring(0.25, 1.0);
    private final MotionSpring lift = new MotionSpring(0.62, 0.6);
    private final MotionSpring pan;
    private final MotionSpring tilt;
    private final MotionSpring lean = new MotionSpring(0.42, 0.85);
    private final MotionSpring rumble = new MotionSpring(0.8, 1.0);
    private final MotionSpring[] all;

    private double yaw = Double.NaN;
    private double pitch;
    private double fall;
    private int airborne;
    private int shots;
    private double shown;

    /**
     * A weapon already up and at rest.
     *
     * @param feel how it handles
     */
    public WeaponMotion(Feel feel) {
        this.feel = Objects.requireNonNull(feel, "feel");
        aim = new MotionSpring(feel.aim, 1.0);
        raise = new MotionSpring(feel.raise, 1.0);
        kick = new MotionSpring(feel.kick, 1.0);
        climb = new MotionSpring(feel.climb, 0.72);
        twist = new MotionSpring(feel.climb, 0.6);
        pan = new MotionSpring(feel.sway, 0.68);
        tilt = new MotionSpring(feel.sway, 0.68);
        all = new MotionSpring[] {aim, brace, cup, carry, sprint, walk, crouch, raise, kick, climb, twist, reload,
                flick, trip, heat, lift, pan, tilt, lean, rumble};
        raise.place(1.0, 0.0);
    }

    /** @return how it handles */
    public Feel feel() {
        return feel;
    }

    /**
     * It has just come to hand: it rises from below.
     *
     * @param moment 0 to 1 through the tick
     */
    public void draw(double moment) {
        raise.place(0.0, moment);
        raise.goal(1.0, feel.raise);
        shown(moment);
    }

    /**
     * It goes up, from wherever it is.
     *
     * @param moment 0 to 1 through the tick
     */
    public void raise(double moment) {
        raise.goal(1.0, feel.raise, moment);
    }

    /**
     * It is being put away: it drops out of the way of what replaces it.
     *
     * @param moment 0 to 1 through the tick
     */
    public void lower(double moment) {
        raise.goal(0.0, 1.3, moment);
    }

    /** One tick in which nobody handles it. */
    public void coast() {
        for (MotionSpring spring : all) {
            spring.tick();
        }
        shown = 0.0;
    }

    /**
     * One tick of what the holder is doing.
     *
     * @param in what they are doing
     */
    public void step(Drive in) {
        coast();
        boolean ready = in.aiming() || in.firing() || in.beaming();
        double pace = clamp(in.pace(), 0.0, 1.0);
        airborne = in.grounded() ? 0 : airborne + 1;
        boolean flying = airborne > AIRBORNE_AFTER;

        aim.goal(in.aiming() ? 1.0 : 0.0);
        cup.goal(in.aiming() ? 1.0 : 0.0);
        // Up at once to shoot, and down again in the holder's own time.
        brace.goal(ready ? 1.0 : 0.0, ready ? UP : 0.32);
        double running = in.sprinting() && !ready ? pace : 0.0;
        sprint.goal(running, ready ? 1.1 : 0.48);
        carry.goal(Math.min(1.0, 0.8 * pace + running));
        walk.goal(flying ? 0.15 * pace : pace);
        crouch.goal(in.crouching() ? 1.0 : 0.0);
        reload.goal(in.reloading() ? 1.0 : 0.0);
        trip.goal(in.tripped() ? 1.0 : 0.0);
        heat.goal(clamp(in.heat(), 0.0, 1.0));
        rumble.goal(in.beaming() ? 1.0 : 0.0);
        lean.goal(clamp(in.strafe(), -1.0, 1.0) * pace);

        if (in.grounded()) {
            if (fall > 0.2) {
                lift.push(-Math.min(1.0, (fall - 0.2) * 2.0), 0.0);
            }
            fall = 0.0;
        } else {
            fall = Math.max(fall, -in.rise());
        }
        lift.goal(flying ? clamp(-in.rise() * 1.2, -0.55, 0.55) : 0.0);

        if (Double.isNaN(yaw)) {
            yaw = in.yaw();
            pitch = in.pitch();
        }
        pan.goal(trail(Math.IEEEremainder(in.yaw() - yaw, 360.0), 3.4));
        tilt.goal(trail(in.pitch() - pitch, 2.6));
        yaw = in.yaw();
        pitch = in.pitch();
    }

    /** Proportional for a slow turn, and never past {@code most} for a flick. */
    private static double trail(double degrees, double most) {
        return most * Math.tanh(degrees * 0.2 / most);
    }

    /**
     * A frame showed the holder at this moment of the tick, so a shot heard of next starts from there.
     *
     * @param moment 0 to 1
     */
    public void shown(double moment) {
        shown = Math.max(shown, clamp(moment, 0.0, 1.0));
    }

    /** @return how much of this tick has been on screen */
    public double shown() {
        return shown;
    }

    /**
     * A shot left the weapon.
     *
     * @param strength its kick; 1 is a heavy shot of its kind
     */
    public void fire(double strength) {
        double room = clamp(1.0 - kick.at(shown) / MOST_KICK, 0.0, 1.0);
        double blow = Math.max(0.0, strength) * room;
        kick.push(blow, shown);
        climb.push(blow, shown);
        // Not the same way twice, and the same for everyone who counts the same shots.
        twist.push(blow * Math.sin(++shots * 2.399), shown);
        ready();
    }

    /** The trigger is pulled: the muzzle starts for the look before the shot is back from the server. */
    public void ready() {
        brace.goal(1.0, UP, shown);
    }

    /** The hand turns the selector. */
    public void select() {
        flick.push(1.0, shown);
    }

    /**
     * How far the weapon is to the eye.
     *
     * @param moment 0 to 1 through the tick
     * @return 0 at the hip to 1 at the eye
     */
    public double aim(double moment) {
        return clamp(aim.at(moment), 0.0, 1.0);
    }

    /**
     * The pose at a moment of this tick.
     *
     * @param moment 0 to 1 through the tick
     * @param phase where in the stride the holder is, radians
     * @param time a running clock, ticks
     * @param bob how much of the steps to show, 0 to 1
     * @param sway how much of the sway, breathing and rumble to show, 0 to 1
     * @return the pose
     */
    public Pose sample(double moment, double phase, double time, double bob, double sway) {
        return new Pose(aim(moment), brace.at(moment), cup.at(moment), carry.at(moment), sprint.at(moment),
                walk.at(moment) * bob, crouch.at(moment), raise.at(moment), kick.at(moment), climb.at(moment),
                twist.at(moment), reload.at(moment), flick.at(moment), trip.at(moment), heat.at(moment),
                lift.at(moment) * sway, pan.at(moment) * sway, tilt.at(moment) * sway, lean.at(moment) * sway,
                rumble.at(moment) * sway, sway, phase, time);
    }

    private static double clamp(double value, double low, double high) {
        return Double.isFinite(value) ? Math.max(low, Math.min(high, value)) : Math.max(low, Math.min(high, 0.0));
    }
}
