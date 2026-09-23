package dev.voidcraft.domain.damage;

import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;

/**
 * Notified when {@link DamageEngine#submit} accepts a hit into the queue.
 *
 * <p>This is the moment a hull was <em>attacked</em>, which is a different fact from the moment its
 * blocks changed. {@link DamageCommitObserver} hears only plans that committed, so a round a shield
 * absorbed entirely, or one whose plan later rolled back, never reaches it — yet the crew on the
 * receiving end knows perfectly well that someone fired on them. Issue #224's IFF assessment reads
 * this, because "they shot at us" is exactly what makes a contact hostile.
 *
 * <p>Observers run on the game thread, synchronously, in registration order, and only for requests
 * the engine accepted: a client-originated request, one against a superseded frame, and one with
 * invalid geometry are refused before anyone is told. They must not mutate authoritative damage
 * state here. One that throws is counted ({@link DamageEngine#submitObserverFailures}) and the
 * request stays queued.
 *
 * <p>An accepted request is not every shot. A beam or spinal raycast walks only the firing ship's
 * own blocks today (ADR-0028 D3), so it never produces a request against another hull, and a
 * request refused as a stale sequence or over the victim's queue limit is not reported either.
 */
@FunctionalInterface
@CalledOn(ThreadRole.GAME)
public interface DamageSubmitObserver {

    /**
     * One request was accepted.
     *
     * @param request the accepted request, naming the struck ship and, when known, who fired
     * @param tick the tick it was accepted in
     */
    void onDamageSubmitted(DamageRequest request, TickStamp tick);
}
