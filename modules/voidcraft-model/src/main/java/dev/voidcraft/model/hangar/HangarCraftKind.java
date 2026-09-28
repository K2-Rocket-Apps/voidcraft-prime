package dev.voidcraft.model.hangar;

import java.util.List;

/** What a hangar bay holds (ADR-0076). */
public enum HangarCraftKind {
    /** A flyable light shuttle: launched, boarded, flown and recovered. */
    SHUTTLE(List.of(HangarAction.LAUNCH, HangarAction.LAUNCH_AND_BOARD, HangarAction.RECOVER)),
    /** An escape pod: launched once, with no engines, and never flown back. */
    ESCAPE_POD(List.of(HangarAction.LAUNCH_POD));

    private final List<HangarAction> actions;

    HangarCraftKind(List<HangarAction> actions) {
        this.actions = actions;
    }

    /** @return the actions a console for this kind of bay offers, in button order */
    public List<HangarAction> actions() {
        return actions;
    }
}
