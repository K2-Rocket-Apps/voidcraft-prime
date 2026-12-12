package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.component.ComponentGrade;

/**
 * USS Endeavour 4: the {@link EndeavourHull Endeavour}, block for block, with every graded system refitted to
 * SUPERCAPITAL (ADR-0174) by {@link EndeavourRefit}: her 175,000 EU Nullstar, 32,000 EU shield emitters, 48,000 EU hull
 * field emitters, 16,384 W cores on a supercapital trunk, 160 MN mains and lift engines, 3,600 m search and 9,600 m
 * survey arrays, and supercapital hull plate. Same 2,388-block hull, bridge, interior and silhouette, so she still
 * crosses to a planet (ADR-0170 Amendment 1). Endeavour 1 to 3 are not touched.
 */
public final class EndeavourFourHull {

    /** Her scenario name, the one the picker and {@code ship spawn endeavour4} build her under. */
    public static final String SHIP_NAME = "Endeavour 4";

    /** Her class. */
    public static final ComponentGrade GRADE = ComponentGrade.SUPERCAPITAL;

    private EndeavourFourHull() {
    }

    /** @return the Endeavour's blueprint refitted supercapital throughout */
    public static Blueprint blueprint() {
        return EndeavourRefit.refit(EndeavourHull.blueprint(), GRADE);
    }
}
