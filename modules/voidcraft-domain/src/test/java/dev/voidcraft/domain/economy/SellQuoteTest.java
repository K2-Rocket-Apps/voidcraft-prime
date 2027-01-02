package dev.voidcraft.domain.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What the server pays for one stack. */
class SellQuoteTest {

    private static final SellRules RULES = new SellRules(1_000, 200);

    @Test
    @DisplayName("a stack sells for its unit price times its count, rounded down to the cent")
    void aStackSellsAtItsPrice() {
        SellQuote quote = SellQuote.of(500, 64, 1000, 0, RULES);
        assertEquals(320, quote.paidCents());
        assertEquals(320, quote.fullCents());
        assertEquals(1, SellQuote.of(199, 1, 1000, 0, RULES).paidCents(), "199 units is under two cents");
    }

    @Test
    @DisplayName("a worn tool sells for what is left of it")
    void wearLowersThePrice() {
        assertEquals(50, SellQuote.of(10_000, 1, 500, 0, RULES).paidCents());
    }

    @Test
    @DisplayName("past the player's daily allowance for an item, the server pays a fifth")
    void theDailyAllowance() {
        SellQuote quote = SellQuote.of(100, 500, 1000, 900, RULES);
        assertEquals(500, quote.fullCents());
        assertEquals(100 + 80, quote.paidCents());
        assertEquals(400, quote.overAllowanceCents());
        assertEquals(100, SellQuote.of(100, 500, 1000, 2_000, RULES).paidCents());
    }
}
