package dev.voidcraft.replication.space;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.contract.space.SkyProjectionCodec;
import dev.voidcraft.domain.content.Visibility;
import dev.voidcraft.domain.space.CelestialRegistry;
import dev.voidcraft.domain.space.InterestSet;
import dev.voidcraft.domain.space.SectorActivity;
import dev.voidcraft.domain.space.SpaceInterestManager;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.celestial.LodPolicy;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Builds one observer's sky projection, and sends nothing when nothing changed (ADR-0025 D8).
 *
 * <p>Two things bound what this costs. The interest manager already caps how many objects an
 * observer is told about; this class additionally coalesces on
 * {@code (registry revision, content revision, observer sector, interest radius, refresh bucket)},
 * so an observer sitting still in an unchanged system is sent one projection and then nothing until
 * the registry or the content changes or their refresh interval elapses. Orbits keep moving, so a
 * projection is never permanently suppressed — but a sky whose fastest object crosses a pixel in
 * several seconds does not need one update a tick either.
 *
 * <p><b>Movement also causes a resend</b> (ADR-0109 D5): a rock a kilometre away changes direction
 * visibly while the refresh interval is still counting, so an observer who has moved
 * {@link #MOVE_RESEND_METRES} since their <i>last send</i> is sent a new sky, subject to the minimum
 * gap. Measuring from the last send, not the last call, is what catches a slow drift. The threshold,
 * the gap and the refresh interval are values slice 4 measured against ADR-0003's network budget (ADR-0109
 * "Slice 4 as built").
 *
 * <p><b>A byte budget enforces that network budget, and a review is why.</b> The gap alone bounds a
 * moving observer at one sky per 10 ticks, which for a sky of 64 bodies is 2.4 times ADR-0003 D5's
 * 8 KiB/s mean, and the refresh interval cannot help because movement is what sends. So each observer
 * also has a token bucket: it refills at {@link #SKY_BYTES_PER_TICK} (the sky's 60% share of that mean),
 * holds at most {@link #BURST_BYTES} (one worst-case sky of the standard policy), and a resend that the
 * bucket cannot pay for is deferred, not dropped: it is retried every tick, cheaply, because the cost
 * is judged against the size of the last send before anything is built. Over any window of {@code t}
 * ticks the bytes sent to one observer are at most {@code 2 * BURST_BYTES + SKY_BYTES_PER_TICK * t}: one
 * burst to start with, and one more because a sky is allowed to be bigger than the one before it, which
 * is what the gate is judged against. A small sky, the usual case, never notices the budget at all, and a
 * sky that has just shrunk waits for the bucket to cover the size of the one before it.
 *
 * <p><b>A discovery is urgent</b> (ADR-0109 D9). The coalescing key also holds the observer's <i>visibility version</i>
 * (it moves when that player discovers something) and the ship they are aboard. A change of the version is sent on
 * the tick it is made: it does not wait for the refresh bucket, the 10-tick gap or the byte budget, because a hidden
 * thing a player has just found must appear at once, and it is charged to the bucket all the same (which may then
 * go negative, so the next ordinary sky waits). That cannot be used to flood: a (player, object) pair is
 * discovered once for ever, so over a window of {@code t} ticks the bound above gains at most one
 * {@link #BURST_BYTES} per discovery the observer made. A change of the aboard ship alone is an ordinary change.
 *
 * <p><b>The bucket is not the coalescing key, and leaving the envelope forgets only the key.</b> A review
 * found the budget was forgotten with it, so an observer stepping out of the dimension and back sent a
 * full sky on every re-entry. {@link #forget} drops the coalescing key, so the next sky is a full one;
 * the bucket lives until {@link #release}, which is a disconnect. The bound above therefore holds
 * however the observer moves, for as long as they stay connected.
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
    private final LongSupplier contentRevision;
    private final Map<ActorKey, Sent> lastSent = new HashMap<>();
    private final Map<ActorKey, Bucket> buckets = new HashMap<>();
    /** The visibility version of the last sky an observer was sent: kept when the sky is forgotten, not the budget. */
    private final Map<ActorKey, Long> forgottenVisibility = new HashMap<>();

    /**
     * The fewest ticks between two skies for one observer when only their sector or radius changed:
     * half a second. A review found an observer jittering across a sector boundary was re-sent the
     * whole sky every tick; the change is still answered, inside this gap rather than at once.
     */
    public static final long MIN_RESEND_GAP_TICKS = 10L;

    /**
     * How far an observer must have moved since their last sky for another to be sent: 32 m (ADR-0109 D5), measured
     * against the network budget in slice 4.
     */
    public static final double MOVE_RESEND_METRES = 32.0;

    /**
     * What one observer's sky may cost per tick on average: 60% of ADR-0003 D5's 8 KiB/s S-Patrol mean,
     * 245.76 bytes, leaving the rest for everything else Voidcraft sends. Slice 4 measured what a sky costs against it;
     * the 8 KiB/s it is a share of is a hard limit.
     */
    public static final double SKY_BYTES_PER_TICK = 8.0 * 1024.0 * 0.6 / 20.0;

    /**
     * The most a bucket holds, and so the largest burst: a worst-case sky of the standard policy, 64
     * bodies at the longest keys and seven of them presented (9,827 bytes, ADR-0126), which is under ADR-0003 D5's
     * 16 KiB per tick.
     */
    public static final double BURST_BYTES = SkyProjectionCodec.HEADER_BYTES
            + (double) LodPolicy.standard().maxProjectedBodies() * SkyProjectionCodec.MAX_BODY_BYTES
            + SkyProjectionCodec.MAX_PRESENTATIONS_BYTES;

    private record Sent(long revision, long contentRevision, SectorIndex sector, int radiusSectors, long bucket,
            long visibilityVersion, long aboard, long tick, WorldPoint at) {

        boolean sameKey(Sent other) {
            return other != null && revision == other.revision && contentRevision == other.contentRevision
                    && sector.equals(other.sector) && radiusSectors == other.radiusSectors && bucket == other.bucket
                    && visibilityVersion == other.visibilityVersion && aboard == other.aboard;
        }

        boolean movedSince(Sent other) {
            return at.distanceTo(other.at) >= MOVE_RESEND_METRES;
        }
    }

    /**
     * One observer's byte budget: what the bucket held right after their last send, when that was, and how
     * big that send was.
     *
     * @param tick when the last sky was sent
     * @param tokens what the bucket held just after it, negative when that sky was bigger than it could pay
     * @param bytes how big that sky was, which is what the next send is judged against
     */
    private record Bucket(long tick, double tokens, int bytes) {

        /** The bucket's level at {@code now}: what it held after the last send, refilled since, capped. */
        double tokensAt(long now) {
            return Math.min(BURST_BYTES, tokens + Math.max(0L, now - tick) * SKY_BYTES_PER_TICK);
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
        this(registry, activity, interest, refreshIntervalTicks, () -> 0L);
    }

    /**
     * A projector that also resends when content changes.
     *
     * @param registry the authoritative registry
     * @param activity the sector residency record, which is what places an observer
     * @param interest the per-observer interest manager
     * @param refreshIntervalTicks how many ticks between refreshes of an unchanged sky; positive
     * @param contentRevision the content's revision, which joins the coalescing key so a reload is
     *     sent promptly, subject to the byte budget
     */
    public SkyProjector(
            CelestialRegistry registry,
            SectorActivity activity,
            SpaceInterestManager interest,
            long refreshIntervalTicks,
            LongSupplier contentRevision) {
        this.contentRevision = Objects.requireNonNull(contentRevision, "contentRevision");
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
     * Project the sky for one observer, given what the server has decided they may see, or report that nothing
     * needs sending.
     *
     * @param observer the observer
     * @param at the observer's authoritative world position
     * @param radiusSectors how many sectors out to consider
     * @param tick the server tick
     * @param visibility the hidden objects this observer has discovered and the ship they are aboard
     * @return the projection, or empty when this observer is already up to date
     */
    public Optional<SkyProjection> project(
            ActorKey observer, WorldPoint at, int radiusSectors, long tick, Visibility visibility) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(at, "at");
        Objects.requireNonNull(visibility, "visibility");
        Optional<SectorIndex> sector = activity.sectorOfObserver(observer);
        if (sector.isEmpty()) {
            forget(observer);
            return Optional.of(SkyProjection.omitted());
        }
        long bucket = Math.floorDiv(tick + phaseOf(observer, refreshIntervalTicks), refreshIntervalTicks);
        Sent current = new Sent(registry.revision(), contentRevision.getAsLong(), sector.get(), radiusSectors,
                bucket, visibility.version(), visibility.aboard().map(ShipKey::value).orElse(0L), tick, at);
        Sent previous = lastSent.get(observer);
        if (current.sameKey(previous) && !current.movedSince(previous)) {
            return Optional.empty();
        }
        // News since the last sky they were sent, even if that was before they stepped out of the dimension and the
        // sky was forgotten: a discovery is urgent however the observer's previous sky is known. An observer never
        // sent anything has no news: their first sky is a full one and their budget is full.
        Long lastVisibility = previous != null ? Long.valueOf(previous.visibilityVersion)
                : forgottenVisibility.get(observer);
        boolean urgent = lastVisibility != null && current.visibilityVersion != lastVisibility;
        if (!urgent && previous != null && previous.revision == current.revision
                && previous.contentRevision == current.contentRevision && previous.bucket == current.bucket
                && tick - previous.tick < MIN_RESEND_GAP_TICKS) {
            return Optional.empty();
        }
        Bucket held = buckets.get(observer);
        double tokens = held == null ? BURST_BYTES : held.tokensAt(tick);
        if (!urgent && held != null && tokens < Math.min(held.bytes(), BURST_BYTES)) {
            // The bucket cannot pay for another sky like the last one yet. Nothing is built and nothing
            // is recorded, so the next tick asks again from the same last send.
            return Optional.empty();
        }
        SpaceResult<InterestSet> projected = interest.project(at, radiusSectors, tick, visibility);
        if (!projected.isAvailable()) {
            forget(observer);
            return Optional.of(SkyProjection.omitted());
        }
        InterestSet set = projected.orElseThrow();
        SkyProjection sky = new SkyProjection(true, registry.revision(), set.bodies(), set.truncated(),
                galaxyOf(at, tick));
        int bytes = SkyProjectionCodec.encodedBytes(sky);
        lastSent.put(observer, current);
        forgottenVisibility.remove(observer);
        buckets.put(observer, new Bucket(tick, tokens - bytes, bytes));
        return Optional.of(sky);
    }

    /** ADR-0194: which galaxy a point is in, for the sky to name; set by the server once navigation runs. */
    @FunctionalInterface
    public interface GalaxyLookup {
        /** Names none: the sky as it was before ADR-0194. */
        GalaxyLookup NONE = (at, tick) -> Optional.empty();

        /**
         * @param at a point in space
         * @param tick the server tick
         * @return the galaxy it is in, if one is known
         */
        Optional<dev.voidcraft.model.celestial.CelestialKey> galaxyAt(WorldPoint at, long tick);
    }

    private volatile GalaxyLookup galaxies = GalaxyLookup.NONE;

    /**
     * @param lookup which galaxy a point is in
     */
    public void useGalaxyAt(GalaxyLookup lookup) {
        galaxies = Objects.requireNonNull(lookup, "lookup");
    }

    /** The galaxy a sky names; a lookup that fails names none, and the sky is sent all the same. */
    private Optional<dev.voidcraft.model.celestial.CelestialKey> galaxyOf(WorldPoint at, long tick) {
        try {
            return Objects.requireNonNull(galaxies.galaxyAt(at, tick), "galaxy");
        } catch (RuntimeException failure) {
            return Optional.empty();
        }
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
     * Forget what an observer was last sent, so their next projection is a full one: they left the
     * dimension, or the server lost their position. Their byte budget is kept, because stepping out and
     * back must not refill it; {@link #release} is for a disconnect.
     *
     * @param observer the observer
     */
    public void forget(ActorKey observer) {
        Sent last = lastSent.remove(Objects.requireNonNull(observer, "observer"));
        if (last != null) {
            // What they had been told is gone, but that it was told is not: a discovery after this is news.
            forgottenVisibility.put(observer, last.visibilityVersion);
        }
    }

    /**
     * Forget an observer entirely, because they disconnected: what they were last sent and their byte
     * budget. The next projection after a reconnect is a full one, which is what a client that lost its
     * state needs.
     *
     * @param observer the observer
     */
    public void release(ActorKey observer) {
        lastSent.remove(Objects.requireNonNull(observer, "observer"));
        forgottenVisibility.remove(observer);
        buckets.remove(observer);
    }

    /** @return how many observers this projector holds coalescing state for */
    public int trackedObservers() {
        return lastSent.size();
    }

    /** @return how many observers this projector holds a byte budget for; dropped only by {@link #release} */
    public int trackedBudgets() {
        return buckets.size();
    }
}
