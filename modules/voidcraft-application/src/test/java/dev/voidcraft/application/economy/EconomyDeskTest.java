package dev.voidcraft.application.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.application.economy.EconomyDesk.Offered;
import dev.voidcraft.application.economy.EconomyDesk.Outcome;
import dev.voidcraft.domain.economy.EconomyJournal;
import dev.voidcraft.domain.economy.EconomyRecord;
import dev.voidcraft.model.economy.ItemBlob;
import dev.voidcraft.model.economy.PriceSource;
import dev.voidcraft.model.economy.PriceTable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The desk runs every trade the same way: journal the transaction, change the inventory and stamp the player's data,
 * save the player, and only then commit. A crash at any point leaves each item and each credit in exactly one place,
 * which these tests show by killing the server (an {@link Error} nothing catches) at every step and restarting it
 * from the journal and the player's save file, as a real restart does.
 */
class EconomyDeskTest {

    private static final UUID ALICE = new UUID(0, 1);
    private static final UUID BOB = new UUID(0, 2);
    private static final ItemBlob DIAMONDS = new ItemBlob("minecraft:diamond", 10, "");
    private static final PriceTable PRICES = new PriceTable(
            Map.of("minecraft:diamond", 588_235L, "minecraft:cobblestone", 500L),
            Map.of("minecraft:diamond", PriceSource.HAND, "minecraft:cobblestone", PriceSource.HAND));

    /** The kill -KILL of these tests: an Error the desk must not catch. */
    static final class Crash extends Error {
        private static final long serialVersionUID = 1L;

        Crash() {
            super("killed", null, false, false);
        }
    }

    enum Step { AFTER_BEGIN, AFTER_INVENTORY, AFTER_SAVE, NONE }

    /** A journal that survives a crash, and can crash right after writing a Begin. */
    static class Disk implements EconomyJournal {
        final List<EconomyRecord> records = new ArrayList<>();
        Step crashAt = Step.NONE;

        @Override
        public List<EconomyRecord> load() throws java.io.IOException {
            return List.copyOf(records);
        }

        @Override
        public void append(EconomyRecord record) {
            records.add(record);
            if (crashAt == Step.AFTER_BEGIN && record instanceof EconomyRecord.Begin) {
                throw new Crash();
            }
        }

        @Override
        public void close() {
        }
    }

    /** Players' inventories in memory, their save files, and the save hook that tells the desk. */
    final class Players implements EconomyDesk.PlayerData {
        final Map<UUID, List<ItemBlob>> memory = new HashMap<>();
        final Map<UUID, Long> stampInMemory = new HashMap<>();
        final Map<UUID, List<ItemBlob>> savedInventory = new HashMap<>();
        final Map<UUID, Long> savedStamp = new HashMap<>();
        Step crashAt = Step.NONE;
        EconomyDesk desk;

        void give(UUID player, ItemBlob item) {
            memory.computeIfAbsent(player, p -> new ArrayList<>()).add(item);
            save(player);
        }

        @Override
        public void stamp(UUID player, long seq) {
            stampInMemory.put(player, seq);
            if (crashAt == Step.AFTER_INVENTORY) {
                throw new Crash();
            }
        }

        @Override
        public void save(UUID player) {
            savedInventory.put(player, List.copyOf(memory.getOrDefault(player, List.of())));
            savedStamp.put(player, stampInMemory.getOrDefault(player, 0L));
            if (crashAt == Step.AFTER_SAVE) {
                throw new Crash();
            }
            desk.saved(player, savedStamp.get(player));
        }

        /** The server restarts: memory is what the save files say. */
        void restart() {
            memory.clear();
            stampInMemory.clear();
            savedInventory.forEach((p, items) -> memory.put(p, new ArrayList<>(items)));
            stampInMemory.putAll(savedStamp);
            crashAt = Step.NONE;
        }

        int count(UUID player, String item) {
            return memory.getOrDefault(player, List.of()).stream().filter(i -> i.itemId().equals(item))
                    .mapToInt(ItemBlob::count).sum();
        }
    }

    private final Disk disk = new Disk();
    private final Players players = new Players();
    private final AtomicLong clock = new AtomicLong(1_000_000);
    private EconomyDesk desk = open();

    private EconomyDesk open() {
        EconomyDesk opened = EconomyDesk.open(disk, players, clock::get, EconomyDesk.Settings.defaults());
        opened.usePrices(PRICES);
        players.desk = opened;
        return opened;
    }

    private EconomyDesk restart() {
        players.restart();
        disk.crashAt = Step.NONE;
        desk = open();
        for (UUID player : List.of(ALICE, BOB)) {
            desk.saved(player, players.savedStamp.getOrDefault(player, 0L));
        }
        return desk;
    }

