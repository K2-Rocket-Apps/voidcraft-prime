package dev.voidcraft.domain.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.economy.EconomyBook.Prepared;
import dev.voidcraft.domain.economy.EconomyBook.Refusal;
import dev.voidcraft.domain.economy.EconomyRecord.Begin;
import dev.voidcraft.model.economy.ItemBlob;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The ledger and the auction house as one book of records. Nothing changes until a record is applied, and applying
 * the same records again (a restart) gives the same book.
 */
class EconomyBookTest {

    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final UUID CAROL = new UUID(0, 3);
    private static final ItemBlob IRON = new ItemBlob("minecraft:iron_ingot", 16, "");
    private static final long DAY = 86_400_000L;

    private final EconomyBook book = new EconomyBook(new EconomyBook.Limits(3, 1, 10_000_000_00L));
    private final List<EconomyRecord> journal = new ArrayList<>();
    private long now = 10 * DAY;

    private EconomyRecord keep(EconomyRecord record) {
        journal.add(record);
        book.apply(record);
        return record;
    }

    private Begin begin(Prepared prepared) {
        assertTrue(prepared.refusal().isEmpty(), () -> "refused: " + prepared.refusal());
        return (Begin) keep(prepared.record().orElseThrow());
    }

    private void commit(Begin begin) {
        keep(new EconomyRecord.Commit(begin.tx(), now));
    }

    private Begin sell(UUID player, long cents, String key) {
        return begin(book.prepareSell(key, player,
                List.of(new EconomyRecord.SaleLine("minecraft:diamond", 1, cents, cents)), now));
    }

    @Test
    @DisplayName("a sale raises the balance once, only when committed")
    void aSaleCreditsOnCommit() {
        Begin sale = sell(ALICE, 500, "k1");
        assertEquals(0, book.balance(ALICE));
        assertEquals(1, sale.seq());
        commit(sale);
        assertEquals(500, book.balance(ALICE));
        keep(new EconomyRecord.Commit(sale.tx(), now));
        assertEquals(500, book.balance(ALICE), "a second commit of the same transaction does nothing");
        assertEquals(500, book.soldToday(ALICE, "minecraft:diamond", now));
        assertEquals(0, book.soldToday(ALICE, "minecraft:diamond", now + DAY));
    }

    @Test
    @DisplayName("the same idempotency key twice is refused: a double confirm pays once")
    void duplicateKeysAreRefused() {
        commit(sell(ALICE, 500, "k1"));
        Prepared again = book.prepareSell("k1", ALICE,
                List.of(new EconomyRecord.SaleLine("minecraft:diamond", 1, 500, 500)), now);
        assertEquals(Refusal.DUPLICATE_KEY, again.refusal().orElseThrow());
        assertEquals(500, book.balance(ALICE));
    }

    @Test
    @DisplayName("an aborted sale leaves nothing, and a player has one open transaction at a time")
    void abortsAndOneAtATime() {
        Begin sale = sell(ALICE, 500, "k1");
        assertEquals(Refusal.BUSY, book.prepareSell("k2", ALICE,
                List.of(new EconomyRecord.SaleLine("minecraft:diamond", 1, 1, 1)), now).refusal().orElseThrow());
        keep(new EconomyRecord.Abort(sale.tx(), "test", now));
        assertEquals(0, book.balance(ALICE));
        assertEquals(2, sell(ALICE, 100, "k2").seq(), "a sequence number is never reused, aborted or not");
    }

    @Test
    @DisplayName("a pending transaction resolves by the player's saved stamp: saved at or after it commits")
    void resolveBySavedStamp() {
        Begin first = sell(ALICE, 500, "k1");
        assertTrue(book.resolve(ALICE, 0, now).get(0) instanceof EconomyRecord.Abort);
        keep(book.resolve(ALICE, 0, now).get(0));
        Begin second = sell(ALICE, 700, "k2");
        List<EconomyRecord> decided = book.resolve(ALICE, second.seq(), now);
        assertEquals(1, decided.size());
        assertTrue(decided.get(0) instanceof EconomyRecord.Commit);
        keep(decided.get(0));
        assertEquals(700, book.balance(ALICE));
        assertTrue(book.resolve(ALICE, 99, now).isEmpty());
        assertTrue(first.seq() < second.seq());
    }

    @Test
    @DisplayName("a listing shows only once committed; a buyer pays the seller's own price, once")
    void listAndBuy() {
        commit(sell(BOB, 10_000, "bob-money"));
        Begin list = begin(book.prepareList("l1", ALICE, IRON, 2_500, now + DAY, now));
        assertTrue(book.activeListings(now).isEmpty(), "escrowed goods are not on sale until the escrow is saved");
        commit(list);
        assertEquals(1, book.activeListings(now).size());
        long id = book.activeListings(now).get(0).id();
        assertEquals(IRON, book.listing(id).orElseThrow().item());

        Begin buy = begin(book.prepareBuy("b1", BOB, id, now));
        assertEquals(7_500, book.available(BOB), "the price is held while the purchase is pending");
        assertEquals(Refusal.LISTING_UNAVAILABLE, book.prepareBuy("c1", CAROL, id, now).refusal().orElseThrow());
        commit(buy);
        assertEquals(7_500, book.balance(BOB));
        assertEquals(2_500, book.balance(ALICE));
        assertTrue(book.activeListings(now).isEmpty());
        assertEquals(EconomyBook.ListingState.SOLD, book.listing(id).orElseThrow().state());
    }

