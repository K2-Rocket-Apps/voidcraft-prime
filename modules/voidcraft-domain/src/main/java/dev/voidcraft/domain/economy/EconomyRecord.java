package dev.voidcraft.domain.economy;

import dev.voidcraft.model.economy.ItemBlob;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * One line of the economy journal. The journal is the truth: balances, listings and pending transactions are only
 * its projection, rebuilt by applying every record in order ({@link EconomyBook#apply}).
 *
 * <p>A transaction that moves items in or out of a player's inventory is written as a {@link Begin} before the
 * inventory changes and is decided later by a {@link Commit} or {@link Abort}, according to whether the player's
 * saved data shows the change (ADR-0196).
 */
public sealed interface EconomyRecord {

    /** @return when it was written, in epoch milliseconds */
    long at();

    /** What a transaction does. */
    sealed interface Action {
    }

    /**
     * One stack sold to the server.
     *
     * @param itemId what
     * @param count how many
     * @param fullCents its worth at the full price
     * @param paidCents what the player is paid after the daily allowance
     */
    record SaleLine(String itemId, int count, long fullCents, long paidCents) {

        public SaleLine {
            Objects.requireNonNull(itemId, "itemId");
            if (count < 1 || fullCents < 0 || paidCents < 0 || paidCents > fullCents) {
                throw new IllegalArgumentException("a sale line needs a count and 0 <= paid <= full");
            }
        }
    }

    /** Items sold to the server for credits. */
    record Sell(List<SaleLine> lines) implements Action {

        public Sell {
            lines = List.copyOf(lines);
        }

        /** @return what the player is paid */
        public long paidCents() {
            long total = 0;
            for (SaleLine line : lines) {
                total = Math.addExact(total, line.paidCents());
            }
            return total;
        }
    }

    /** A stack taken from the seller into escrow and offered at their own price. */
    record ListItem(long listing, ItemBlob item, long priceCents, long expiresAt) implements Action {

        public ListItem {
            Objects.requireNonNull(item, "item");
        }
    }

    /** A listing bought: the buyer pays the seller and gets the stack. */
    record Buy(long listing, UUID seller, long priceCents) implements Action {

        public Buy {
            Objects.requireNonNull(seller, "seller");
        }
    }

    /** A seller takes back an unsold or expired listing. */
    record Reclaim(long listing) implements Action {
    }

    /**
     * A transaction is opened, before any inventory changes.
     *
     * @param tx its id
     * @param key the idempotency key of the action that asked for it (a menu's confirm token)
     * @param player whose inventory it changes
     * @param seq the stamp the player's saved data carries once the change is saved
     * @param action what it does
     * @param at when
     */
    record Begin(UUID tx, String key, UUID player, long seq, Action action, long at) implements EconomyRecord {

        public Begin {
            Objects.requireNonNull(tx, "tx");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(action, "action");
        }
    }

    /** The player's saved data shows the change: it takes effect. */
    record Commit(UUID tx, long at) implements EconomyRecord {

        public Commit {
            Objects.requireNonNull(tx, "tx");
        }
    }

    /** It never reached the player's saved data (or was refused late): nothing happened. */
    record Abort(UUID tx, String reason, long at) implements EconomyRecord {

        public Abort {
            Objects.requireNonNull(tx, "tx");
            Objects.requireNonNull(reason, "reason");
        }
    }

    /** A listing passed its expiry unsold and waits for its seller to collect it. */
    record Expire(long listing, long at) implements EconomyRecord {
    }

    /**
     * An operator's correction, applied at once.
     *
     * @param tx its id
     * @param key its idempotency key
     * @param player whose balance
     * @param deltaCents credits added (negative: taken)
     * @param actor who did it
     * @param reason why
     * @param at when
     */
    record Adjust(UUID tx, String key, UUID player, long deltaCents, String actor, String reason, long at)
            implements EconomyRecord {

        public Adjust {
            Objects.requireNonNull(tx, "tx");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(actor, "actor");
            Objects.requireNonNull(reason, "reason");
        }
    }
}
