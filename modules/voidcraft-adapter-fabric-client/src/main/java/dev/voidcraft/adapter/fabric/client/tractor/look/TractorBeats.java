package dev.voidcraft.adapter.fabric.client.tractor.look;

import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.adapter.fabric.client.tractor.TractorEmitterClientState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupCue;
import java.util.Optional;
import java.util.function.LongPredicate;

/**
 * The logic's side of the movie's cuts (tractor v2, join item C): each group event the server sends becomes the beat
 * {@link TractorCamera} and the console's live picture cut on. It decides nothing about a beam; a ship hidden from this
 * player (ADR-0148) gives no beat.
 */
public final class TractorBeats {

    /**
     * One beat as the camera takes it.
     *
     * @param beat what happened
     * @param source the ship whose emitters these are
     * @param lead the emitter it is about, its cell's centre in its ship's model space
     * @param target the held ship
     */
    record Told(TractorReel.Beat beat, long source, ModelPoint lead, long target) {
    }

    private static Runnable unsubscribe;

    private TractorBeats() {
    }

    /** Hands every group event to the camera as it arrives, on the client thread. Called once at start. */
    public static void registerAll() {
        if (unsubscribe != null) {
            return;
        }
        unsubscribe = TractorEmitterClientState.cues().subscribe(heard -> of(heard.cue(), ClientShips.engine()::hides)
                .ifPresent(told -> TractorCamera.beat(told.beat(), told.source(), told.lead(), told.target())));
    }

    /**
     * @param cue what the server said
     * @param hidden whether a ship is hidden from this player
     * @return the beat, or nothing when there is nothing this player may film
     */
    static Optional<Told> of(TractorGroupCue cue, LongPredicate hidden) {
        if (cue.targetId() == 0L || hidden.test(cue.sourceId()) || hidden.test(cue.targetId())) {
            return Optional.empty();
        }
        Optional<BlockCell> lead = cue.lead().or(() -> cue.members().stream().findFirst());
        if (lead.isEmpty()) {
            return Optional.empty();
        }
        TractorReel.Beat beat = switch (cue.kind()) {
            case BOOT_START, CHARGE_START -> TractorReel.Beat.CHARGE;
            case LATCH -> TractorReel.Beat.LATCH;
            case STRAIN_WARNING -> TractorReel.Beat.STRAIN;
            case SNAP -> TractorReel.Beat.SNAP;
            case SYNC_LATCH -> TractorReel.Beat.SYNC_LATCH;
            case HANDOVER -> TractorReel.Beat.HANDOVER;
            case TRIP -> TractorReel.Beat.TRIP;
            case DOCKED -> TractorReel.Beat.DOCKED;
            case RELEASE -> cue.reason().orElse(null) == TractorFaultCode.PUSHED_CLEAR
                    ? TractorReel.Beat.PUSHED_CLEAR : TractorReel.Beat.RELEASE;
        };
        return Optional.of(new Told(beat, cue.sourceId(), lead.get().centreInModel(), cue.targetId()));
    }
}
