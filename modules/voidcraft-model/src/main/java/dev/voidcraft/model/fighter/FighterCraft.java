package dev.voidcraft.model.fighter;

import dev.voidcraft.model.fighter.FighterStyle.Tuning;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldVector;

/**
 * One fighter's flight state and the law that moves it. The server flies each craft by this and turns the change into
 * an impulse on her hull; the pilot's client flies a copy ahead of the server, so the nose answers the mouse at once.
 *
 * <p>The trade the pilot manages is in {@link #turnRate}: she turns best at her corner speed, worse when slow, much
 * worse when fast and worst under boost. Boost runs on energy that drains, comes back only after a pause, and locks out
 * when it is emptied.
 */
public final class FighterCraft {

    /** A full tank of boost. */
    public static final double FULL = 100;
    /** Boost emptied stays locked out until it has come back to this. */
    public static final double UNLOCK = 30;
    /** Seconds after boosting before energy comes back. */
    public static final double PAUSE = 1.0;
    /** How long a flip takes, seconds. */
    public static final double FLIP_SECONDS = 0.6;
    /** Seconds after a flip starts before the next may. */
    public static final double FLIP_WAIT = 2.5;
    private static final double FLIP_RATE = Math.toRadians(420);
    private static final double FLIP_SNAP = 60;
    /** How much faster she turns while drifting. */
    private static final double DRIFT_TURN = 1.4;
    private static final double ROLL_RATE = Math.toRadians(200);
    private static final double ROLL_SNAP = 16;
    private static final double STEP = 1.0 / 60;
    private static final double MAX_BANK = Math.toRadians(65);

    private Tuning tuning;
    private Rotation attitude;
    private ModelVector spin = ModelVector.ZERO;
    private WorldVector velocity = new WorldVector(0, 0, 0);
    private double energy = FULL;
    private boolean locked;
    private double pause;
    private double flipping;
    private double flipWait;
    private boolean boosting;
    private boolean drifting;
    private boolean flipHeld;

    public FighterCraft(Tuning tuning, Rotation attitude) {
        this.tuning = tuning;
        this.attitude = attitude;
    }

    public Tuning tuning() {
        return tuning;
    }

    /** Takes up another style in flight; speed, attitude and energy carry over. */
    public void tuning(Tuning next) {
        tuning = next;
    }

    /** @return craft to world */
    public Rotation attitude() {
        return attitude;
    }

    /** @return how fast she turns about her own axes, radians a second */
    public ModelVector spin() {
        return spin;
    }

    /** @return world metres a second */
    public WorldVector velocity() {
        return velocity;
    }

    public double speed() {
        return FighterMath.length(velocity);
    }

    /** @return boost left, 0 to {@value #FULL} */
    public double energy() {
        return energy;
    }

    /** @return whether boost ran dry and has not come back yet */
    public boolean locked() {
        return locked;
    }

    public boolean boosting() {
        return boosting;
    }

    public boolean drifting() {
        return drifting;
    }

    public boolean flipping() {
        return flipping > 0;
    }

    /** @return whether a flip would start now */
    public boolean canFlip() {
        return tuning.flipCost() > 0 && flipWait <= 0 && energy >= tuning.flipCost() && !locked;
    }

    public void velocity(WorldVector v) {
        velocity = v;
    }

    public void attitude(Rotation turn, ModelVector rate) {
        attitude = turn;
        spin = rate;
    }

    public void energy(double value, boolean lockedOut) {
        energy = FighterMath.clamp(value, 0, FULL);
        locked = lockedOut;
    }

    /** Gives energy: a ring flown through. */
    public void charge(double amount) {
        energy(energy + amount, locked && energy + amount < UNLOCK);
    }

    /**
     * How fast she can turn at a speed.
     *
     * @param t her numbers
     * @param speed metres a second
     * @return radians a second
     */
    public static double turnRate(Tuning t, double speed) {
        double share;
        if (speed <= t.corner()) {
            share = lerp(t.slowTurn(), 1, speed / t.corner());
        } else if (speed <= t.max()) {
            share = lerp(1, t.fastTurn(), (speed - t.corner()) / (t.max() - t.corner()));
        } else {
            share = lerp(t.fastTurn(), t.boostTurn(), Math.min(1, (speed - t.max()) / (t.boost() - t.max())));
        }
        return Math.toRadians(t.turn() * share);
    }

    /** @return the fastest she could turn right now, radians a second */
    public double turnRate() {
        return flipping > 0 ? FLIP_RATE : turnRate(tuning, speed()) * (drifting ? DRIFT_TURN : 1);
    }

    /**
     * Flies her for a while.
     *
     * @param input the pilot's controls
     * @param seconds how long; split into steps of at most a sixtieth of a second
     */
    public void fly(FighterInput input, double seconds) {
        if (!(seconds > 0)) {
            return;
        }
        int steps = Math.max(1, (int) Math.ceil(Math.min(seconds, 1) / STEP - 1e-6));
        double dt = Math.min(seconds, 1) / steps;
        for (int i = 0; i < steps; i++) {
            step(input, dt);
        }
    }

