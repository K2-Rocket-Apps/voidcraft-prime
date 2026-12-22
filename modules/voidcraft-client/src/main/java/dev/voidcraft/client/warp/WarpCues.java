package dev.voidcraft.client.warp;

import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.State;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Which warp cue a change of the crew's record sounds (Issue #43, ADR-0171 D9). Pure: it reads two committed records,
 * the one before and the one just received, and names at most one cue; nothing here predicts. The field starting to
 * charge, the field full, the spin-up, the jump, the drop-out and an abort each have their own sound, and the transit
 * hum is a loop that sounds while {@link #transitHum} says so.
 */
public final class WarpCues {

    private WarpCues() {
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

    /**
     * As {@link #on(Warp.Progress, Warp.Progress)}, for a player who may have changed ships between the two records
     * (ADR-0171 Amendment 7). Someone who has left a ship is not told by a sound that her warp was aborted, and
     * another ship's drive is heard from its own beginning, not as the next step of the last one's.
     *
     * @param before the report the player's client held
     * @param after the report just received
     * @return the cue the change sounds, if any
     */
    public static Optional<CombatCue> on(Warp.CrewReport before, Warp.CrewReport after) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        if (!after.aboard()) {
            return Optional.empty();
        }
        boolean sameShip = before.aboard() && before.ship() == after.ship();
        return on(sameShip ? before.progress() : Warp.Progress.idle(), after.progress());
    }

    /**
     * The one-shots the crew hear of their own drive. They are part of being inside her, so whatever is left of one
     * stops when its player leaves her (the spin-up's lasts three seconds).
     */
    public static final Set<CombatCue> CREW_ONE_SHOTS = Collections.unmodifiableSet(EnumSet.of(CombatCue.WARP_ARM,
            CombatCue.WARP_READY, CombatCue.WARP_ENGAGE, CombatCue.WARP_JUMP, CombatCue.WARP_DROP_OUT,
            CombatCue.WARP_ABORT));

    /**
     * @param progress the crew's record
     * @return whether the subspace hum sounds
     */
    public static boolean transitHum(Warp.Progress progress) {
        return Objects.requireNonNull(progress, "progress").state() == State.TRANSIT;
    }
}