    @Test
    @DisplayName("a buyer cannot overdraw, cannot buy their own listing, and an aborted purchase frees it")
    void buyRefusals() {
        commit(begin(book.prepareList("l1", ALICE, IRON, 2_500, now + DAY, now)));
        long id = book.activeListings(now).get(0).id();
        assertEquals(Refusal.INSUFFICIENT_FUNDS, book.prepareBuy("b1", BOB, id, now).refusal().orElseThrow());
        assertEquals(Refusal.OWN_LISTING, book.prepareBuy("a1", ALICE, id, now).refusal().orElseThrow());
        assertEquals(Refusal.NO_SUCH_LISTING, book.prepareBuy("b2", BOB, 999, now).refusal().orElseThrow());
        commit(sell(BOB, 3_000, "bob-money"));
        Begin buy = begin(book.prepareBuy("b3", BOB, id, now));
        keep(new EconomyRecord.Abort(buy.tx(), "test", now));
        assertEquals(3_000, book.available(BOB));
        assertEquals(1, book.activeListings(now).size());
    }

    @Test
    @DisplayName("a seller may take an unsold listing back; an expired one waits to be collected")
    void reclaimAndExpire() {
        commit(begin(book.prepareList("l1", ALICE, IRON, 2_500, now + DAY, now)));
        commit(begin(book.prepareList("l2", ALICE, IRON, 2_600, now + DAY, now)));
        long first = book.listingsOf(ALICE).get(0).id();
        assertEquals(Refusal.NOT_YOURS, book.prepareReclaim("x", BOB, first, now).refusal().orElseThrow());
        commit(begin(book.prepareReclaim("r1", ALICE, first, now)));
        assertEquals(EconomyBook.ListingState.CLOSED, book.listing(first).orElseThrow().state());

        now += 2 * DAY;
        List<EconomyRecord> expiries = book.expiries(now);
        assertEquals(1, expiries.size());
        expiries.forEach(this::keep);
        long second = book.listingsOf(ALICE).stream().filter(l -> l.state() == EconomyBook.ListingState.EXPIRED)
                .findFirst().orElseThrow().id();
        assertTrue(book.activeListings(now).isEmpty());
        commit(begin(book.prepareReclaim("r2", ALICE, second, now)));
        assertEquals(EconomyBook.ListingState.CLOSED, book.listing(second).orElseThrow().state());
    }

    @Test
    @DisplayName("a seller has a limited number of open listings, and a price must be in range")
    void listingLimits() {
        for (int i = 0; i < 3; i++) {
            commit(begin(book.prepareList("l" + i, ALICE, IRON, 100, now + DAY, now)));
        }
        assertEquals(Refusal.LISTING_LIMIT,
                book.prepareList("l9", ALICE, IRON, 100, now + DAY, now).refusal().orElseThrow());
        assertEquals(Refusal.PRICE_OUT_OF_RANGE,
                book.prepareList("p0", BOB, IRON, 0, now + DAY, now).refusal().orElseThrow());
        assertEquals(Refusal.PRICE_OUT_OF_RANGE,
                book.prepareList("p1", BOB, IRON, 10_000_000_01L, now + DAY, now).refusal().orElseThrow());
    }

    @Test
    @DisplayName("an operator correction can add or take credits, never below zero")
    void adjustments() {
        assertEquals(Refusal.INSUFFICIENT_FUNDS,
                book.prepareAdjust("a1", ALICE, -1, "op", "test", now).refusal().orElseThrow());
        keep(book.prepareAdjust("a2", ALICE, 900, "op", "refund", now).record().orElseThrow());
        keep(book.prepareAdjust("a3", ALICE, -400, "op", "fix", now).record().orElseThrow());
        assertEquals(500, book.balance(ALICE));
    }

    @Test
    @DisplayName("replaying the journal into a new book gives exactly the same book")
    void replayReconstructs() {
        commit(sell(BOB, 10_000, "bob"));
        commit(begin(book.prepareList("l1", ALICE, IRON, 2_500, now + DAY, now)));
        long id = book.activeListings(now).get(0).id();
        commit(begin(book.prepareBuy("b1", BOB, id, now)));
        begin(book.prepareList("l2", ALICE, IRON, 900, now + DAY, now));
        keep(book.prepareAdjust("a1", CAROL, 42, "op", "gift", now).record().orElseThrow());

        EconomyBook again = new EconomyBook(new EconomyBook.Limits(3, 1, 10_000_000_00L));
        journal.forEach(again::apply);
        assertEquals(book.fingerprint(), again.fingerprint());
        assertEquals(7_500, again.balance(BOB));
        assertEquals(2_500, again.balance(ALICE));
        assertEquals(42, again.balance(CAROL));
        assertFalse(again.pendingOf(ALICE).isEmpty());
        assertEquals(book.nextSeq(ALICE), again.nextSeq(ALICE));
        assertEquals(Refusal.DUPLICATE_KEY, again.prepareSell("bob", BOB,
                List.of(new EconomyRecord.SaleLine("minecraft:diamond", 1, 1, 1)), now).refusal().orElseThrow());
    }
}
