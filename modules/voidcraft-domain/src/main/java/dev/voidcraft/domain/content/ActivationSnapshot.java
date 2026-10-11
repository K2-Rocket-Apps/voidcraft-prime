package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ActivationCause;
import dev.voidcraft.model.content.ActivationState;
import dev.voidcraft.model.content.ContentClass;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What diagnostics report about activation (ADR-0109 D6, D7): every entry with its state and cause, the
 * counters per cause, the caps against what is used, the placer's counters, and the last few events.
 *
 * @param tick the server tick of the most recent pass
 * @param entries every tracked object, sorted by key
 * @param counters how often each cause has been the reason for a decision since boot: an activation (by
 *     {@code PLAYER_RANGE}, {@code HULL_RANGE} or {@code RESTORED_FROM_SAVE}), an object entering hysteresis or its
 *     grace, a deferral (by {@code CAP_DEFERRED}, {@code STATE_CAP} or {@code ADMISSION_REFUSED}), an eviction, and,
 *     for the three stalls ({@code BUDGET_BACKLOG}, {@code CHUNKS_NOT_RESIDENT} and {@code OCCUPIED}), each tick an
 *     object spent stalled by them; a build finishing or an object returning from its grace is not a
 *     decision and is not counted
 * @param maxActiveObjects the cap on held objects
 * @param held how many objects are held: activating, active or releasing
 * @param deferred how many are wanted and not admitted
 * @param ticketedChunks how many chunks are being kept resident
 * @param ticketCap the cap on that
 * @param placerBacklog how many jobs the placer holds
 * @param placerBudget the blocks a tick it may write
 * @param placerMaxPerTick the most it has written in one tick
 * @param placerTotalPlaced how many blocks it has written
 * @param placerTotalExamined how many cells it has asked blueprints about
 * @param records how many durable state records there are
 * @param recordCap the cap on new ones
 * @param realized how many records are for finished objects
 * @param modified how many are for objects a player touched
 * @param unappliedGenerations how many records are for a generation this build lacks
 * @param renewalSets how many times an object's whole set of chunk tickets has been renewed
 * @param recentEvents the last events, oldest first
 */
public record ActivationSnapshot(
        long tick,
        List<EntryView> entries,
        Map<ActivationCause, Long> counters,
        int maxActiveObjects,
        int held,
        int deferred,
        int ticketedChunks,
        int ticketCap,
        int placerBacklog,
        int placerBudget,
        int placerMaxPerTick,
        long placerTotalPlaced,
        long placerTotalExamined,
        int records,
        int recordCap,
        int realized,
        int modified,
        int unappliedGenerations,
        long renewalSets,
        List<ActivationEvent> recentEvents) {

    public ActivationSnapshot {
        entries = List.copyOf(entries);
        counters = Map.copyOf(counters);
        recentEvents = List.copyOf(recentEvents);
    }

    /**
     * One tracked object.
     *
     * @param key the object
     * @param contentClass what it is
     * @param state where it is in its activation
     * @param cause why
     * @param detail what the cause does not say
     * @param sinceTick when it last changed state
     * @param chunks how many chunks it keeps resident while held, 0 when it is deferred
     * @param residentChunks how many of them were loaded when its tickets were last renewed: below {@code chunks}, the
     *     tickets are not holding the footprint
     * @param job how far its placer job has got, empty when it has none
     * @param realized whether its record says it is built
     * @param modified whether its record says a player touched it
     */
    public record EntryView(
            CelestialKey key,
            ContentClass contentClass,
            ActivationState state,
            ActivationCause cause,
            String detail,
            long sinceTick,
            int chunks,
            int residentChunks,
            Optional<BudgetedPlacer.Progress> job,
            boolean realized,
            boolean modified) {
    }
}
