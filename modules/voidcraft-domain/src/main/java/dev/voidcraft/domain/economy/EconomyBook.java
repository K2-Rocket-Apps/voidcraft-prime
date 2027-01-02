package dev.voidcraft.domain.economy;

import dev.voidcraft.domain.economy.EconomyRecord.Abort;
import dev.voidcraft.domain.economy.EconomyRecord.Adjust;
import dev.voidcraft.domain.economy.EconomyRecord.Begin;
import dev.voidcraft.domain.economy.EconomyRecord.Buy;
import dev.voidcraft.domain.economy.EconomyRecord.Commit;
import dev.voidcraft.domain.economy.EconomyRecord.Expire;
import dev.voidcraft.domain.economy.EconomyRecord.ListItem;
import dev.voidcraft.domain.economy.EconomyRecord.Reclaim;
import dev.voidcraft.domain.economy.EconomyRecord.SaleLine;
import dev.voidcraft.domain.economy.EconomyRecord.Sell;
import dev.voidcraft.model.economy.ItemBlob;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Credits and the auction house, projected from the journal. Every change is two steps: a {@code prepare...} call
 * checks it against the book and returns the record to write (or a refusal), and {@link #apply} changes the book
 * once that record is durable. Replaying the journal through {@link #apply} rebuilds exactly the same book.
 *
 * <p>Rules: a balance never goes below zero (a pending purchase holds its price); one idempotency key is one
 * effect; each player has at most one open transaction, whose sequence number is never reused; a listing is on sale
 * only once its escrow is committed. Not thread-safe: the server thread owns it.
 */
public final class EconomyBook {

    /** Why a change was refused. */
    public enum Refusal {
        DUPLICATE_KEY,
        BUSY,
        INSUFFICIENT_FUNDS,
        NOTHING_TO_SELL,
        NO_SUCH_LISTING,
        LISTING_UNAVAILABLE,
        OWN_LISTING,
        NOT_YOURS,
        LISTING_LIMIT,
        PRICE_OUT_OF_RANGE
    }

    /** A listing's life. */
    public enum ListingState {
        ACTIVE,
        /** A purchase or reclaim of it is pending. */
        RESERVED,
        SOLD,
        EXPIRED,
        CLOSED
    }

    /**
     * @param maxListings open listings per seller (active, reserved, or expired and not yet collected)
     * @param minPriceCents the lowest listing price
     * @param maxPriceCents the highest listing price
     */
    public record Limits(int maxListings, long minPriceCents, long maxPriceCents) {
    }

    /** A prepared change: the record to write, or why not. */
    public record Prepared(Optional<EconomyRecord> record, Optional<Refusal> refusal) {

        static Prepared of(EconomyRecord record) {
            return new Prepared(Optional.of(record), Optional.empty());
        }

        static Prepared refused(Refusal refusal) {
            return new Prepared(Optional.empty(), Optional.of(refusal));
        }
    }

    /** A listing as the book holds it. */
    public record Listing(long id, UUID seller, ItemBlob item, long priceCents, long listedAt, long expiresAt,
            ListingState state, Optional<UUID> buyer) {
    }

    private final Limits limits;
    private final Map<UUID, Long> balances = new HashMap<>();
    private final Map<UUID, Long> lastSeq = new HashMap<>();
    private final Map<UUID, Begin> pending = new LinkedHashMap<>();
    private final Map<UUID, UUID> pendingByPlayer = new HashMap<>();
    private final Set<String> keys = new HashSet<>();
    private final Map<Long, Listing> listings = new TreeMap<>();
    private final Map<Long, ListingState> reservedFrom = new HashMap<>();
    private final Map<String, Long> soldByDay = new HashMap<>();
    private long nextListing = 1;
    private long records;

    /** @param limits the auction house's limits */
    public EconomyBook(Limits limits) {
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    // ---------------------------------------------------------------- reads

    /** @return the player's committed balance in cents */
    public long balance(UUID player) {
        return balances.getOrDefault(player, 0L);
    }

    /** @return what the player may spend now: the balance less any pending purchase */
    public long available(UUID player) {
        long held = 0;
        Begin open = openOf(player);
        if (open != null && open.action() instanceof Buy buy) {
            held = buy.priceCents();
        }
        return balance(player) - held;
    }

    /** @return the player's open transaction, if any */
    public Optional<Begin> pendingOf(UUID player) {
        return Optional.ofNullable(openOf(player));
    }

    /** @return every open transaction, oldest first */
    public List<Begin> pending() {
        return List.copyOf(pending.values());
    }

    /** @return the sequence number the player's next transaction will carry */
    public long nextSeq(UUID player) {
        return lastSeq.getOrDefault(player, 0L) + 1;
    }

    /** @return full-price cents of {@code item} this player has sold on the UTC day of {@code now} */
    public long soldToday(UUID player, String item, long now) {
        return soldByDay.getOrDefault(dayKey(player, item, now), 0L);
    }

    /** @return a listing by id */
    public Optional<Listing> listing(long id) {
        return Optional.ofNullable(listings.get(id));
    }

    /** @return listings on sale now, newest first */
    public List<Listing> activeListings(long now) {
        List<Listing> active = new ArrayList<>();
        for (Listing listing : listings.values()) {
            if (listing.state() == ListingState.ACTIVE && listing.expiresAt() > now) {
                active.add(listing);
            }
        }
        active.sort(Comparator.comparingLong(Listing::id).reversed());
        return active;
    }

    /** @return every listing this seller has that is not finished (and finished ones too), oldest first */
    public List<Listing> listingsOf(UUID seller) {
        List<Listing> mine = new ArrayList<>();
        for (Listing listing : listings.values()) {
            if (listing.seller().equals(seller)) {
                mine.add(listing);
            }
        }
        return mine;
    }

    /** @return every balance, for the operator's report */
    public Map<UUID, Long> balances() {
        return Map.copyOf(balances);
    }

    /** @return how many records have been applied */
    public long records() {
        return records;
    }

    /** @return a text that differs whenever the projected state differs, for restart and replay checks */
    public String fingerprint() {
        StringBuilder out = new StringBuilder();
        new TreeMap<>(balances).forEach((k, v) -> out.append("b ").append(k).append(' ').append(v).append('\n'));
        new TreeMap<>(lastSeq).forEach((k, v) -> out.append("s ").append(k).append(' ').append(v).append('\n'));
        pending.keySet().stream().sorted().forEach(tx -> out.append("p ").append(tx).append('\n'));
        listings.values().forEach(l -> out.append("l ").append(l).append('\n'));
        new TreeMap<>(soldByDay).forEach((k, v) -> out.append("d ").append(k).append(' ').append(v).append('\n'));
        out.append("k ").append(keys.size()).append(" n ").append(nextListing);
        return out.toString();
    }

    // ---------------------------------------------------------------- prepare

    /**
     * @param key the confirm token
     * @param player the seller
     * @param lines the stacks, priced on the server
     * @param now the time
     * @return the {@link Begin} to write, or a refusal
     */
    public Prepared prepareSell(String key, UUID player, List<SaleLine> lines, long now) {
        Optional<Refusal> common = common(key, player);
        if (common.isPresent()) {
            return Prepared.refused(common.get());
        }
        if (lines.isEmpty()) {
            return Prepared.refused(Refusal.NOTHING_TO_SELL);
        }
        return Prepared.of(begin(key, player, new Sell(lines), now));
    }

    /**
     * @param key the confirm token
     * @param seller the seller
     * @param item the stack to escrow
     * @param priceCents the seller's price
     * @param expiresAt when it stops being on sale
     * @param now the time
     * @return the {@link Begin} to write, or a refusal
     */
    public Prepared prepareList(String key, UUID seller, ItemBlob item, long priceCents, long expiresAt, long now) {
        Optional<Refusal> common = common(key, seller);
        if (common.isPresent()) {
            return Prepared.refused(common.get());
        }
        if (priceCents < limits.minPriceCents() || priceCents > limits.maxPriceCents()) {
            return Prepared.refused(Refusal.PRICE_OUT_OF_RANGE);
        }
        long open = listingsOf(seller).stream().filter(l -> l.state() == ListingState.ACTIVE
                || l.state() == ListingState.RESERVED || l.state() == ListingState.EXPIRED).count();
        if (open >= limits.maxListings()) {
            return Prepared.refused(Refusal.LISTING_LIMIT);
        }
        return Prepared.of(begin(key, seller, new ListItem(nextListing, item, priceCents, expiresAt), now));
    }

    /**
     * @param key the confirm token
     * @param buyer the buyer
     * @param listingId what
     * @param now the time
     * @return the {@link Begin} to write, or a refusal
     */
    public Prepared prepareBuy(String key, UUID buyer, long listingId, long now) {
        Optional<Refusal> common = common(key, buyer);
        if (common.isPresent()) {
            return Prepared.refused(common.get());
        }
        Listing listing = listings.get(listingId);
        if (listing == null) {
            return Prepared.refused(Refusal.NO_SUCH_LISTING);
        }
        if (listing.state() != ListingState.ACTIVE || listing.expiresAt() <= now) {
            return Prepared.refused(Refusal.LISTING_UNAVAILABLE);
        }
        if (listing.seller().equals(buyer)) {
            return Prepared.refused(Refusal.OWN_LISTING);
        }
        if (available(buyer) < listing.priceCents()) {
            return Prepared.refused(Refusal.INSUFFICIENT_FUNDS);
        }
        return Prepared.of(begin(key, buyer, new Buy(listingId, listing.seller(), listing.priceCents()), now));
    }

    /**
     * @param key the confirm token
     * @param seller who asks
     * @param listingId what
     * @param now the time
     * @return the {@link Begin} to write, or a refusal
     */
    public Prepared prepareReclaim(String key, UUID seller, long listingId, long now) {
        Optional<Refusal> common = common(key, seller);
        if (common.isPresent()) {
            return Prepared.refused(common.get());
        }
        Listing listing = listings.get(listingId);
        if (listing == null) {
            return Prepared.refused(Refusal.NO_SUCH_LISTING);
        }
        if (!listing.seller().equals(seller)) {
            return Prepared.refused(Refusal.NOT_YOURS);
        }
        if (listing.state() != ListingState.ACTIVE && listing.state() != ListingState.EXPIRED) {
            return Prepared.refused(Refusal.LISTING_UNAVAILABLE);
        }
        return Prepared.of(begin(key, seller, new Reclaim(listingId), now));
    }

    /**
     * @return an operator correction, or a refusal when it would take the balance below zero
     */
    public Prepared prepareAdjust(String key, UUID player, long deltaCents, String actor, String reason, long now) {
        if (keys.contains(key)) {
            return Prepared.refused(Refusal.DUPLICATE_KEY);
        }
        if (deltaCents < 0 && available(player) + deltaCents < 0) {
            return Prepared.refused(Refusal.INSUFFICIENT_FUNDS);
        }
        return Prepared.of(new Adjust(UUID.randomUUID(), key, player, deltaCents, actor, reason, now));
    }

    /**
     * @param player a player whose saved data was just written or read
     * @param savedSeq the stamp that saved data carries
     * @param now the time
     * @return the commit or abort that decides their open transaction, if any
     */
    public List<EconomyRecord> resolve(UUID player, long savedSeq, long now) {
        Begin open = openOf(player);
        if (open == null) {
            return List.of();
        }
        if (open.seq() <= savedSeq) {
            return List.of(new Commit(open.tx(), now));
        }
        return List.of(new Abort(open.tx(), "the player's saved data does not show it", now));
    }

    /** @return an expiry for every active listing past its time */
    public List<EconomyRecord> expiries(long now) {
        List<EconomyRecord> out = new ArrayList<>();
        for (Listing listing : listings.values()) {
            if (listing.state() == ListingState.ACTIVE && listing.expiresAt() <= now) {
                out.add(new Expire(listing.id(), now));
            }
        }
        return out;
    }

    private Optional<Refusal> common(String key, UUID player) {
        if (keys.contains(key)) {
            return Optional.of(Refusal.DUPLICATE_KEY);
        }
        if (openOf(player) != null) {
            return Optional.of(Refusal.BUSY);
        }
        return Optional.empty();
    }

    private Begin begin(String key, UUID player, EconomyRecord.Action action, long now) {
        return new Begin(UUID.randomUUID(), key, player, nextSeq(player), action, now);
    }

    private Begin openOf(UUID player) {
        UUID tx = pendingByPlayer.get(player);
        return tx == null ? null : pending.get(tx);
    }

    // ---------------------------------------------------------------- apply

    /**
     * Applies one durable record. Safe to call with a record already applied (a repeated commit does nothing).
     *
     * @param record the record
     */
    public void apply(EconomyRecord record) {
        records++;
        if (record instanceof Begin begin) {
            applyBegin(begin);
        } else if (record instanceof Commit commit) {
            applyCommit(commit);
        } else if (record instanceof Abort abort) {
            applyAbort(abort);
        } else if (record instanceof Expire expire) {
            applyExpire(expire);
        } else if (record instanceof Adjust adjust) {
            applyAdjust(adjust);
        }
    }

    private void applyBegin(Begin begin) {
        keys.add(begin.key());
        lastSeq.merge(begin.player(), begin.seq(), Math::max);
        if (pendingByPlayer.containsKey(begin.player())) {
            throw new IllegalStateException("a second open transaction for " + begin.player());
        }
        pending.put(begin.tx(), begin);
        pendingByPlayer.put(begin.player(), begin.tx());
        EconomyRecord.Action action = begin.action();
        if (action instanceof ListItem list) {
            nextListing = Math.max(nextListing, list.listing() + 1);
        } else if (action instanceof Buy buy) {
            reserve(buy.listing());
        } else if (action instanceof Reclaim reclaim) {
            reserve(reclaim.listing());
        }
    }

    private void reserve(long id) {
        Listing listing = listings.get(id);
        if (listing == null) {
            throw new IllegalStateException("a transaction names listing " + id + ", which does not exist");
        }
        reservedFrom.put(id, listing.state());
        listings.put(id, with(listing, ListingState.RESERVED, listing.buyer()));
    }

    private void applyCommit(Commit commit) {
        Begin begin = close(commit.tx());
        if (begin == null) {
            return;
        }
        EconomyRecord.Action action = begin.action();
        if (action instanceof Sell sell) {
            credit(begin.player(), sell.paidCents());
            for (SaleLine line : sell.lines()) {
                soldByDay.merge(dayKey(begin.player(), line.itemId(), begin.at()), line.fullCents(),
                        Math::addExact);
            }
        } else if (action instanceof ListItem list) {
            listings.put(list.listing(), new Listing(list.listing(), begin.player(), list.item(), list.priceCents(),
                    begin.at(), list.expiresAt(), ListingState.ACTIVE, Optional.empty()));
        } else if (action instanceof Buy buy) {
            credit(begin.player(), -buy.priceCents());
            credit(buy.seller(), buy.priceCents());
            reservedFrom.remove(buy.listing());
            Listing listing = listings.get(buy.listing());
            listings.put(buy.listing(), with(listing, ListingState.SOLD, Optional.of(begin.player())));
        } else if (action instanceof Reclaim reclaim) {
            reservedFrom.remove(reclaim.listing());
            Listing listing = listings.get(reclaim.listing());
            listings.put(reclaim.listing(), with(listing, ListingState.CLOSED, listing.buyer()));
        }
    }

    private void applyAbort(Abort abort) {
        Begin begin = close(abort.tx());
        if (begin == null) {
            return;
        }
        long listing = -1;
        if (begin.action() instanceof Buy buy) {
            listing = buy.listing();
        } else if (begin.action() instanceof Reclaim reclaim) {
            listing = reclaim.listing();
        }
        if (listing >= 0) {
            ListingState before = reservedFrom.remove(listing);
            Listing held = listings.get(listing);
            listings.put(listing, with(held, before == null ? ListingState.ACTIVE : before, held.buyer()));
        }
    }

    private void applyExpire(Expire expire) {
        Listing listing = listings.get(expire.listing());
        if (listing != null && listing.state() == ListingState.ACTIVE) {
            listings.put(listing.id(), with(listing, ListingState.EXPIRED, listing.buyer()));
        } else if (listing != null && listing.state() == ListingState.RESERVED
                && reservedFrom.get(listing.id()) == ListingState.ACTIVE) {
            reservedFrom.put(listing.id(), ListingState.EXPIRED);
        }
    }

    private void applyAdjust(Adjust adjust) {
        if (!keys.add(adjust.key())) {
            return;
        }
        credit(adjust.player(), adjust.deltaCents());
    }

    private Begin close(UUID tx) {
        Begin begin = pending.remove(tx);
        if (begin != null) {
            pendingByPlayer.remove(begin.player());
        }
        return begin;
    }

    private void credit(UUID player, long cents) {
        long next = Math.addExact(balance(player), cents);
        if (next < 0) {
            throw new IllegalStateException("the journal takes " + player + " below zero");
        }
        balances.put(player, next);
    }

    private static Listing with(Listing listing, ListingState state, Optional<UUID> buyer) {
        return new Listing(listing.id(), listing.seller(), listing.item(), listing.priceCents(), listing.listedAt(),
                listing.expiresAt(), state, buyer);
    }

    private static String dayKey(UUID player, String item, long at) {
        return player + " " + Math.floorDiv(at, 86_400_000L) + " " + item;
    }
}