    private void step(FighterInput in, double dt) {
        flipWait = Math.max(0, flipWait - dt);
        flipping = Math.max(0, flipping - dt);
        if (in.flip() && !flipHeld && canFlip()) {
            energy -= tuning.flipCost();
            pause = PAUSE;
            flipping = FLIP_SECONDS;
            flipWait = FLIP_WAIT;
        }
        flipHeld = in.flip();
        drifting = in.drift() || flipping > 0;
        boosting = in.boost() && !locked && energy > 0 && !in.brake();
        if (boosting) {
            energy -= tuning.drain() * dt;
            pause = PAUSE;
            if (energy <= 0) {
                energy = 0;
                locked = true;
                boosting = false;
            }
        } else {
            pause = Math.max(0, pause - dt);
            if (pause == 0) {
                energy = Math.min(FULL, energy + tuning.regen() * dt);
            }
            locked = locked && energy < UNLOCK;
        }
        turn(in, dt);
        velocity = in.assist() ? assisted(in, dt) : free(in, dt);
    }

    /**
     * Swings the nose the short way onto the aim, and rolls her separately: to the aim's own roll, leaned into the
     * turn by how far the nose has still to go. Kept apart, a bank never carries the nose past the aim.
     */
    private void turn(FighterInput in, double dt) {
        Rotation aim = in.aim();
        ModelVector to = attitude.unrotate(aim.rotate(FighterMath.NOSE));
        double off = Math.hypot(to.x(), to.y());
        double angle = Math.atan2(off, to.z());
        double pitch = off < 1e-9 ? 0 : -to.y() / off;
        double yaw = off < 1e-9 ? 1 : to.x() / off;
        boolean flip = flipping > 0;
        double snap = flip ? FLIP_SNAP : tuning.snap();
        double rate = swing(angle, turnRate(), snap);
        double dx = pitch * rate - spin.x();
        double dy = yaw * rate - spin.y();
        double change = Math.hypot(dx, dy);
        double s = change > snap * dt ? snap * dt / change : 1;

        ModelVector nose = aim.unrotate(attitude.rotate(FighterMath.NOSE));
        double side = flip ? 0 : FighterMath.clamp(Math.atan2(nose.x(), nose.z()) * tuning.bank() * 2, -MAX_BANK,
                MAX_BANK);
        double tilt = FighterMath.error(attitude, FighterMath.turned(aim, 0, 0, side)).z();
        double roll = Math.copySign(swing(Math.abs(tilt), ROLL_RATE, ROLL_SNAP), tilt);
        double z = spin.z() + FighterMath.clamp(roll - spin.z(), -ROLL_SNAP * dt, ROLL_SNAP * dt);

        double x = spin.x() + dx * s;
        double y = spin.y() + dy * s;
        attitude = FighterMath.turned(attitude, x * dt, y * dt, z * dt);
        // The swing goes on in the same direction while she rolls under it.
        double cos = Math.cos(z * dt);
        double sin = Math.sin(z * dt);
        spin = new ModelVector(x * cos + y * sin, y * cos - x * sin, z);
    }

    /** @return how fast to turn with an angle still to go, so that she stops on it */
    private static double swing(double angle, double fastest, double snap) {
        return Math.min(Math.min(fastest, angle * 12), 0.9 * Math.sqrt(2 * snap * angle));
    }

    /** @return the speed the throttle asks for */
    private double wantedSpeed(FighterInput in) {
        if (in.brake()) {
            return 0;
        }
        if (boosting) {
            return tuning.boost();
        }
        return tuning.max() * in.lever();
    }

    private WorldVector assisted(FighterInput in, double dt) {
        if (drifting && !in.brake()) {
            // Her course is her own while she drifts: the nose turns and she slides on, losing a little speed.
            double keep = Math.exp(-0.08 * dt);
            WorldVector slid = new WorldVector(velocity.x() * keep, velocity.y() * keep, velocity.z() * keep);
            return boosting ? FighterMath.plus(slid, attitude.rotate(FighterMath.NOSE), tuning.push() * dt) : slid;
        }
        ModelVector v = attitude.unrotate(velocity);
        double wanted = wantedSpeed(in);
        double push = boosting ? tuning.push() * 1.6 : wanted > v.z() ? tuning.push() : tuning.brake();
        double ahead = v.z() + FighterMath.clamp((wanted - v.z()) * 4 * dt, -push * dt, push * dt);
        double dx = (in.left() * tuning.strafe() - v.x()) * (1 - Math.exp(-tuning.grip() * dt));
        double dy = (in.up() * tuning.strafe() - v.y()) * (1 - Math.exp(-tuning.grip() * dt));
        double side = Math.hypot(dx, dy);
        double most = (in.brake() ? Math.max(tuning.brake(), tuning.gripLimit()) : tuning.gripLimit()) * dt;
        double s = side > most ? most / side : 1;
        return attitude.rotate(new ModelVector(v.x() + dx * s, v.y() + dy * s, ahead));
    }

    /** Assist off: thrust where it is asked for, and nothing taken out. */
    private WorldVector free(FighterInput in, double dt) {
        if (in.brake()) {
            double speed = speed();
            double keep = speed < 1e-6 ? 0 : Math.max(0, 1 - tuning.brake() * dt / speed);
            return new WorldVector(velocity.x() * keep, velocity.y() * keep, velocity.z() * keep);
        }
        double ahead = boosting ? 1.6 : in.push();
        WorldVector thrust = attitude.rotate(new ModelVector(in.left() * tuning.gripLimit(),
                in.up() * tuning.gripLimit(), ahead * tuning.push()));
        WorldVector next = FighterMath.plus(velocity, thrust, dt);
        // She never goes faster than her engines could take her, however long she pushes.
        double cap = Math.max(boosting ? tuning.boost() : tuning.max(), speed() - tuning.brake() * 0.5 * dt);
        double speed = FighterMath.length(next);
        return speed <= cap ? next
                : new WorldVector(next.x() * cap / speed, next.y() * cap / speed, next.z() * cap / speed);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * FighterMath.clamp(t, 0, 1);
    }
}
