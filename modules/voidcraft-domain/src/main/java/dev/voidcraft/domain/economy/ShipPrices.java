package dev.voidcraft.domain.economy;

import dev.voidcraft.model.component.ComponentGrade;
import java.util.Objects;

/**
 * What a ship of each class costs at a shipyard, in hours of normal mining ({@link PriceAnchor}), and in what state
 * it is sold (plan open question 3, as proposed in EC2 #958: light and standard complete, capital a bare hull,
 * supercapital and strategic never sold). The shipyard's order flow is SY2 #816; this is only the price list it
 * will read.
 */
public final class ShipPrices {

    /** How a class is sold. */
    public enum SaleState {
        /** Every component fitted and working. */
        COMPLETE,
        /** Structure, armour and basic systems; the graded components are the buyer's to fit. */
        BARE_HULL,
        /** Never sold: built with the player's own materials and trips. */
        BUILD_ONLY
    }

    /**
     * @param grade the class
     * @param hours mining hours it costs; zero when it is never sold
     * @param state how it is sold
     */
    public record Offer(ComponentGrade grade, double hours, SaleState state) {

        public Offer {
            Objects.requireNonNull(grade, "grade");
            Objects.requireNonNull(state, "state");
        }

        /** @return whether a shipyard may sell it */
        public boolean purchasable() {
            return state != SaleState.BUILD_ONLY;
        }

        /**
         * @param anchor the mining hour
         * @return its price in cents, zero when never sold
         */
        public long priceCents(PriceAnchor anchor) {
            return purchasable() ? anchor.hoursInCents(hours) : 0;
        }
    }

    private ShipPrices() {
    }

    /**
     * Light is about a working day of mining, twice the plan's 2.5 to 4 hours to build a first ship by hand, since
     * buying saves the crafting. Standard sits inside the plan's 25 to 50 hours, and a capital bare hull past its
     * 100 hours because the buyer still fits her components.
     *
     * @param grade the class
     * @return its offer
     */
    public static Offer offer(ComponentGrade grade) {
        return switch (grade) {
            case LIGHT -> new Offer(grade, 8, SaleState.COMPLETE);
            case STANDARD -> new Offer(grade, 40, SaleState.COMPLETE);
            case CAPITAL -> new Offer(grade, 150, SaleState.BARE_HULL);
            case SUPERCAPITAL, STRATEGIC -> new Offer(grade, 0, SaleState.BUILD_ONLY);
        };
    }
}
