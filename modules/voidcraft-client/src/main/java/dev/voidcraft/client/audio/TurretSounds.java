package dev.voidcraft.client.audio;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Turns what the client already knows about each turret (how fast its drawn mount is turning, and the capacitor
 * charge the server reports for it) into the moments worth a sound.
 *
 * <p>The traverse motor itself is a loop and is {@link LoopMixer}'s; this decides only the edges: the mount coming
 * to rest after a real turn, the capacitor beginning to refill after it was drained, and it reaching full. Each is
 * read from state, never predicted.
 *
 * @param <K> what identifies a turret
 */
public final class TurretSounds<K> {

    /** Degrees a tick below which a mount is at rest. */
    static final double REST_SPEED = 0.02;

    /** Degrees a tick from which a mount is turning. */
    static final double TURNING_SPEED = 0.15;

    /** How much of the motor's followed speed survives a tick with no turn. */
    static final double MOTOR_EASE = 0.8;

    /** Ticks a mount must have been turning for its stop to be a lock worth hearing. */
    static final int MIN_TURN_TICKS = 6;

    /** The charge below which a capacitor counts as drained. */
    static final double DRAINED = 0.3;

    /** The charge from which a capacitor counts as full. */
    static final double FULL = 0.985;

    /** A moment worth a sound. */
    public enum Moment {
        /** The mount stopped after turning. */
        LOCKED,
        /** The capacitor began to refill after being drained. */
        CHARGING,
        /** The capacitor reached full after being drained. */
        READY
    }

    private static final class Track {
        double motorSpeed;
        int turningTicks;
        double charge = Double.NaN;
        boolean drained;
        boolean chargeHeard;
        long seenTick;
    }

    private final Map<K, Track> tracks = new HashMap<>();

    /**
     * Observes one turret for one tick.
     *
     * @param key the turret
     * @param degreesPerTick how fast its drawn mount turned this tick
     * @param charge its reported capacitor charge, in {@code [0, 1]}
     * @param tick the client tick
     * @return the moments that happened this tick
     */
    public Set<Moment> observe(K key, double degreesPerTick, double charge, long tick) {
        Objects.requireNonNull(key, "key");
        Track track = tracks.computeIfAbsent(key, unused -> new Track());
        track.seenTick = tick;
        Set<Moment> moments = EnumSet.noneOf(Moment.class);
        // The server's aim arrives every few ticks, so the drawn mount turns in steps. The motor follows the
        // fastest recent step and eases off, so it runs through the gaps and does not pulse with them.
        track.motorSpeed = Math.max(degreesPerTick, track.motorSpeed * MOTOR_EASE);
        if (degreesPerTick >= TURNING_SPEED) {
            track.turningTicks++;
        } else if (degreesPerTick <= REST_SPEED) {
            if (track.turningTicks >= MIN_TURN_TICKS) {
                moments.add(Moment.LOCKED);
            }
            track.turningTicks = 0;
        }
        if (!Double.isNaN(track.charge)) {
            if (charge < DRAINED) {
                track.drained = true;
                track.chargeHeard = track.chargeHeard && charge >= track.charge;
            }
            if (track.drained && !track.chargeHeard && charge > track.charge && charge < FULL) {
                track.chargeHeard = true;
                moments.add(Moment.CHARGING);
            }
            if (track.drained && charge >= FULL && track.charge < FULL) {
                track.drained = false;
                track.chargeHeard = false;
                moments.add(Moment.READY);
            }
        }
        track.charge = charge;
        return moments;
    }

    /**
     * The turn rate the traverse motor should follow for a turret: its recent fastest step, easing off.
     *
     * @param key the turret
     * @return degrees a tick; zero for a turret never observed
     */
    public double motorSpeed(K key) {
        Track track = tracks.get(key);
        return track == null || track.motorSpeed < REST_SPEED ? 0.0 : track.motorSpeed;
    }

    /**
     * Forgets turrets not observed since a tick.
     *
     * @param tick turrets last seen before this are dropped
     */
    public void forgetBefore(long tick) {
        tracks.values().removeIf(track -> track.seenTick < tick);
    }

    /** Forgets everything. */
    public void clear() {
        tracks.clear();
    }

    /**
     * The traverse motor's level for a turn rate: silent at rest, full at the class's fastest traverse.
     *
     * @param degreesPerTick the mount's turn rate
     * @param fastestDegreesPerTick the fastest its class traverses
     * @return a level in {@code [0, 1]}
     */
    public static double motorLevel(double degreesPerTick, double fastestDegreesPerTick) {
        if (!(degreesPerTick > REST_SPEED) || !(fastestDegreesPerTick > 0.0)) {
            return 0.0;
        }
        return 0.35 + 0.65 * Math.min(1.0, degreesPerTick / fastestDegreesPerTick);
    }

    /**
     * The traverse motor's pitch for a turn rate: it runs up as the mount speeds up.
     *
     * @param degreesPerTick the mount's turn rate
     * @param fastestDegreesPerTick the fastest its class traverses
     * @return a pitch from 0.85 to 1.15
     */
    public static float motorPitch(double degreesPerTick, double fastestDegreesPerTick) {
        double ratio = fastestDegreesPerTick > 0.0 ? Math.max(0.0, Math.min(1.0,
                degreesPerTick / fastestDegreesPerTick)) : 0.0;
        return (float) (0.85 + 0.3 * ratio);
    }

    /**
     * The traverse loop of a turret class.
     *
     * @param grade the class
     * @return its loop
     */
    public static dev.voidcraft.model.audio.CombatCue motorOf(ComponentGrade grade) {
        return switch (Objects.requireNonNull(grade, "grade")) {
            case LIGHT -> dev.voidcraft.model.audio.CombatCue.TURRET_TRAVERSE_LIGHT;
            case STANDARD -> dev.voidcraft.model.audio.CombatCue.TURRET_TRAVERSE_STANDARD;
            case CAPITAL, SUPERCAPITAL, STRATEGIC -> dev.voidcraft.model.audio.CombatCue.TURRET_TRAVERSE_CAPITAL;
        };
    }
}
