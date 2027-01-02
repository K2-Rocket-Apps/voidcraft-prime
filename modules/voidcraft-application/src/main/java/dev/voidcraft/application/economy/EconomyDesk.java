package dev.voidcraft.application.economy;

import dev.voidcraft.domain.economy.EconomyBook;
import dev.voidcraft.domain.economy.EconomyJournal;
import dev.voidcraft.domain.economy.EconomyRecord;
import dev.voidcraft.domain.economy.EconomyRecord.Begin;
import dev.voidcraft.domain.economy.EconomyRecord.SaleLine;
import dev.voidcraft.domain.economy.PriceAnchor;
import dev.voidcraft.domain.economy.PriceDeriver;
import dev.voidcraft.domain.economy.RawPrices;
import dev.voidcraft.domain.economy.SellQuote;
import dev.voidcraft.domain.economy.SellRules;
import dev.voidcraft.domain.economy.ShipPrices;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.economy.Credits;
import dev.voidcraft.model.economy.ItemBlob;
import dev.voidcraft.model.economy.PriceTable;
import dev.voidcraft.model.economy.RecipeBook;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Every Survival trade, run the same way (ADR-0196):
 *
 * <ol>
 * <li>the server prices it and checks it against the book (a client never sends a price);</li>
 * <li>a {@link Begin} is written to the journal and forced to disk;</li>
 * <li>the player's inventory is changed and their data stamped with the transaction's sequence number;</li>
 * <li>the player's data is saved, and the save hook ({@link #saved}) commits every transaction the saved stamp
 * covers.</li>
 * </ol>
 *
 * A crash before the save leaves the player's save file without the change and without the stamp, so the pending
 * transaction is aborted when they are next loaded; a crash after it leaves both, so it commits. Either way each item
 * and each credit exists once. Runs on the server thread.
 */
public final class EconomyDesk {

    /** Why a trade was refused. */
    public enum Refusal {
        CLOSED, TOO_FAST, DUPLICATE, BUSY, NOTHING_SELLABLE, UNSELLABLE_INCLUDED, INSUFFICIENT_FUNDS,
        NO_SUCH_LISTING, UNAVAILABLE, OWN_LISTING, NOT_YOURS, LISTING_LIMIT, PRICE_OUT_OF_RANGE, JOURNAL_FAILED,
        INVENTORY_CHANGED
    }

    /** The player data the desk must stamp and save; implemented over Minecraft's player list. */
    public interface PlayerData {
        /**
         * Stamps the player's in-memory data with a transaction's sequence number, written with their data.
         *
         * @param player the player
         * @param seq the sequence number
         */
        void stamp(UUID player, long seq);

        /**
         * Writes the player's data to their save file now. Once written, the implementation calls {@link #saved}
         * with the stamp it wrote (the same hook every other save of that player calls).
         *
         * @param player the player
         */
        void save(UUID player);
    }

