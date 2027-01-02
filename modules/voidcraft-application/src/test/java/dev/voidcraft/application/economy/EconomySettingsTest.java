package dev.voidcraft.application.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@code config/voidcraft-economy.properties}: the anchor and the limits, refused whole on any mistake. */
class EconomySettingsTest {

    @Test
    @DisplayName("an empty file is the defaults")
    void emptyIsDefaults() {
        assertEquals(EconomyDesk.Settings.defaults(), EconomyDesk.Settings.parse(Map.of()));
    }

    @Test
    @DisplayName("every key can be set")
    void everyKey() {
        EconomyDesk.Settings s = EconomyDesk.Settings.parse(Map.of("mining_hour_credits", "2500",
                "daily_allowance_hours", "0.5", "over_allowance_permille", "100", "max_listings", "5",
                "listing_hours", "24", "min_listing_price", "0.50", "max_listing_price", "1000000",
                "min_trade_interval_ms", "1000"));
        assertEquals(new EconomyDesk.Settings(2500, 0.5, 100, 5, 24, 50, 1_000_000_00L, 1000), s);
    }

    @Test
    @DisplayName("an unknown key or a bad value refuses the file by name")
    void mistakesAreRefused() {
        IllegalArgumentException unknown = assertThrows(IllegalArgumentException.class,
                () -> EconomyDesk.Settings.parse(Map.of("mining_hour", "10")));
        assertTrue(unknown.getMessage().contains("mining_hour"));
        assertThrows(IllegalArgumentException.class,
                () -> EconomyDesk.Settings.parse(Map.of("mining_hour_credits", "-1")));
        assertThrows(IllegalArgumentException.class,
                () -> EconomyDesk.Settings.parse(Map.of("over_allowance_permille", "1001")));
        assertThrows(IllegalArgumentException.class,
                () -> EconomyDesk.Settings.parse(Map.of("max_listings", "zero")));
    }

    @Test
    @DisplayName("ships are priced in mining hours, so doubling the anchor doubles every ship")
    void shipsFollowTheAnchor() {
        var one = EconomyDesk.open(new MemoryJournal(), NO_PLAYERS, () -> 0L, EconomyDesk.Settings.defaults())
                .shipPrices();
        var two = EconomyDesk.open(new MemoryJournal(), NO_PLAYERS, () -> 0L,
                EconomyDesk.Settings.parse(Map.of("mining_hour_credits", "2000"))).shipPrices();
        assertEquals(5, one.size());
        assertEquals(8 * 1000 * 100L, one.get(0).cents(), "a light ship is a working day of mining");
        for (int i = 0; i < one.size(); i++) {
            assertEquals(one.get(i).cents() * 2, two.get(i).cents());
        }
        assertEquals(0, one.get(4).cents(), "a strategic hull is never sold");
    }

    private static final EconomyDesk.PlayerData NO_PLAYERS = new EconomyDesk.PlayerData() {
        @Override
        public void stamp(java.util.UUID player, long seq) {
        }

        @Override
        public void save(java.util.UUID player) {
        }
    };

    /** A journal that keeps nothing. */
    private static final class MemoryJournal implements dev.voidcraft.domain.economy.EconomyJournal {
        @Override
        public java.util.List<dev.voidcraft.domain.economy.EconomyRecord> load() {
            return java.util.List.of();
        }

        @Override
        public void append(dev.voidcraft.domain.economy.EconomyRecord record) {
        }

        @Override
        public void close() {
        }
    }
}