    private Outcome sellDiamonds(String key) {
        clock.addAndGet(1_000);
        return desk.sell(key, ALICE, List.of(new Offered("minecraft:diamond", 10, 1000)),
                () -> players.memory.get(ALICE).removeIf(i -> i.itemId().equals("minecraft:diamond")));
    }

    @Test
    @DisplayName("selling 10 diamonds pays the server's price once and takes the diamonds")
    void aSale() {
        players.give(ALICE, DIAMONDS);
        Outcome sold = sellDiamonds("menu-1");
        assertTrue(sold.done(), sold::toString);
        assertEquals(58_823, sold.cents(), "10 x 58.8235 cr, rounded down to the cent");
        assertEquals(58_823, desk.balance(ALICE));
        assertEquals(0, players.count(ALICE, "minecraft:diamond"));
        Outcome again = sellDiamonds("menu-1");
        assertEquals(EconomyDesk.Refusal.DUPLICATE, again.refusal().orElseThrow());
        assertEquals(58_823, desk.balance(ALICE));
    }

    @ParameterizedTest(name = "killed {0}")
    @EnumSource(Step.class)
    @DisplayName("a sale killed at any step leaves the diamonds or the credits, never both and never neither")
    void aSaleKilledAnywhere(Step step) {
        players.give(ALICE, DIAMONDS);
        disk.crashAt = step;
        players.crashAt = step;
        try {
            sellDiamonds("menu-1");
        } catch (Crash killed) {
            assertTrue(step != Step.NONE);
        }
        restart();
        int diamonds = players.count(ALICE, "minecraft:diamond");
        long credits = desk.balance(ALICE);
        assertTrue((diamonds == 10 && credits == 0) || (diamonds == 0 && credits == 58_823),
                step + ": " + diamonds + " diamonds and " + credits + " cents");
        assertEquals(step == Step.AFTER_SAVE || step == Step.NONE, credits > 0, step.toString());
        assertTrue(desk.pendingOf(ALICE).isEmpty());
        restart();
        assertEquals(credits, desk.balance(ALICE), "a second restart changes nothing");
    }

    @Test
    @DisplayName("an inventory change that throws aborts at once: nothing paid, the player free to trade again")
    void aChangeThatThrowsAborts() {
        players.give(ALICE, DIAMONDS);
        Outcome failed = desk.sell("menu-x", ALICE, List.of(new Offered("minecraft:diamond", 10, 1000)), () -> {
            throw new IllegalStateException("the inventory changed during a sale");
        });
        assertEquals(EconomyDesk.Refusal.INVENTORY_CHANGED, failed.refusal().orElseThrow());
        assertEquals(0, desk.balance(ALICE));
        assertTrue(desk.pendingOf(ALICE).isEmpty(), "no transaction left open");
        clock.addAndGet(1_000);
        assertTrue(sellDiamonds("menu-y").done(), "the next trade is not blocked");
        assertEquals(58_823, restart().balance(ALICE), "and a restart agrees");
    }

    @Test
    @DisplayName("the operator's fingerprint is a short digest of the whole book, the same after a restart")
    void fingerprintIsADigest() {
        String empty = desk.fingerprint();
        assertTrue(empty.matches("[0-9a-f]{16}"), empty);
        players.give(ALICE, DIAMONDS);
        assertTrue(sellDiamonds("menu-f").done());
        String sold = desk.fingerprint();
        assertTrue(sold.matches("[0-9a-f]{16}") && !sold.equals(empty), sold);
        assertEquals(sold, restart().fingerprint());
    }

    @Test
    @DisplayName("an unsellable item is refused; a client never names a price")
    void unsellable() {
        Outcome refused = desk.sell("m", ALICE, List.of(new Offered("minecraft:bedrock", 1, 1000)), () -> {
        });
        assertEquals(EconomyDesk.Refusal.NOTHING_SELLABLE, refused.refusal().orElseThrow());
        assertEquals(0, desk.quote(ALICE, List.of(new Offered("minecraft:bedrock", 64, 1000))).totalCents());
    }

    @Test
    @DisplayName("a player sells to another through the auction house at their own price, and the server takes none")
    void auction() {
        players.give(ALICE, DIAMONDS);
        desk.adjust("op-bob", BOB, 50_000_00, "test", "starting money");
        clock.addAndGet(1_000);
        Outcome listed = desk.list("list-1", ALICE, DIAMONDS, 2_000_00,
                () -> players.memory.get(ALICE).remove(DIAMONDS));
        assertTrue(listed.done(), listed::toString);
        assertEquals(1, desk.activeListings().size());
        long id = desk.activeListings().get(0).id();
        clock.addAndGet(1_000);
        Outcome bought = desk.buy("buy-1", BOB, id, item -> players.memory
                .computeIfAbsent(BOB, p -> new ArrayList<>()).add(item));
        assertTrue(bought.done(), bought::toString);
        assertEquals(10, players.count(BOB, "minecraft:diamond"));
        assertEquals(2_000_00, desk.balance(ALICE));
        assertEquals(48_000_00, desk.balance(BOB));
        assertTrue(desk.activeListings().isEmpty());
    }

