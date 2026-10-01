package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Every cell the plan reserves for a system, a console or a lift pad, and the one rule that keeps two
 * features from silently sharing a cell (Issue #337).
 *
 * <p>A cell is reserved for one thing. A second reservation of the same cell is allowed only when it is
 * <i>the same reservation</i>: the same kind, label, facing, zone, access cell and group, which is one
 * logical owner asserting one purpose twice. (A lift bank's pads are laid down once for each deck pass that
 * reaches them, and a short hull's passes meet, so the same pad is stated twice.) Anything else on an
 * occupied cell — another kind, another label, another owner, even the same label in another group — is a
 * conflict, and a plan that makes one fails at once with both reservations named, rather than putting a
 * Captain's console in a warp-core shaft and finding out from a test, or not at all.
 *
 * <p>An allowed repeat is kept in the list, as it always was, so the plan's output is unchanged; it is
 * counted so that a test can state exactly how many a hull has.
 */
final class ReservationLedger {

    private final List<CoscoLayout.Reservation> held = new ArrayList<>();
    private final Map<BlockCell, CoscoLayout.Reservation> byCell = new HashMap<>();
    private int repeats;

    /**
     * Reserves a cell.
     *
     * @param reservation what is reserved
     * @throws IllegalStateException when the cell is already reserved for something that is not this
     */
    void add(CoscoLayout.Reservation reservation) {
        CoscoLayout.Reservation first = byCell.putIfAbsent(reservation.cell(), reservation);
        if (first != null) {
            if (!first.equals(reservation)) {
                throw new IllegalStateException("two features claim " + reservation.cell() + ": "
                        + describe(first) + " and " + describe(reservation));
            }
            repeats++;
        }
        held.add(reservation);
    }

    /** @return every reservation in the order it was made, repeats included */
    List<CoscoLayout.Reservation> all() {
        return Collections.unmodifiableList(held);
    }

    /** @return how many reservations repeated one already held, exactly */
    int repeats() {
        return repeats;
    }

    private static String describe(CoscoLayout.Reservation r) {
        return r.kind() + " '" + r.label() + "' (group " + r.group() + ")";
    }
}
