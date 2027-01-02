package dev.voidcraft.domain.economy;

import dev.voidcraft.model.economy.PriceTable;

/**
 * The one number every price follows: what one hour of normal mining earns when sold to the server, in whole
 * credits. Raw goods are priced as a fraction of that hour, crafted goods from their raw goods, and ships in hours.
 *
 * @param miningHourCredits credits for one hour of normal mining, at least 1
 */
public record PriceAnchor(long miningHourCredits) {

    /** The default anchor: an hour of normal mining sells for 1,000 credits. */
    public static final PriceAnchor STANDARD = new PriceAnchor(1_000);

    public PriceAnchor {
        if (miningHourCredits < 1 || miningHourCredits > 1_000_000_000L) {
            throw new IllegalArgumentException("a mining hour is worth 1 to 1,000,000,000 credits: "
                    + miningHourCredits);
        }
    }

    /** @return one hour in price-table units */
    public long hourUnits() {
        return miningHourCredits * PriceTable.SCALE;
    }

    /** @return one hour in ledger cents */
    public long hourCents() {
        return miningHourCredits * dev.voidcraft.model.economy.Credits.CENTS_PER_CREDIT;
    }

    /**
     * @param hours how many hours of normal mining
     * @return that many hours in ledger cents
     */
    public long hoursInCents(double hours) {
        return Math.round(hours * hourCents());
    }
}