    @ParameterizedTest(name = "killed {0}")
    @EnumSource(Step.class)
    @DisplayName("a purchase killed at any step: the buyer has the goods and paid, or neither; the seller likewise")
    void aPurchaseKilledAnywhere(Step step) {
        players.give(ALICE, DIAMONDS);
        desk.adjust("op-bob", BOB, 50_000_00, "test", "starting money");
        clock.addAndGet(1_000);
        desk.list("list-1", ALICE, DIAMONDS, 2_000_00, () -> players.memory.get(ALICE).remove(DIAMONDS));
        long id = desk.activeListings().get(0).id();
        disk.crashAt = step;
        players.crashAt = step;
        clock.addAndGet(1_000);
        try {
            desk.buy("buy-1", BOB, id, item -> players.memory.computeIfAbsent(BOB, p -> new ArrayList<>()).add(item));
        } catch (Crash killed) {
            assertTrue(step != Step.NONE);
        }
        restart();
        boolean bought = players.count(BOB, "minecraft:diamond") == 10;
        assertEquals(bought ? 48_000_00 : 50_000_00, desk.balance(BOB), step.toString());
        assertEquals(bought ? 2_000_00 : 0, desk.balance(ALICE), step.toString());
        assertEquals(bought ? 0 : 1, desk.activeListings().size(), step + ": an unbought listing is on sale again");
        assertEquals(0, players.count(ALICE, "minecraft:diamond"), "the seller's goods are in escrow or sold");
    }

    @Test
    @DisplayName("a seller takes an unsold listing back into their inventory")
    void reclaim() {
        players.give(ALICE, DIAMONDS);
        clock.addAndGet(1_000);
        desk.list("list-1", ALICE, DIAMONDS, 2_000_00, () -> players.memory.get(ALICE).remove(DIAMONDS));
        long id = desk.activeListings().get(0).id();
        clock.addAndGet(1_000);
        Outcome back = desk.reclaim("back-1", ALICE, id,
                item -> players.memory.computeIfAbsent(ALICE, p -> new ArrayList<>()).add(item));
        assertTrue(back.done(), back::toString);
        assertEquals(10, players.count(ALICE, "minecraft:diamond"));
        assertEquals(EconomyDesk.Refusal.UNAVAILABLE, desk.buy("late", BOB, id, item -> {
        }).refusal().orElseThrow());
    }

    @Test
    @DisplayName("a player acting faster than the rate limit is refused without touching anything")
    void rateLimit() {
        players.give(ALICE, DIAMONDS);
        players.give(ALICE, new ItemBlob("minecraft:cobblestone", 64, ""));
        assertTrue(sellDiamonds("a").done());
        Outcome fast = desk.sell("b", ALICE, List.of(new Offered("minecraft:cobblestone", 64, 1000)), () -> {
            throw new AssertionError("a refused sale must not touch the inventory");
        });
        assertEquals(EconomyDesk.Refusal.TOO_FAST, fast.refusal().orElseThrow());
    }

    @Test
    @DisplayName("a journal that cannot be read closes the economy instead of starting from a wrong balance")
    void closedOnABadJournal() {
        EconomyJournal broken = new Disk() {
            @Override
            public List<EconomyRecord> load() throws java.io.IOException {
                throw new java.io.IOException("damaged at line 7");
            }
        };
        EconomyDesk closed = EconomyDesk.open(broken, players, clock::get, EconomyDesk.Settings.defaults());
        closed.usePrices(PRICES);
        assertFalse(closed.open());
        assertEquals(EconomyDesk.Refusal.CLOSED, closed.sell("m", ALICE,
                List.of(new Offered("minecraft:diamond", 1, 1000)), () -> {
                }).refusal().orElseThrow());
        assertTrue(closed.closedReason().orElseThrow().contains("line 7"));
    }

    @Test
    @DisplayName("past the daily allowance for an item the server pays a fifth, and the quote says so")
    void allowance() {
        EconomyDesk.Settings tight = new EconomyDesk.Settings(1_000, 0.05, 200, 20, 48, 1, 1_000_000_000_00L, 0);
        EconomyDesk small = EconomyDesk.open(new Disk(), players, clock::get, tight);
        small.usePrices(PRICES);
        players.desk = small;
        EconomyDesk.Quote quote = small.quote(ALICE, List.of(new Offered("minecraft:diamond", 10, 1000)));
        assertEquals(58_823, quote.fullCents());
        assertEquals(5_000 + (58_823 - 5_000) / 5, quote.totalCents());
        assertTrue(quote.overAllowance());
    }
}