    /**
     * Server settings ({@code config/voidcraft-economy.properties}).
     *
     * @param miningHourCredits the anchor: credits one hour of normal mining sells for
     * @param allowanceHours full-price sales per player per item per day, in mining hours
     * @param overPermille what the server pays past the allowance
     * @param maxListings open listings per seller
     * @param listingHours how long a listing stays on sale
     * @param minPriceCents the lowest listing price
     * @param maxPriceCents the highest listing price
     * @param minIntervalMillis the least time between two trades of one player
     */
    public record Settings(long miningHourCredits, double allowanceHours, int overPermille, int maxListings,
            int listingHours, long minPriceCents, long maxPriceCents, long minIntervalMillis) {

        /** @return the defaults: 1,000 cr an hour, an hour of each item a day, a fifth past it, 20 listings, 48 h */
        public static Settings defaults() {
            return new Settings(1_000, 1.0, 200, 20, 48, 1, 1_000_000_000_00L, 250);
        }

        public Settings {
            new PriceAnchor(miningHourCredits);
            if (!(allowanceHours >= 0) || allowanceHours > 1_000 || overPermille < 0 || overPermille > 1000
                    || maxListings < 0 || maxListings > 1_000 || listingHours < 1 || listingHours > 24 * 90
                    || minPriceCents < 1 || maxPriceCents < minPriceCents || minIntervalMillis < 0) {
                throw new IllegalArgumentException("economy settings out of range: " + this);
            }
        }

        /** @return the anchor */
        PriceAnchor anchor() {
            return new PriceAnchor(miningHourCredits);
        }

        /**
         * @param values the properties file's keys and values
         * @return the settings, the defaults for keys left out
         * @throws IllegalArgumentException naming an unknown key or a bad value
         */
        public static Settings parse(Map<String, String> values) {
            Settings d = defaults();
            Map<String, String> left = new HashMap<>(values);
            try {
                Settings parsed = new Settings(
                        longOf(left.remove("mining_hour_credits"), d.miningHourCredits()),
                        left.containsKey("daily_allowance_hours")
                                ? Double.parseDouble(left.remove("daily_allowance_hours").trim()) : d.allowanceHours(),
                        (int) longOf(left.remove("over_allowance_permille"), d.overPermille()),
                        (int) longOf(left.remove("max_listings"), d.maxListings()),
                        (int) longOf(left.remove("listing_hours"), d.listingHours()),
                        centsOf(left.remove("min_listing_price"), d.minPriceCents()),
                        centsOf(left.remove("max_listing_price"), d.maxPriceCents()),
                        longOf(left.remove("min_trade_interval_ms"), d.minIntervalMillis()));
                if (!left.isEmpty()) {
                    throw new IllegalArgumentException("unknown key " + new java.util.TreeSet<>(left.keySet()));
                }
                return parsed;
            } catch (NumberFormatException bad) {
                throw new IllegalArgumentException("not a number: " + bad.getMessage(), bad);
            }
        }

        private static long longOf(String text, long otherwise) {
            return text == null ? otherwise : Long.parseLong(text.trim());
        }

        private static long centsOf(String text, long otherwise) {
            return text == null ? otherwise : Credits.parse(text);
        }
    }

    /**
     * One stack a player offers to the server.
     *
     * @param itemId what
     * @param count how many
     * @param durabilityPermille what is left of it, 1000 when unworn
     */
    public record Offered(String itemId, int count, int durabilityPermille) {
    }

    /** One priced stack of a quote. */
    public record QuoteLine(String itemId, int count, long fullCents, long paidCents, boolean sellable) {
    }

    /** What the server would pay now. */
    public record Quote(List<QuoteLine> lines, long fullCents, long totalCents, boolean overAllowance) {
    }

    /** What happened. */
    public record Outcome(boolean done, Optional<Refusal> refusal, long cents, String detail) {

        static Outcome ok(long cents, String detail) {
            return new Outcome(true, Optional.empty(), cents, detail);
        }

        static Outcome refused(Refusal refusal, String detail) {
            return new Outcome(false, Optional.of(refusal), 0, detail);
        }
    }

    /** A listing as players see it. */
    public record ListingView(long id, UUID seller, ItemBlob item, long priceCents, long expiresAt, String state) {
    }

    /** An open transaction, for the operator. */
    public record PendingView(UUID tx, UUID player, long seq, String kind, long at) {
    }

    private final EconomyJournal journal;
    private final PlayerData players;
    private final LongSupplier clock;
    private final Settings settings;
    private final EconomyBook book;
    private final SellRules rules;
    private final Map<UUID, Long> lastTrade = new HashMap<>();
    private volatile PriceTable prices = new PriceTable(Map.of(), Map.of());
    private String closedReason;

    private EconomyDesk(EconomyJournal journal, PlayerData players, LongSupplier clock, Settings settings) {
        this.journal = journal;
        this.players = players;
        this.clock = clock;
        this.settings = settings;
        this.book = new EconomyBook(new EconomyBook.Limits(settings.maxListings(), settings.minPriceCents(),
                settings.maxPriceCents()));
        this.rules = SellRules.of(settings.anchor(), settings.allowanceHours(), settings.overPermille());
    }

    /**
     * Loads the journal. A journal that cannot be read leaves the desk closed: every trade is refused and the file
     * is not touched, so no balance is ever rebuilt from part of a journal.
     *
     * @return the desk
     */
    public static EconomyDesk open(EconomyJournal journal, PlayerData players, LongSupplier clock,
            Settings settings) {
        EconomyDesk desk = new EconomyDesk(Objects.requireNonNull(journal, "journal"),
                Objects.requireNonNull(players, "players"), Objects.requireNonNull(clock, "clock"),
                Objects.requireNonNull(settings, "settings"));
        try {
            for (EconomyRecord record : journal.load()) {
                desk.book.apply(record);
            }
        } catch (IOException | RuntimeException failure) {
            desk.closedReason = String.valueOf(failure.getMessage());
        }
        return desk;
    }

