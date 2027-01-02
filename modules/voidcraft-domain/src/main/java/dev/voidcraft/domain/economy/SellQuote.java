package dev.voidcraft.domain.economy;

import dev.voidcraft.model.economy.PriceTable;

/**
 * What the server pays for one stack, worked out on the server only.
 *
 * @param fullCents the stack at the full price
 * @param paidCents what the player is paid, after the daily allowance
 * @param overAllowanceCents the part of {@code fullCents} past the allowance, paid at the reduced rate
 */
public record SellQuote(long fullCents, long paidCents, long overAllowanceCents) {

    /**
     * @param unitPrice the price of one, in {@link PriceTable#SCALE} units
     * @param count how many
     * @param durabilityPermille what is left of a tool or armour piece, 1000 for anything unworn
     * @param soldTodayCents what this player has already sold of this item today, at full price
     * @param rules the allowance
     * @return the quote, rounded down to the cent
     */
    public static SellQuote of(long unitPrice, int count, int durabilityPermille, long soldTodayCents,
            SellRules rules) {
        if (unitPrice < 0 || count < 0 || durabilityPermille < 0 || durabilityPermille > 1000) {
            throw new IllegalArgumentException("a quote needs a non-negative price and count, and wear 0 to 1000");
        }
        long units = Math.multiplyExact(Math.multiplyExact(unitPrice, count), durabilityPermille) / 1000;
        long full = units / PriceTable.UNITS_PER_CENT;
        long within = Math.max(0, rules.allowanceCents() - Math.max(0, soldTodayCents));
        long atFull = Math.min(full, within);
        long over = full - atFull;
        return new SellQuote(full, atFull + Math.multiplyExact(over, rules.overPermille()) / 1000, over);
    }
}
