package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.component.ComponentGrade;

/**
 * USS Endeavour 5: the most advanced Endeavour, the {@link EndeavourHull Endeavour} block for block with every graded
 * system refitted to STRATEGIC (ADR-0174) by {@link EndeavourRefit}: her 250,000 EU Nullstar, 250,000 EU shield
 * emitters, 200,000 EU hull field emitters, 65,536 W cores on a strategic trunk, 640 MN mains and lift engines,
 * 7,200 m search and 19,200 m survey arrays, strategic hull plate and every support system strategic. Same 2,388-block
 * hull, bridge, interior and silhouette. Her cores run at their coolable line, about 80% of their rating, so her plant
 * is real: nothing she carries draws more than it supplies (see {@code EndeavourFivePowerBudgetTest}).
 */
public final class EndeavourFiveHull {

    /** Her scenario name, the one the picker and {@code ship spawn endeavour5} build her under. */
    public static final String SHIP_NAME = "Endeavour 5";

    /** Her class. */
    public static final ComponentGrade GRADE = ComponentGrade.STRATEGIC;

    private EndeavourFiveHull() {
    }

    /** @return the Endeavour's blueprint refitted strategic throughout */
    public static Blueprint blueprint() {
        return EndeavourRefit.refit(EndeavourHull.blueprint(), GRADE);
    }
}