    /**
     * Prices every item from the standard hand table and the game's recipes.
     *
     * @param book the game's items, tags and recipes
     * @param settings whose mining hour anchors the table
     * @param serverExcluded items the server never buys beyond the table's own (spawn eggs)
     * @return the price table
     */
    public static PriceTable derivePrices(RecipeBook book, Settings settings, Set<String> serverExcluded) {
        return PriceDeriver.derive(book, StandardTable.RAW, settings.anchor(), serverExcluded);
    }

    /** @return the items the standard hand table never sells */
    public static Set<String> standardExclusions() {
        return StandardTable.RAW.excluded();
    }

    /** The standard hand table, read once on first use. */
    private static final class StandardTable {
        static final RawPrices RAW = RawPrices.standard();
    }

    /**
     * A ship class's shipyard price under these settings (the order flow is SY2 #816).
     *
     * @param grade hours of mining, the state she is sold in, and her price in cents (zero when never sold)
     */
    public record ShipPrice(ComponentGrade grade, double hours, String state, long cents) {
    }

    /** @return every ship class's price against this desk's mining hour */
    public List<ShipPrice> shipPrices() {
        List<ShipPrice> out = new ArrayList<>();
        for (ComponentGrade grade : ComponentGrade.values()) {
            ShipPrices.Offer offer = ShipPrices.offer(grade);
            out.add(new ShipPrice(grade, offer.hours(), offer.state().name(), offer.priceCents(settings.anchor())));
        }
        return out;
    }

    /** @param table the prices for this data-pack load */
    public void usePrices(PriceTable table) {
        this.prices = Objects.requireNonNull(table, "table");
    }

    /** @return the prices in use */
    public PriceTable prices() {
        return prices;
    }

    /** @return the settings */
    public Settings settings() {
        return settings;
    }

    /** @return whether trades are open */
    public boolean open() {
        return closedReason == null;
    }

    /** @return why trades are closed */
    public Optional<String> closedReason() {
        return Optional.ofNullable(closedReason);
    }

    // ---------------------------------------------------------------- reads

    /** @return the player's balance in cents */
    public long balance(UUID player) {
        return book.balance(player);
    }

    /** @return what the player may spend now */
    public long available(UUID player) {
        return book.available(player);
    }

    /** @return the player's open transaction */
    public Optional<PendingView> pendingOf(UUID player) {
        return book.pendingOf(player).map(EconomyDesk::view);
    }

    /** @return every open transaction */
    public List<PendingView> pending() {
        return book.pending().stream().map(EconomyDesk::view).toList();
    }

    /** @return listings on sale now, newest first */
    public List<ListingView> activeListings() {
        return book.activeListings(clock.getAsLong()).stream().map(EconomyDesk::view).toList();
    }

    /** @return this seller's listings not yet sold or collected, oldest first */
    public List<ListingView> openListingsOf(UUID seller) {
        return book.listingsOf(seller).stream().filter(l -> l.state() != EconomyBook.ListingState.SOLD
                && l.state() != EconomyBook.ListingState.CLOSED).map(EconomyDesk::view).toList();
    }

    /** @return one listing */
    public Optional<ListingView> listing(long id) {
        return book.listing(id).map(EconomyDesk::view);
    }

    /** @return every balance */
    public Map<UUID, Long> balances() {
        return book.balances();
    }

    /** @return the journal's length in records */
    public long records() {
        return book.records();
    }

    /**
     * @return a 16-hex-digit digest of the whole book (balances, sequences, listings, allowances), for restart checks
     */
    public String fingerprint() {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(book.fingerprint().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("every Java runtime has SHA-256", impossible);
        }
    }

