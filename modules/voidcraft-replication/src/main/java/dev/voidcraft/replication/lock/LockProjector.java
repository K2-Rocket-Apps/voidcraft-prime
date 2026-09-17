package dev.voidcraft.replication.lock;

import dev.voidcraft.contract.lock.LockProjection;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.sensor.ObserverId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Turns the server's lock registry into the narrow view one seat is shown of its own locks.
 *
 * <p>This is where the two worlds meet for locks, and it is the only place they do.
 * {@link LockRecord} names the target's {@code ShipKey} and holds the {@code TargetSolution}
 * carrying the believed aim point guidance steers by; {@link LockProjection} carries neither and
 * has no way to. The narrowing is enforced by ADR-0002's module graph rather than by this class —
 * {@code voidcraft-contract} may name {@code voidcraft-model} and nothing else, so the codec that
 * writes the bytes cannot see a lock record — which is why this class can be a plain mapping with
 * no leak check in it.
 *
 * <p>The order is a pure function of the locks themselves rather than of the order the seat
 * designated them in. That matters for more than tidiness: {@code ScienceReplicationHook} suppresses
 * a report equal to the last one it queued, so a list whose order followed designation history would
 * resend the whole picture every time a crew released and re-designated an unrelated target.
 * Guiding locks sort first, then the observer's own contact token ascending — which is also the
 * order a console wants, and the order that decides which locks survive
 * {@link LockProjection#MAXIMUM_PER_OBSERVER} if a deployment ever tunes a seat above what the
 * format carries.
 */
public final class LockProjector {

    /**
     * How coarsely a lock's delivered quality is disclosed.
     *
     * <p>A hundred permille, and the number is chosen rather than picked. An attacker recovering a
     * jamming strength from the published quality gets a resolution of
     * {@code 1000 × step / rawQuality}, and raw quality can never exceed 1000, so a step of 100
     * bounds that resolution at no better than 100 permille for any solution at all — which is the
     * width of the narrowest {@link InterferenceBand}. The division therefore cannot resolve
     * anything finer than the band the observer was already told.
     */
    public static final int DISCLOSED_QUALITY_STEP_PERMILLE = 100;

    private static final Comparator<LockRecord> BY_VALUE_THEN_TOKEN =
            Comparator.comparing((LockRecord record) -> !record.guiding())
                    .thenComparingLong(record -> record.contact().value());

    /**
     * Every lock one seat holds, as that seat may be shown them.
     *
     * @param locks the authoritative registry
     * @param observer the seat whose own locks to project
     * @return one projection per lock, guiding first then by the observer's own contact token, and
     *     never more than {@link LockProjection#MAXIMUM_PER_OBSERVER}
     */
    public List<LockProjection> project(LockRegistry locks, ObserverId observer) {
        Objects.requireNonNull(locks, "locks");
        Objects.requireNonNull(observer, "observer");
        List<LockRecord> held = new ArrayList<>(locks.allOf(observer));
        held.sort(BY_VALUE_THEN_TOKEN);
        List<LockProjection> projected =
                new ArrayList<>(Math.min(held.size(), LockProjection.MAXIMUM_PER_OBSERVER));
        for (LockRecord record : held) {
            if (projected.size() == LockProjection.MAXIMUM_PER_OBSERVER) {
                break;
            }
            projected.add(project(record));
        }
        return List.copyOf(projected);
    }

    /**
     * One lock, as its own seat may be shown it.
     *
     * @param record the authoritative lock
     * @return the projection, carrying nothing that names the target
     */
    public LockProjection project(LockRecord record) {
        Objects.requireNonNull(record, "record");
        return new LockProjection(
                record.contact(),
                record.cycle().state(),
                record.lastCause(),
                quantise(record.deliveredQualityPermille()),
                record.cycle().progressPermille(),
                bandOf(record.interferencePermille()));
    }

    /**
     * The delivered quality, coarsened to the resolution the interference band already discloses.
     *
     * <p>This is not decoration, and the exact number was a leak. A seat receives the lock's
     * delivered quality and, in the same report on the same tick, the pre-interference quality of
     * the solution that fed it. Delivered is derived from the two by
     * {@code delivered = raw × (1000 − jamming) / 1000}, so one division recovers the jamming
     * strength to a single permille — the absolute strength {@link InterferenceBand} exists to
     * withhold, arriving through the field beside it. An adversarial review recovered it exactly at
     * every point it tried.
     *
     * <p>Coarsening closes it by bounding what the division can resolve: see
     * {@link #DISCLOSED_QUALITY_STEP_PERMILLE} for why a step of 100 makes the recovered resolution
     * no finer than the narrowest band, whatever the solution quality. The cost is that a crew sees
     * their lock quality in tenths rather than in single permille, which is not a number anybody
     * was reading.
     *
     * @param permille the exact delivered quality
     * @return the quality as it may be disclosed, 0 to 1000
     */
    public static int quantise(int permille) {
        if (permille < 0 || permille > 1000) {
            throw new IllegalArgumentException("permille must be 0..1000, got " + permille);
        }
        return permille / DISCLOSED_QUALITY_STEP_PERMILLE * DISCLOSED_QUALITY_STEP_PERMILLE;
    }

    /**
     * The band a measured interference strength is disclosed as.
     *
     * <p>A band and never the strength itself: interference falls off with range, so a permille
     * number inverts to a range on whatever is radiating it, which is exactly what the emitter's
     * own {@code RANGE_BAND} disclosure exists to withhold.
     *
     * @param interferencePermille the measured strength, 0 to 1000
     * @return the band a crew may be told
     */
    public InterferenceBand bandOf(int interferencePermille) {
        return InterferenceBand.of(interferencePermille);
    }
}
