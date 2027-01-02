package dev.voidcraft.domain.economy;

/**
 * The server's limits on buying from one player. Each player may sell {@code allowanceCents} worth of each item a
 * day at the full price; past it the server pays {@code overPermille} of the price. An AFK farm still earns, but far
 * less than trading with other players.
 *
 * @param allowanceCents full-price sales allowed per player, per item, per day, in cents
 * @param overPermille what the server pays past the allowance, in permille of the price (0 to 1000)
 */
public record SellRules(long allowanceCents, int overPermille) {

    public SellRules {
        if (allowanceCents < 0 || overPermille < 0 || overPermille > 1000) {
            throw new IllegalArgumentException("a daily allowance is non-negative and its rate 0 to 1000 permille");
        }
    }

    /**
     * @param anchor the mining hour
     * @param allowanceHours full-price hours a player may sell of each item a day
     * @param overPermille the rate past it
     * @return the rules
     */
    public static SellRules of(PriceAnchor anchor, double allowanceHours, int overPermille) {
        return new SellRules(anchor.hoursInCents(allowanceHours), overPermille);
    }
}
