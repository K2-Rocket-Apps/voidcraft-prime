package dev.voidcraft.replication.space;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.InterestSet;
import dev.voidcraft.domain.space.SectorActivity;
import dev.voidcraft.domain.space.SpaceInterestManager;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Builds one observer's sky projection, and sends nothing when nothing changed (ADR-0025 D8).
 *
 * <p>Two things bound what this costs. The interest manager already caps how many objects an
 * observer is told about; this class additionally coalesces on
 * {@code (registry revision, observer sector, interest radius, refresh bucket)}, so an observer
 * sitting still in an unchanged system is sent one projection and then nothing until either the
 * registry changes or their refresh interval elapses. Orbits keep moving, so a projection is never
 * permanently suppressed — but a sky whose fastest object crosses a pixel in several seconds does
 * not need one update a tick either.
 *
 * <p><b>The observer's sector and radius are part of the key, and a review is why.</b> An earlier
 * revision keyed on revision and bucket alone, so a ship that crossed five sectors mid-bucket kept
 * the sky of where it had been for up to a full refresh interval, and a caller that legitimately
 * narrowed its radius got silence instead of the smaller set.
 *
 * <p><b>An observer the server has not placed gets {@link SkyProjection#omitted()}.</b> Not a
 * default position and not the origin's sky: a client cannot supply coordinates, so an observer
 * with no server-held position has no sky, and the omission says exactly that.
 */
public final class SkyProjector {

    private final CelestialRegistry registry;
    private final SectorActivity activity;
    private final SpaceInterestManager interest;
    private final long refreshIntervalTicks;
    private final Map<ActorKey, Sent> lastSent = new HashMap<>();

    /**
     * The fewest ticks between two skies for one observer when only their sector or radius changed:
     * half a second. A review found an observer jittering across a sector boundary was re-sent the
     * whole sky every tick; the change is still answered, inside this gap rather than at once.
     */
    public static final long MIN_RESEND_GAP_TICKS = 10L;

    private record Sent(long revision, SectorIndex sector, int radiusSectors, long bucket, long tick) {

        boolean sameKey(Sent other) {
            return other != null && revision == other.revision && sector.equals(other.sector)
                    && radiusSectors == other.radiusSectors && bucket == other.bucket;
        }
    }

    /**
     * A projector over one registry.
     *
     * @param registry the authoritative registry
     * @param activity the sector residency record, which is what places an observer
     * @param interest the per-observer interest manager
     * @param refreshIntervalTicks how many ticks between refreshes of an unchanged sky; positive
     */
    public SkyProjector(
            CelestialRegistry registry,
            SectorActivity activity,
            SpaceInterestManager interest,
            long refreshIntervalTicks) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.activity = Objects.requireNonNull(activity, "activity");
        this.interest = Objects.requireNonNull(interest, "interest");
        if (refreshIntervalTicks <= 0L) {
            throw new IllegalArgumentException(
                    "refreshIntervalTicks must be positive, got " + refreshIntervalTicks);
        }
        this.refreshIntervalTicks = refreshIntervalTicks;
    }

    /**
     * Project the sky for one observer, or report that nothing needs sending.
     *
     * @param observer the observer
     * @param at the observer's authoritative world position
     * @param radiusSectors how many sectors out to consider
     * @param tick the server tick
     * @return the projection, or empty when this observer is already up to date
     */
    public Optional<SkyProjection> project(
            ActorKey observer, WorldPoint at, int radiusSectors, long tick) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(at, "at");
        Optional<SectorIndex> sector = activity.sectorOfObserver(observer);
        if (sector.isEmpty()) {
            lastSent.remove(observer);
            return Optional.of(SkyProjection.omitted());
        }
        long bucket = Math.floorDiv(tick + phaseOf(observer, refreshIntervalTicks), refreshIntervalTicks);
        Sent current = new Sent(registry.revision(), sector.get(), radiusSectors, bucket, tick);
        Sent previous = lastSent.get(observer);
        if (current.sameKey(previous)) {
            return Optional.empty();
        }
        if (previous != null && previous.revision == current.revision && previous.bucket == current.bucket
                && tick - previous.tick < MIN_RESEND_GAP_TICKS) {
            return Optional.empty();
        }
        SpaceResult<InterestSet> projected = interest.project(at, radiusSectors, tick);
        if (!projected.isAvailable()) {
            lastSent.remove(observer);
            return Optional.of(SkyProjection.omitted());
        }
        InterestSet set = projected.orElseThrow();
        lastSent.put(observer, current);
        return Optional.of(
                new SkyProjection(true, registry.revision(), set.bodies(), set.truncated()));
    }

    /**
     * Where in the refresh interval an observer's bucket turns.
     *
     * <p>A review found the bucket global, so every observer on a server refreshed on the same
     * tick. Offsetting each by a hash of its key spreads a crowd's refreshes across the interval;
     * the offset is a pure function of the key, so it survives a reconnect and needs no state.
     *
     * @param observer the observer
     * @param refreshIntervalTicks the refresh interval; positive
     * @return an offset in {@code [0, refreshIntervalTicks)}
     */
    public static long phaseOf(ActorKey observer, long refreshIntervalTicks) {
        // SplitMix64's finaliser: consecutive keys (which players' are not, but tests' are) must
        // still land evenly, and a bare multiply clustered them on a few phases.
        long z = observer.value() + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return Math.floorMod(z ^ (z >>> 31), refreshIntervalTicks);
    }

    /**
     * Forget an observer, because they disconnected. The next projection after a reconnect is a
     * full one, which is what a client that lost its state needs.
     *
     * @param observer the observer
     */
    public void forget(ActorKey observer) {
        lastSent.remove(Objects.requireNonNull(observer, "observer"));
    }

    /** @return how many observers this projector holds coalescing state for */
    public int trackedObservers() {
        return lastSent.size();
    }
}