    /**
     * @param player who sells
     * @param offered what
     * @return what the server would pay now
     */
    public Quote quote(UUID player, List<Offered> offered) {
        long now = clock.getAsLong();
        PriceTable table = prices;
        List<QuoteLine> lines = new ArrayList<>();
        Map<String, Long> soldNow = new HashMap<>();
        long full = 0;
        long total = 0;
        boolean over = false;
        for (Offered stack : offered) {
            long unit = table.unitPrice(stack.itemId());
            if (unit <= 0 || stack.count() <= 0) {
                lines.add(new QuoteLine(stack.itemId(), stack.count(), 0, 0, false));
                continue;
            }
            long before = book.soldToday(player, stack.itemId(), now) + soldNow.getOrDefault(stack.itemId(), 0L);
            SellQuote quote = SellQuote.of(unit, stack.count(), clampWear(stack.durabilityPermille()), before, rules);
            soldNow.merge(stack.itemId(), quote.fullCents(), Math::addExact);
            lines.add(new QuoteLine(stack.itemId(), stack.count(), quote.fullCents(), quote.paidCents(), true));
            full = Math.addExact(full, quote.fullCents());
            total = Math.addExact(total, quote.paidCents());
            over |= quote.overAllowanceCents() > 0;
        }
        return new Quote(lines, full, total, over);
    }

    private static int clampWear(int permille) {
        return Math.max(0, Math.min(1000, permille));
    }

    // ---------------------------------------------------------------- trades

    /**
     * Sells stacks to the server.
     *
     * @param key the menu's or command's one-time confirm token
     * @param player the seller
     * @param offered the stacks, as the server read them from the player's inventory
     * @param take removes exactly those stacks from the player's inventory; called only once the sale is journalled
     * @return what happened
     */
    public Outcome sell(String key, UUID player, List<Offered> offered, Runnable take) {
        Optional<Outcome> gate = gate(player);
        if (gate.isPresent()) {
            return gate.get();
        }
        Quote quote = quote(player, offered);
        boolean any = quote.lines().stream().anyMatch(QuoteLine::sellable);
        if (!any) {
            return Outcome.refused(Refusal.NOTHING_SELLABLE, "the server does not buy that");
        }
        if (quote.lines().stream().anyMatch(line -> !line.sellable())) {
            return Outcome.refused(Refusal.UNSELLABLE_INCLUDED, "take out what the server does not buy first");
        }
        List<SaleLine> lines = quote.lines().stream()
                .map(l -> new SaleLine(l.itemId(), l.count(), l.fullCents(), l.paidCents())).toList();
        return run(book.prepareSell(key, player, lines, clock.getAsLong()), player, take, quote.totalCents());
    }

    /**
     * Lists a stack on the auction house at the seller's own price.
     *
     * @param take removes the stack from the seller's inventory into escrow; called once journalled
     */
    public Outcome list(String key, UUID seller, ItemBlob item, long priceCents, Runnable take) {
        Optional<Outcome> gate = gate(seller);
        if (gate.isPresent()) {
            return gate.get();
        }
        long now = clock.getAsLong();
        long expires = now + settings.listingHours() * 3_600_000L;
        return run(book.prepareList(key, seller, item, priceCents, expires, now), seller, take, priceCents);
    }

    /**
     * Buys a listing. The caller has checked the buyer has room for the stack.
     *
     * @param give puts the stack into the buyer's inventory; called once journalled
     */
    public Outcome buy(String key, UUID buyer, long listingId, Consumer<ItemBlob> give) {
        Optional<Outcome> gate = gate(buyer);
        if (gate.isPresent()) {
            return gate.get();
        }
        Optional<EconomyBook.Listing> listing = book.listing(listingId);
        EconomyBook.Prepared prepared = book.prepareBuy(key, buyer, listingId, clock.getAsLong());
        return run(prepared, buyer, () -> give.accept(listing.orElseThrow().item()),
                listing.map(EconomyBook.Listing::priceCents).orElse(0L));
    }

    /**
     * Takes back an unsold or expired listing. The caller has checked the seller has room.
     *
     * @param give puts the stack back into the seller's inventory; called once journalled
     */
    public Outcome reclaim(String key, UUID seller, long listingId, Consumer<ItemBlob> give) {
        Optional<Outcome> gate = gate(seller);
        if (gate.isPresent()) {
            return gate.get();
        }
        Optional<EconomyBook.Listing> listing = book.listing(listingId);
        EconomyBook.Prepared prepared = book.prepareReclaim(key, seller, listingId, clock.getAsLong());
        return run(prepared, seller, () -> give.accept(listing.orElseThrow().item()), 0);
    }

    /**
     * An operator's correction: no inventory is touched, so it applies at once.
     */
    public Outcome adjust(String key, UUID player, long deltaCents, String actor, String reason) {
        if (!open()) {
            return Outcome.refused(Refusal.CLOSED, closedReason);
        }
        EconomyBook.Prepared prepared = book.prepareAdjust(key, player, deltaCents, actor, reason,
                clock.getAsLong());
        if (prepared.refusal().isPresent()) {
            return Outcome.refused(map(prepared.refusal().get()), prepared.refusal().get().name());
        }
        if (!write(prepared.record().get())) {
            return Outcome.refused(Refusal.JOURNAL_FAILED, closedReason);
        }
        return Outcome.ok(deltaCents, "adjusted");
    }

