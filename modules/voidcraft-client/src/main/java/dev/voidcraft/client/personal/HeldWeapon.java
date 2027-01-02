package dev.voidcraft.client.personal;

import dev.voidcraft.client.personal.WeaponMotion.Drive;
import dev.voidcraft.client.personal.WeaponMotion.Feel;

/**
 * The weapon one body has in hand, or has just put away, and its motion. What is in a hand changes at any moment, not
 * only on a tick: a scroll of the wheel or another player's equipment arrives between two frames. Whoever is about to
 * draw the weapon says what is held now, so the very next frame shows it on its way up or down.
 */
public final class HeldWeapon {

    /** Ticks a weapon stays on screen after something else was taken in hand, as vanilla lowers any item. */
    private static final int LOWERING_TICKS = 6;

    private Object item;
    private Object last;
    private WeaponMotion motion;
    private int lowered;

    /**
     * A body seen for the first time: whatever it holds has been up for a while.
     *
     * @param item the kind of weapon, or null for none
     * @param feel how that weapon handles; not read when there is none
     */
    public HeldWeapon(Object item, Feel feel) {
        if (item != null) {
            this.item = item;
            last = item;
            motion = new WeaponMotion(feel);
        }
    }

    /**
     * What is in the hand now.
     *
     * @param now the kind of weapon, or null for none
     * @param feel how that weapon handles; not read when there is none
     * @param moment 0 to 1 through the running tick
     * @return whether a weapon is being drawn that was not on screen
     */
    public boolean follow(Object now, Feel feel, double moment) {
        if (now == item) {
            return false;
        }
        item = now;
        if (now == null) {
            lowered = 0;
            motion.lower(moment);
            return false;
        }
        if (motion != null && now == last) {
            // Changed their mind: it comes back up from where it got to.
            motion.raise(moment);
            return false;
        }
        last = now;
        motion = new WeaponMotion(feel);
        motion.draw(moment);
        return true;
    }

    /**
     * One tick.
     *
     * @param in what the holder is doing; not read while no weapon is in hand
     */
    public void tick(Drive in) {
        if (motion == null) {
            return;
        }
        if (item != null) {
            motion.step(in);
            return;
        }
        motion.coast();
        if (++lowered >= LOWERING_TICKS) {
            motion = null;
        }
    }

    /**
     * @param now a kind of weapon, or null for none
     * @return whether that is what this was last told of
     */
    public boolean holds(Object now) {
        return now == item;
    }

    /** @return whether a weapon is in hand */
    public boolean inHand() {
        return item != null;
    }

    /** @return whether a weapon that has left the hand is still on its way down */
    public boolean lowering() {
        return item == null && motion != null;
    }

    /** @return the motion of the weapon in hand or on its way down, or null for neither */
    public WeaponMotion motion() {
        return motion;
    }
}
