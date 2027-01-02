package dev.voidcraft.domain.fighter;

import dev.voidcraft.model.fighter.FighterCraft;
import dev.voidcraft.model.fighter.FighterGuns;
import dev.voidcraft.model.fighter.FighterInput;
import dev.voidcraft.model.fighter.FighterMath;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Optional;
import java.util.SplittableRandom;

/** A scripted pilot: it chases, leads, breaks away when it is aimed at, and manages its speed as its skill allows. */
public final class DronePilot {

    private static final double GUN_RANGE = 380;
    private static final double TOO_CLOSE = 55;
    private static final double AIMED_AT = Math.toRadians(13);

    private final DroneSkill skill;
    private final SplittableRandom random;
    private int threatened;
    private int evading;
    private int dodging;
    private int jink;
    private double jinkLeft;
    private double jinkUp;
    private WorldVector away = new WorldVector(0, 1, 0);
    private double strayX;
    private double strayY;
    private int burst;

    public DronePilot(DroneSkill skill, SplittableRandom random) {
        this.skill = skill;
        this.random = random;
    }

    /**
     * What the pilot knows of a craft.
     *
     * @param at where it is
     * @param velocity how it moves
     * @param attitude how it points
     */
    public record Seen(WorldPoint at, WorldVector velocity, Rotation attitude) {
    }

    /**
     * What the pilot does this tick.
     *
     * @param input the controls
     * @param shot which way the trigger is pulled; empty when it is not
     */
    public record Orders(FighterInput input, Optional<WorldVector> shot) {
    }

    /** It was hit: throw the next shots off, without giving up its own. */
    public void struck() {
        if (skill.evades()) {
            dodging = 30;
        }
    }

    public boolean evading() {
        return evading > 0;
    }

