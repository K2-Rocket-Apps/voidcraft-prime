package dev.voidcraft.domain.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Ships are priced in hours of normal mining, by class. */
class ShipPricesTest {

    @Test
    @DisplayName("each class costs more hours than the one below; the top two are build-only")
    void classesClimb() {
        ShipPrices.Offer light = ShipPrices.offer(ComponentGrade.LIGHT);
        ShipPrices.Offer standard = ShipPrices.offer(ComponentGrade.STANDARD);
        ShipPrices.Offer capital = ShipPrices.offer(ComponentGrade.CAPITAL);
        assertTrue(light.hours() < standard.hours() && standard.hours() < capital.hours());
        assertEquals(ShipPrices.SaleState.COMPLETE, light.state());
        assertEquals(ShipPrices.SaleState.COMPLETE, standard.state());
        assertEquals(ShipPrices.SaleState.BARE_HULL, capital.state());
        assertFalse(ShipPrices.offer(ComponentGrade.SUPERCAPITAL).purchasable());
        assertFalse(ShipPrices.offer(ComponentGrade.STRATEGIC).purchasable());
    }

    @Test
    @DisplayName("a price in credits is its hours times the anchor, so it moves with the anchor")
    void pricesFollowTheAnchor() {
        ShipPrices.Offer light = ShipPrices.offer(ComponentGrade.LIGHT);
        assertEquals(Math.round(light.hours() * 100_000), light.priceCents(PriceAnchor.STANDARD));
        assertEquals(2 * light.priceCents(PriceAnchor.STANDARD), light.priceCents(new PriceAnchor(2_000)));
        assertEquals(0, ShipPrices.offer(ComponentGrade.STRATEGIC).priceCents(PriceAnchor.STANDARD));
    }
}
