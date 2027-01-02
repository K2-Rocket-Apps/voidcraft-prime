package dev.voidcraft.adapter.fabric.client.personal;

import dev.voidcraft.client.personal.PersonalBeamStyles;
import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalShotOutcome;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

/**
 * What this client remembers about handheld phasers (ADR-0149): the beams it was told of and is still drawing, the
 * last shot each player fired (for their recoil), and the holder's own animation clocks and status line. Client
 * thread only; reset on every connection change.
 */
public final class PersonalWeaponClientState {

    /** One beam being drawn. */
    public record Beam(int shooterEntityId, PersonalWeaponFamily family, PersonalFireSetting setting,
            PersonalShotOutcome.End end, Vec3 origin, Vec3 endpoint, long startTick) {

        /** @return true when the shot met anything */
        public boolean hit() {
            return end != PersonalShotOutcome.End.MISS;
        }
    }

    /**
     * One player's last shot, for the mechanism of their weapon.
     *
     * @param at when it was first seen, in ticks, to the frame
     * @param energy its energy
     */
    public record ShotMemo(double at, int energy) {
    }

    private static final Deque<Beam> BEAMS = new ArrayDeque<>();
    private static final Map<Integer, ShotMemo> LAST_SHOT = new HashMap<>();
    private static long tick;
    private static long equipTick = Long.MIN_VALUE / 2;
    private static Component status = Component.empty();
    private static long statusUntil;
    private static int statusColour = 0xFFFFFFFF;
    private static long hitMarkerUntil;

    static boolean hasBeams() {
        return !BEAMS.isEmpty();
    }

    private PersonalWeaponClientState() {
    }

    /** Forgets everything. */
    public static void reset() {
        BEAMS.clear();
        LAST_SHOT.clear();
        equipTick = Long.MIN_VALUE / 2;
        status = Component.empty();
        statusUntil = 0;
        hitMarkerUntil = 0;
    }

    /** Advances the client clock by one tick and drops beams that have burned out. */
    public static void tick() {
        tick++;
        BEAMS.removeIf(beam -> tick - beam.startTick() > PersonalBeamStyles.of(beam.family(), beam.setting())
                .lifetimeTicks());
        if (LAST_SHOT.size() > 256) {
            LAST_SHOT.entrySet().removeIf(entry -> tick - entry.getValue().at() > 40);
        }
    }

    /** @return the client clock, ticks */
    public static long now() {
        return tick;
    }

    /**
     * Stores a beam, dropping the oldest past the cap.
     *
     * @param beam the beam
     */
    public static void addBeam(Beam beam) {
        if (beam.setting().sustained()) {
            // A cutting beam is one torch, refreshed by each pulse, not a pile of them.
            BEAMS.removeIf(other -> other.shooterEntityId() == beam.shooterEntityId() && other.setting().sustained());
        }
        while (BEAMS.size() >= PersonalBeamStyles.MAX_ACTIVE_BEAMS) {
            BEAMS.pollFirst();
        }
        BEAMS.addLast(beam);
    }

    /** @return the beams still burning, oldest first */
    public static List<Beam> beams() {
        return new ArrayList<>(BEAMS);
    }

    /**
     * Notes a player's shot.
     *
     * @param shooterEntityId the shooter
     * @param energy the shot's energy
     * @param shown how much of this tick was on screen before it
     */
    public static void noteShot(int shooterEntityId, int energy, double shown) {
        LAST_SHOT.put(shooterEntityId, new ShotMemo(tick + shown, energy));
    }

    /**
     * @param shooterEntityId a player
     * @return their last shot, if any was seen
     */
    public static ShotMemo lastShot(int shooterEntityId) {
        return LAST_SHOT.get(shooterEntityId);
    }

    /** Notes that a phaser came to this player's hand. */
    public static void equipped() {
        equipTick = tick;
    }

    /** @return ticks since a phaser came to hand */
    public static long ticksSinceEquip() {
        return tick - equipTick;
    }

    /**
     * Shows a line on the holder's HUD.
     *
     * @param line the text
     * @param colour its colour
     * @param ticks how long
     */
    public static void showStatus(Component line, int colour, int ticks) {
        status = line;
        statusColour = colour;
        statusUntil = tick + ticks;
    }

    /** @return the status line, empty once it has expired */
    public static Component status() {
        return tick <= statusUntil ? status : Component.empty();
    }

    /** @return the status line's colour */
    public static int statusColour() {
        return statusColour;
    }

    /** Shows the hit marker briefly. */
    public static void hitMarker() {
        hitMarkerUntil = tick + 6;
    }

    /** @return true while the hit marker shows */
    public static boolean showingHitMarker() {
        return tick <= hitMarkerUntil;
    }
}
