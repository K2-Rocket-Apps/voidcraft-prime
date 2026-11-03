package dev.voidcraft.client.hullfield;

import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import java.util.Objects;

/**
 * How this client draws one ship while she is camouflaged or cloaked (ADR-0148 D9, D11): the decision every renderer
 * hook asks, made only from the server's stealth list and the server's answer about whether this player is aboard
 * her. Nothing here guesses from where the player stands.
 *
 * <ul>
 *   <li>{@link Mode#NORMAL}: she is drawn as she is. Every ship not on the stealth list, every ship this player is
 *       aboard, and a stealthed ship while her field is still rising or already fading.</li>
 *   <li>{@link Mode#GHOST}: camouflage. Her blocks, block entities and the entities inside her are not drawn; the
 *       renderer draws a translucent, colour-matched, moving skin in her place, so she is hard to see but not
 *       invisible.</li>
 *   <li>{@link Mode#HIDDEN}: cloak. Nothing of her is drawn but the field's brief sweeps and ripples.</li>
 * </ul>
 *
 * <p>The field's own sweeps decide when the hull drops and returns: it drops at {@link #DROP_AT_PERMILLE} of the
 * engaging phase, behind the sweep, and returns at {@link #RETURN_AT_PERMILLE} of the disengaging phase.
 */
public final class CloakVisibility {

    /** Share of the engaging phase, in thousandths, after which her hull is no longer drawn. */
    public static final int DROP_AT_PERMILLE = 750;

    /** Share of the disengaging phase, in thousandths, after which her hull is drawn again. */
    public static final int RETURN_AT_PERMILLE = 500;

    /** How one ship is drawn for this player. */
    public enum Mode {
        /** As she is. */
        NORMAL,
        /** A translucent camouflage skin in her place. */
        GHOST,
        /** Nothing but the field's sweeps and ripples. */
        HIDDEN
    }

    private CloakVisibility() {
    }

    /**
     * @param mode her stealth mode, {@link StealthMode#OFF} when she is not on the stealth list
     * @param phase her stealth phase
     * @param phaseAge ticks since the phase began, as this client reckons it now
     * @param phaseTicks the phase's length, 0 when it has none
     * @param aboard whether the server counts this player aboard her
     * @return how she is drawn
     */
    public static Mode modeOf(StealthMode mode, StealthPhase phase, long phaseAge, int phaseTicks, boolean aboard) {
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(phase, "phase");
        if (aboard || mode == StealthMode.OFF) {
            return Mode.NORMAL;
        }
        Mode stealthed = mode == StealthMode.CLOAK ? Mode.HIDDEN : Mode.GHOST;
        return switch (phase) {
            case ACTIVE -> stealthed;
            case ENGAGING -> progress(phaseAge, phaseTicks) >= DROP_AT_PERMILLE ? stealthed : Mode.NORMAL;
            case DISENGAGING -> progress(phaseAge, phaseTicks) >= RETURN_AT_PERMILLE ? Mode.NORMAL : stealthed;
            case OFF, SHIELDS_DROPPING, RECOVERY -> Mode.NORMAL;
        };
    }

    /**
     * Whether the faint outline of her field is drawn for this player: to her crew in third person while she is
     * stealthed, and to a player outside her the server allows to see it (her crew who stepped out of the airlock).
     *
     * @param mode her stealth mode
     * @param phase her stealth phase
     * @param aboard whether the server counts this player aboard her
     * @param thirdPerson whether this player's camera is outside their own body
     * @param authorised whether the server allows this player her outline from outside
     * @return true to draw it
     */
    public static boolean outlineOf(StealthMode mode, StealthPhase phase, boolean aboard, boolean thirdPerson,
            boolean authorised) {
        boolean stealthed = mode != StealthMode.OFF
                && (phase == StealthPhase.ENGAGING || phase == StealthPhase.ACTIVE
                        || phase == StealthPhase.DISENGAGING);
        if (!stealthed) {
            return false;
        }
        return aboard ? thirdPerson : authorised;
    }

    /**
     * @param age ticks into the phase
     * @param length the phase's length
     * @return how far through it, in thousandths
     */
    public static int progress(long age, int length) {
        if (length <= 0) {
            return 1000;
        }
        return (int) Math.max(0L, Math.min(1000L, age * 1000L / length));
    }
}
