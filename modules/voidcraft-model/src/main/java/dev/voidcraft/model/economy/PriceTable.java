package dev.voidcraft.model.economy;

import java.util.Map;
import java.util.Objects;

/**
 * What the server pays for one of each item, in ten-thousandths of a credit ({@link #SCALE} per credit), so that a
 * cobblestone worth five hundredths of a credit still differs from a granite. Built once per data-pack load; never
 * written by a client.
 */
public final class PriceTable {

    /** Price units per credit. */
    public static final long SCALE = 10_000;

    /** Price units per ledger cent. */
    public static final long UNITS_PER_CENT = SCALE / Credits.CENTS_PER_CREDIT;

    private final Map<String, Long> prices;
    private final Map<String, PriceSource> sources;

    /**
     * @param prices item id to unit price; an excluded item is absent or zero
     * @param sources item id to where its price came from
     */
    public PriceTable(Map<String, Long> prices, Map<String, PriceSource> sources) {
        this.prices = Map.copyOf(Objects.requireNonNull(prices, "prices"));
        this.sources = Map.copyOf(Objects.requireNonNull(sources, "sources"));
    }

    /** @return the price of one, in {@link #SCALE} units; zero when the server does not buy it */
    public long unitPrice(String item) {
        return prices.getOrDefault(item, 0L);
    }

    /** @return where the price came from; {@link PriceSource#EXCLUDED} for anything the server does not buy */
    public PriceSource source(String item) {
        return sources.getOrDefault(item, PriceSource.EXCLUDED);
    }

    /** @return whether the server buys this item */
    public boolean sellable(String item) {
        return unitPrice(item) > 0;
    }

    /** @return every priced item, for the client's tooltips and the operator's report */
    public Map<String, Long> prices() {
        return prices;
    }

    /** @return how many items are priced */
    public int size() {
        return prices.size();
    }
}