    /**
     * Decides one tick.
     *
     * @param at where its own craft is
     * @param me its own craft
     * @param foe whom it fights
     * @param middle the arena's middle
     * @param radius how far from it the pilot will go
     * @return its controls
     */
    public Orders think(WorldPoint at, FighterCraft me, Seen foe, WorldPoint middle, double radius) {
        WorldVector nose = me.attitude().rotate(FighterMath.NOSE);
        WorldVector home = middle.minus(at);
        if (home.length() > radius || Math.abs(home.y()) > radius * 0.5) {
            evading = 0;
            return fly(me, FighterMath.unit(home), skill.fights() ? 1 : 0.35, 0, 0, false);
        }
        if (!skill.fights()) {
            // A target: a slow, steady circle with a gentle climb and dive in it.
            Rotation round = FighterMath.turned(me.attitude(), jinkUp * 0.25, 0.3, 0);
            if (--jink <= 0) {
                jink = 60 + random.nextInt(60);
                jinkUp = random.nextDouble() * 2 - 1;
            }
            return new Orders(new FighterInput(round, 0.6, 0, 0, 0, false, false, false, true, false),
                    Optional.empty());
        }
        WorldVector offset = foe.at().minus(at);
        double distance = offset.length();
        boolean aimedAt = distance < 450
                && FighterMath.angle(foe.attitude().rotate(FighterMath.NOSE), offset.scaled(-1)) < AIMED_AT;
        threatened = aimedAt ? threatened + 1 : 0;
        if (skill.evades() && evading == 0 && threatened > skill.reaction()) {
            threatened = 0;
            if (FighterMath.angle(nose, offset) > 1 || random.nextDouble() < 0.6) {
                // Somebody is behind it, or it does not like the odds: get out of the line.
                side(offset, nose);
                breakAway(20 + random.nextInt(20));
            } else {
                // Slip sideways and keep shooting.
                dodging = 24;
            }
        }
        if (evading > 0) {
            evading--;
            if (--jink <= 0) {
                jink = 7 + random.nextInt(9);
                jinkLeft = random.nextBoolean() ? 1 : -1;
                jinkUp = random.nextDouble() * 2 - 1;
                WorldVector turn = me.attitude().rotate(new ModelVector(jinkLeft, jinkUp, 0.4));
                away = FighterMath.unit(FighterMath.plus(away, turn, 0.8));
            }
            boolean boost = skill.boosts() && me.energy() > 35 && FighterMath.angle(nose, away) < 0.5;
            boolean flip = skill.flips() && distance < 170 && evading < 8 && me.canFlip()
                    && FighterMath.angle(nose, offset) > 2;
            if (flip) {
                evading = 0;
                return fly(me, FighterMath.unit(offset), 0.6, 0, 0, true);
            }
            double lever = skill.managesSpeed() ? corner(me) : 1;
            return fly(me, away, lever, jinkLeft, jinkUp, boost, false, Optional.empty());
        }
        if (distance < TOO_CLOSE) {
            // Past it, not into it.
            side(offset, nose);
            return fly(me, away, 1, 0, 0, false);
        }
        strayX += (random.nextDouble() - 0.5) * 0.5 - strayX * 0.06;
        strayY += (random.nextDouble() - 0.5) * 0.5 - strayY * 0.06;
        WorldVector wanted = skill.leads()
                ? FighterMath.lead(offset, foe.velocity().minus(me.velocity()), skill.shotSpeed()) : offset;
        double stray = Math.toRadians(skill.wander());
        Rotation aim = FighterMath.turned(FighterMath.pointedAt(me.attitude(), wanted), strayX * stray,
                strayY * stray, 0);
        WorldVector along = aim.rotate(FighterMath.NOSE);
        double off = FighterMath.angle(nose, along);
        double lever;
        if (!skill.managesSpeed()) {
            lever = 1;
        } else if (off > 0.6) {
            lever = corner(me);
        } else {
            lever = distance > 180 ? 1 : FighterMath.clamp(FighterMath.length(foe.velocity()) * 0.9
                    / me.tuning().max(), 0.25, 1);
        }
        boolean boost = skill.boosts() && distance > 330 && off < 0.3 && me.energy() > 50;
        double left = 0;
        double up = 0;
        if (dodging > 0) {
            dodging--;
            if (--jink <= 0) {
                jink = 8 + random.nextInt(8);
                double way = random.nextDouble() * 2 * Math.PI;
                jinkLeft = Math.cos(way);
                jinkUp = Math.sin(way);
            }
            left = jinkLeft;
            up = jinkUp;
        }
        burst = burst <= -14 ? 16 + random.nextInt(10) : burst - 1;
        boolean fire = burst > 0 && distance < GUN_RANGE && off < Math.toRadians(me.tuning().gimbal() + 2);
        return fly(me, along, lever, left, up, boost, false, fire ? Optional.of(along) : Optional.empty());
    }

    private static double corner(FighterCraft me) {
        return me.tuning().corner() / me.tuning().max();
    }

    /** Picks a way out square to the line to the foe, the one nearest to where the nose already points. */
    private void side(WorldVector offset, WorldVector nose) {
        WorldVector line = FighterMath.unit(offset);
        WorldVector across = FighterMath.plus(nose, line, -FighterMath.dot(nose, line));
        if (across.length() < 0.2) {
            across = line.cross(new WorldVector(random.nextDouble() - 0.5, 1, random.nextDouble() - 0.5));
        }
        away = FighterMath.unit(across);
    }

    private void breakAway(int ticks) {
        evading = ticks;
        jink = 0;
        threatened = 0;
    }

    private Orders fly(FighterCraft me, WorldVector way, double lever, double left, double up, boolean flip) {
        return fly(me, way, lever, left, up, false, flip, Optional.empty());
    }

    private Orders fly(FighterCraft me, WorldVector way, double lever, double left, double up, boolean boost,
            boolean flip, Optional<WorldVector> shot) {
        return new Orders(new FighterInput(FighterMath.pointedAt(me.attitude(), way), lever, 0, left, up, boost,
                false, false, true, flip), shot);
    }
}
