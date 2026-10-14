package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.contract.seat.SeatPage;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Which console's buttons a chair's page answers with, and which pages a chair works (ADR-0125 D3).
 *
 * <p>A page imitates a console's controls; it grants nothing. Every press it carries is still decided by the station
 * pipeline against the chair's own role. A Conn works every page because its role holds every domain. A Captain's
 * chair works every page too, but its role holds only COMMAND and VIEWSCREEN: a press on another console's page is
 * refused at stage 6 unless the Captain has claimed that console's controls (ADR-0127).
 */
public final class SeatPages {

    /** The pages a console menu carries status words for, in the order they are filled. */
    private static final List<SeatPage> STATUS_PAGES =
            List.of(SeatPage.HELM, SeatPage.TACTICAL, SeatPage.ENGINEERING, SeatPage.SCIENCE, SeatPage.VIEWSCREEN);

    private SeatPages() {
    }

    /**
     * @param page a page
     * @return the console role whose button logic answers it
     */
    public static Optional<StationRole> consoleOf(SeatPage page) {
        Objects.requireNonNull(page, "page");
        return Optional.of(switch (page) {
            case HELM -> StationRoles.HELM;
            case TACTICAL -> StationRoles.TACTICAL;
            case ENGINEERING -> StationRoles.ENGINEERING;
            case SCIENCE -> StationRoles.SCIENCE;
            case OPERATIONS -> StationRoles.OPERATIONS;
            case VIEWSCREEN -> StationRoles.VIEWSCREEN;
        });
    }

    /**
     * @param seat a chair's station role
     * @return the pages that chair works
     */
    public static Set<SeatPage> pagesOf(StationRole seat) {
        Objects.requireNonNull(seat, "seat");
        if (seat.equals(StationRoles.CONN) || seat.equals(StationRoles.CAPTAIN)) {
            return EnumSet.allOf(SeatPage.class);
        }
        return EnumSet.of(SeatPage.VIEWSCREEN);
    }

    /**
     * @param seat a chair's station role
     * @param page a page
     * @return whether the chair works it
     */
    public static boolean works(StationRole seat, SeatPage page) {
        return pagesOf(seat).contains(Objects.requireNonNull(page, "page"));
    }

    /**
     * @param seat a chair's station role
     * @return the pages its occupant is sent status words for
     */
    public static List<SeatPage> statusPagesOf(StationRole seat) {
        Set<SeatPage> worked = pagesOf(seat);
        return STATUS_PAGES.stream().filter(worked::contains).toList();
    }
}
