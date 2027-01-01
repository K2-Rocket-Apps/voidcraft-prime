package dev.voidcraft.client.warp;

import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.State;
import java.util.Objects;
import java.util.Optional;

/**
 * Which warp cue a change of the crew's record sounds (Issue #43, ADR-0171 D9). Pure: it reads two committed records,
 * the one before and the one just received, and names at most one cue; nothing here predicts. The field starting to
 * charge, the field full, the spin-up, the jump, the drop-out and an abort each have their own sound, and the transit
 * hum is a loop that sounds while {@link #transitHum} says so.
 */
public final class WarpCues {

    private WarpCues() {
    }

    /** Whether a nearby observer gets the classic flash and its sound for this event. */
    public static boolean classicOutside(Warp.EventKind kind) {
        return kind == Warp.EventKind.DEPART || kind == Warp.EventKind.ARRIVE || kind == Warp.EventKind.DROP_OUT;
    }

    /**
     * @param before the record the crew held
     * @param after the record just received
     * @return the cue the change sounds, if any
     */
    public static Optional<CombatCue> on(Warp.Progress before, Warp.Progress after) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        State was = before.state();
        State now = after.state();
        boolean sameRequest = before.request() == after.request();
        if (was == now && sameRequest) {
            return Optional.empty();
        }
        switch (now) {
            case CHARGING:
                return was == State.READY && sameRequest ? Optional.empty() : Optional.of(CombatCue.WARP_ARM);
            case READY:
                return was == State.CHARGING ? Optional.of(CombatCue.WARP_READY) : Optional.empty();
            case ENGAGING:
                return Optional.of(CombatCue.WARP_ENGAGE);
            case TRANSIT:
                return was == State.ENGAGING || was == State.RECOVERING ? Optional.of(CombatCue.WARP_JUMP)
                        : Optional.empty();
            case ARRIVING:
                return Optional.of(CombatCue.WARP_DROP_OUT);
            case DROPPING_OUT:
                return Optional.of(after.dropCause() == Warp.DropCause.ABORTED || after.dropCause()
                        == Warp.DropCause.NONE ? CombatCue.WARP_DROP_OUT : CombatCue.WARP_ABORT);
            case COOLDOWN:
            case IDLE:
                // A spin-up or a charge that ended without a jump: the field let go.
                return was == State.ENGAGING || was == State.CHARGING && after.refusal() != Warp.Refusal.NONE
                        ? Optional.of(CombatCue.WARP_ABORT) : Optional.empty();
            default:
                return Optional.empty();
        }
    }

    /** How far a drive may have charged and still be one just armed: a player who boards later hears no arming. */
    public static final int JUST_ARMED_PERMILLE = 50;

    /**
     * The cue a change sounds for a player, who may just have come aboard: a ship whose drive is already charging,
     * spinning up, in transit or dropping out is one they hear going on, not one changing, so it sounds nothing; only a
     * drive armed this moment does. Seen in review: the mute read the charge, which is 0 in the spin-up and in transit,
     * so a rejoin or a returning record mid-jump played the spin-up or the drop-out again.
     *
     * @param before the record the crew held
     * @param after the record just received
     * @param boarded whether this is the first record of a ship they have just come aboard
     * @return the cue the change sounds, if any
     */
    public static Optional<CombatCue> on(Warp.Progress before, Warp.Progress after, boolean boarded) {
        Optional<CombatCue> cue = on(before, after);
        if (!boarded) {
            return cue;
        }
        return cue.filter(c -> c == CombatCue.WARP_ARM && after.state() == State.CHARGING
                && after.chargePermille() < JUST_ARMED_PERMILLE);
    }

    /**
     * @param progress the crew's record
     * @return whether the subspace hum sounds
     */
    public static boolean transitHum(Warp.Progress progress) {
        return Objects.requireNonNull(progress, "progress").state() == State.TRANSIT;
    }
}
