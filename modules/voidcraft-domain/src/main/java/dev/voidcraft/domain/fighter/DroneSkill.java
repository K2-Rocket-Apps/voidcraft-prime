package dev.voidcraft.domain.fighter;

import dev.voidcraft.model.fighter.FighterGuns;
import dev.voidcraft.model.fighter.FighterStyle;
import dev.voidcraft.model.fighter.FighterStyle.Tuning;

/**
 * How well a scripted pilot flies. Everyone flies by the same law as the player ({@code FighterCraft}); what differs
 * is the craft's numbers and the habits below.
 *
 * @param tuning its craft's numbers
 * @param health what it takes to destroy it
 * @param damage what one of its shots does
 * @param reaction ticks before it answers being aimed at
 * @param wander how far its aim strays, degrees
 * @param leads it aims where its target will be
 * @param evades it breaks away when it is aimed at or hit
 * @param managesSpeed it slows to its corner speed to turn
 * @param boosts it boosts to close and to get away
 * @param flips it flips onto an enemy behind it
 * @param fights it attacks at all
 * @param shotSpeed how fast its shots fly, metres a second
 */
public record DroneSkill(Tuning tuning, double health, double damage, int reaction, double wander, boolean leads,
        boolean evades, boolean managesSpeed, boolean boosts, boolean flips, boolean fights, double shotSpeed) {

    /** Slower than the Halcyon's own, so a pilot who sees them come can slip them. */
    public static final double DRONE_SHOT = 240;
    private static final Tuning BASE = FighterStyle.DOGFIGHT.tuning();

    /** Flies slow circles and never shoots. */
    public static final DroneSkill TARGET = new DroneSkill(BASE.scaled(0.45, 0.3), 32, 0, 0, 0, false, false, true,
            false, false, false, DRONE_SHOT);
    public static final DroneSkill ROOKIE = new DroneSkill(BASE.scaled(0.68, 0.55), 64, 5, 26, 3.2, false, true,
            false, false, false, true, DRONE_SHOT);
    public static final DroneSkill VETERAN = new DroneSkill(BASE.scaled(0.82, 0.78), 112, 9, 14, 1.9, true, true,
            true, true, false, true, DRONE_SHOT);
    public static final DroneSkill ACE = new DroneSkill(BASE.scaled(0.95, 0.95), 144, 12, 7, 1.1, true, true, true,
            true, true, true, DRONE_SHOT);

    /** @return the same habits at the controls of the Halcyon herself, with her guns */
    public DroneSkill in(Tuning craft) {
        return new DroneSkill(craft, health, damage, reaction, wander, leads, evades, managesSpeed, boosts, flips,
                fights, FighterGuns.SHOT_SPEED);
    }
}