    /**
     * The save hook: the player's data was just written (or read on login) carrying {@code savedStamp}. Their open
     * transaction commits if the stamp covers it and aborts if not.
     *
     * @param player the player
     * @param savedStamp the stamp in the data written or read
     */
    public void saved(UUID player, long savedStamp) {
        if (!open()) {
            return;
        }
        for (EconomyRecord decision : book.resolve(player, savedStamp, clock.getAsLong())) {
            write(decision);
        }
    }

    /** Moves every listing past its time to its seller's collection. Call now and then from the server tick. */
    public void expireListings() {
        if (!open()) {
            return;
        }
        for (EconomyRecord expiry : book.expiries(clock.getAsLong())) {
            if (!write(expiry)) {
                return;
            }
        }
    }

    private Optional<Outcome> gate(UUID player) {
        if (!open()) {
            return Optional.of(Outcome.refused(Refusal.CLOSED, closedReason));
        }
        long now = clock.getAsLong();
        Long last = lastTrade.get(player);
        if (last != null && now - last < settings.minIntervalMillis()) {
            return Optional.of(Outcome.refused(Refusal.TOO_FAST, "wait a moment"));
        }
        lastTrade.put(player, now);
        return Optional.empty();
    }

    private Outcome run(EconomyBook.Prepared prepared, UUID player, Runnable change, long cents) {
        if (prepared.refusal().isPresent()) {
            EconomyBook.Refusal why = prepared.refusal().get();
            return Outcome.refused(map(why), why.name());
        }
        Begin begin = (Begin) prepared.record().get();
        if (!write(begin)) {
            return Outcome.refused(Refusal.JOURNAL_FAILED, closedReason);
        }
        try {
            change.run();
        } catch (RuntimeException changed) {
            // Nothing is stamped, so no save can commit it: abort now rather than block the player until one.
            write(new EconomyRecord.Abort(begin.tx(), "inventory changed: " + changed.getMessage(),
                    clock.getAsLong()));
            return Outcome.refused(Refusal.INVENTORY_CHANGED, String.valueOf(changed.getMessage()));
        }
        players.stamp(player, begin.seq());
        players.save(player);
        if (book.pendingOf(player).map(open -> open.tx().equals(begin.tx())).orElse(false)) {
            return new Outcome(true, Optional.empty(), cents, "pending until the player's data is saved");
        }
        return Outcome.ok(cents, "done");
    }

    /** @return whether the record is durable and applied; a failed write closes the desk */
    private boolean write(EconomyRecord record) {
        try {
            journal.append(record);
        } catch (IOException failure) {
            closedReason = "the economy journal could not be written: " + failure.getMessage();
            return false;
        }
        book.apply(record);
        return true;
    }

    private static Refusal map(EconomyBook.Refusal refusal) {
        return switch (refusal) {
            case DUPLICATE_KEY -> Refusal.DUPLICATE;
            case BUSY -> Refusal.BUSY;
            case INSUFFICIENT_FUNDS -> Refusal.INSUFFICIENT_FUNDS;
            case NOTHING_TO_SELL -> Refusal.NOTHING_SELLABLE;
            case NO_SUCH_LISTING -> Refusal.NO_SUCH_LISTING;
            case LISTING_UNAVAILABLE -> Refusal.UNAVAILABLE;
            case OWN_LISTING -> Refusal.OWN_LISTING;
            case NOT_YOURS -> Refusal.NOT_YOURS;
            case LISTING_LIMIT -> Refusal.LISTING_LIMIT;
            case PRICE_OUT_OF_RANGE -> Refusal.PRICE_OUT_OF_RANGE;
        };
    }

    private static PendingView view(Begin begin) {
        return new PendingView(begin.tx(), begin.player(), begin.seq(),
                begin.action().getClass().getSimpleName(), begin.at());
    }

    private static ListingView view(EconomyBook.Listing listing) {
        return new ListingView(listing.id(), listing.seller(), listing.item(), listing.priceCents(),
                listing.expiresAt(), listing.state().name());
    }
}
