package dev.voidcraft.model.firecontrol;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * What the server made of one seat's last bank fire (Issue #272, ADR-0071), counted per bank.
 *
 * <p>A single-mount press is answered by one {@link FireResult}; a bank fire can name sixty mounts,
 * and sixty results would push every other answer off a seat's four-result history. So a bank fire is
 * answered by this instead: per bank it named, how many mounts fired, how many of those shots struck
 * something, and — for each that did not fire — why, under {@link SalvoCount}'s words. Every count is
 * the answer of the owner that decided it: the planner's refusal, the weapon or launcher system's
 * own refusal, or the shot's resolution. Nothing here names a struck ship, a target or a mount by
 * anything but its bank.
 *
 * @param sequence the command's own sequence
 * @param selector what the press named, empty when the pipeline refused it before any handler read it
 * @param refused why the whole command fired nothing before any mount was considered — nothing
 *     designated, no such mount, not at the console — empty when mounts were considered
 * @param banks one row per bank the command considered, in bank-index order, at most
 *     {@link WeaponBank#COUNT}
 */
public record SalvoResult(
        long sequence, Optional<BankSelector> selector, Optional<FireRefusal> refused, List<Bank> banks) {

    public SalvoResult {
        Objects.requireNonNull(selector, "selector");
        Objects.requireNonNull(refused, "refused");
        Objects.requireNonNull(banks, "banks");
        banks = List.copyOf(banks);
        if (sequence <= 0L) {
            throw new IllegalArgumentException("a salvo's sequence must be positive, got " + sequence);
        }
        if (banks.size() > WeaponBank.COUNT) {
            throw new IllegalArgumentException("a salvo names at most " + WeaponBank.COUNT + " banks");
        }
        if (refused.isPresent() && !banks.isEmpty()) {
            throw new IllegalArgumentException("a refused salvo considered no mount");
        }
        for (int index = 1; index < banks.size(); index++) {
            if (banks.get(index).bank().index() <= banks.get(index - 1).bank().index()) {
                throw new IllegalArgumentException("salvo banks must be unique and in bank order");
            }
        }
    }

    /**
     * A command refused as a whole.
     *
     * @param sequence the command's sequence
     * @param selector what it named, when known
     * @param refusal why
     * @return the result
     */
    public static SalvoResult refused(long sequence, Optional<BankSelector> selector, FireRefusal refusal) {
        return new SalvoResult(sequence, selector, Optional.of(refusal), List.of());
    }

    /**
     * One counter summed over every bank.
     *
     * @param count the counter
     * @return its total
     */
    public int total(SalvoCount count) {
        int total = 0;
        for (Bank bank : banks) {
            total += bank.count(count);
        }
        return total;
    }

    /**
     * One bank's row, when the salvo named it.
     *
     * @param bank the bank
     * @return its row
     */
    public Optional<Bank> bank(WeaponBank bank) {
        for (Bank row : banks) {
            if (row.bank().equals(bank)) {
                return Optional.of(row);
            }
        }
        return Optional.empty();
    }

    /**
     * One bank's counts.
     *
     * @param bank the bank
     * @param counts one value per {@link SalvoCount}, in declaration order, each 0 to {@value #MAXIMUM_COUNT}
     */
    public record Bank(WeaponBank bank, List<Integer> counts) {

        /** The largest any one counter carries: the width of the byte it rides as. */
        public static final int MAXIMUM_COUNT = 255;

        public Bank {
            Objects.requireNonNull(bank, "bank");
            Objects.requireNonNull(counts, "counts");
            counts = List.copyOf(counts);
            if (counts.size() != SalvoCount.values().length) {
                throw new IllegalArgumentException("a bank row carries one count per SalvoCount");
            }
            for (int value : counts) {
                if (value < 0 || value > MAXIMUM_COUNT) {
                    throw new IllegalArgumentException("a salvo count is 0.." + MAXIMUM_COUNT + ", got " + value);
                }
            }
            if (counts.get(SalvoCount.HIT.ordinal()) > counts.get(SalvoCount.FIRED.ordinal())) {
                throw new IllegalArgumentException("a bank cannot hit with more shots than it fired");
            }
        }

        /**
         * A row with every counter zero.
         *
         * @param bank the bank
         * @return the row
         */
        public static Bank empty(WeaponBank bank) {
            List<Integer> zero = new ArrayList<>();
            for (int index = 0; index < SalvoCount.values().length; index++) {
                zero.add(0);
            }
            return new Bank(bank, zero);
        }

        /**
         * One counter.
         *
         * @param count which
         * @return its value
         */
        public int count(SalvoCount count) {
            return counts.get(Objects.requireNonNull(count, "count").ordinal());
        }

        /**
         * This row with one counter raised by one, saturating.
         *
         * @param count which
         * @return the new row
         */
        public Bank plus(SalvoCount count) {
            List<Integer> next = new ArrayList<>(counts);
            next.set(count.ordinal(), Math.min(MAXIMUM_COUNT, next.get(count.ordinal()) + 1));
            return new Bank(bank, next);
        }

        /**
         * This row with one counter lowered by one, never below zero.
         *
         * @param count which
         * @return the new row
         */
        public Bank minus(SalvoCount count) {
            List<Integer> next = new ArrayList<>(counts);
            next.set(count.ordinal(), Math.max(0, next.get(count.ordinal()) - 1));
            List<Integer> checked = next;
            if (checked.get(SalvoCount.HIT.ordinal()) > checked.get(SalvoCount.FIRED.ordinal())) {
                checked.set(SalvoCount.HIT.ordinal(), checked.get(SalvoCount.FIRED.ordinal()));
            }
            return new Bank(bank, checked);
        }

        /** @return how many mounts of this bank the command considered */
        public int considered() {
            int total = 0;
            for (SalvoCount count : SalvoCount.values()) {
                if (count != SalvoCount.HIT) {
                    total += count(count);
                }
            }
            return total;
        }
    }
}
