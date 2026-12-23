package dev.voidcraft.domain.viewscreen;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.viewscreen.ViewerSelection;
import dev.voidcraft.model.viewscreen.ViewscreenFeed;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * One ship's viewer feed per server tick, however many screen tiles ask for it (ADR-0083).
 *
 * <p>Every viewscreen tile resolves what its ship's viewer shows on its own server tick. Issue #215's panels
 * were at most forty tiles; a 48×27 wall is 1,296, and the USS Cosco carries two walls. Resolving the feed —
 * the ship's camera index, each camera's served power, the sector states — once per tile would scale that
 * work with the screens' area. The feed depends only on the ship, its one viewer selection and state that
 * does not change while block entities tick, so the first tile of a ship to ask in a tick resolves it and
 * the rest are handed the same feed. A tile that restores a saved selection first (a restart) changes the
 * selection, and the next ask resolves again.
 *
 * <p>Bounded: one entry per ship asked about in the current or the previous tick. Server game thread only.
 */
public final class ViewscreenFeedMemo {

    /** @param resolved the tick the feed was resolved in; it may be held past it */
    private record Entry(long tick, long resolved, ViewerSelection selection, ViewscreenFeed feed) {
    }

    /** How long a ship whose power has not been worked out again keeps the picture she had, in ticks. */
    public static final int LONGEST_HOLD = 20;

    private final Map<ShipKey, Entry> entries = new HashMap<>();
    private long newestTick = Long.MIN_VALUE;
    private long resolutions;

    /**
     * The ship's feed for a tick, resolved at most once per tick and selection.
     *
     * @param ship the ship
     * @param selection its viewer selection now
     * @param tick the server tick
     * @param resolve what resolves the feed when this tick has none yet
     * @return the feed
     */
    public ViewscreenFeed feed(ShipKey ship, ViewerSelection selection, long tick, Supplier<ViewscreenFeed> resolve) {
        return feed(ship, selection, tick, true, resolve);
    }

    /**
     * The ship's feed for a tick. A ship that has just been moved, as a warp moves her, has no power until it is worked
     * out again a tick or two later: her screens keep what they showed until then, for {@link #LONGEST_HOLD} at most.
     *
     * @param ship the ship
     * @param selection its viewer selection now
     * @param tick the server tick
     * @param powerKnown whether her power has been worked out since she was last loaded or moved
     * @param resolve what resolves the feed when this tick has none yet
     * @return the feed
     */
    public ViewscreenFeed feed(ShipKey ship, ViewerSelection selection, long tick, boolean powerKnown,
            Supplier<ViewscreenFeed> resolve) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(selection, "selection");
        Objects.requireNonNull(resolve, "resolve");
        if (tick > newestTick) {
            newestTick = tick;
            entries.values().removeIf(entry -> entry.tick() < tick - 1);
        }
        Entry entry = entries.get(ship);
        if (entry != null && entry.selection().equals(selection)) {
            if (entry.tick() == tick) {
                return entry.feed();
            }
            if (!powerKnown && tick - entry.resolved() <= LONGEST_HOLD) {
                entries.put(ship, new Entry(tick, entry.resolved(), selection, entry.feed()));
                return entry.feed();
            }
        }
        ViewscreenFeed feed = Objects.requireNonNull(resolve.get(), "feed");
        resolutions++;
        entries.put(ship, new Entry(tick, tick, selection, feed));
        return feed;
    }

    /** @return how many feeds have been resolved: one per ship per tick, not one per tile */
    public long resolutions() {
        return resolutions;
    }

    /** @return how many ships are remembered now */
    public int remembered() {
        return entries.size();
    }
}
