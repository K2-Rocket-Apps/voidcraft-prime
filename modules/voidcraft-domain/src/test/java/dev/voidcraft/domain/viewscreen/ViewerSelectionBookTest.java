package dev.voidcraft.domain.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.viewscreen.ViewerRequest;
import dev.voidcraft.model.viewscreen.ViewerSelection;
import dev.voidcraft.model.viewscreen.ViewerView;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0078 D3: one server-held selection per ship, changed only from the server, bounded by ships. */
class ViewerSelectionBookTest {

    private static final ShipKey SHIP = new ShipKey(4);
    private static final ShipKey OTHER = new ShipKey(5);

    @Test
    @DisplayName("each ship has its own selection, and reset forgets it again")
    void selectionsArePerShipAndResetForgets() {
        ViewerSelectionBook book = new ViewerSelectionBook();
        book.request(ViewerOrigin.SERVER, SHIP, ViewerRequest.SHOW_STBD);
        assertEquals(Optional.of(ViewerView.STBD), book.selection(SHIP).view());
        assertEquals(ViewerSelection.DEFAULT, book.selection(OTHER), "another ship's screens are not changed");
        assertEquals(1, book.size());

        book.request(ViewerOrigin.SERVER, SHIP, ViewerRequest.RESET);
        assertTrue(book.explicit(SHIP).isEmpty());
        assertEquals(0, book.size());
    }

    @Test
    @DisplayName("a client origin changes nothing")
    void aClientOriginChangesNothing() {
        ViewerSelectionBook book = new ViewerSelectionBook();
        assertTrue(book.request(ViewerOrigin.CLIENT, SHIP, ViewerRequest.ZOOM_IN).isEmpty());
        assertEquals(0, book.size());
    }

    @Test
    @DisplayName("a saved selection is restored after a restart, but never over one made in this run")
    void restoreNeverOverridesThisRun() {
        ViewerSelectionBook book = new ViewerSelectionBook();
        ViewerSelection saved = new ViewerSelection(Optional.of(ViewerView.UP), true, 2);
        assertTrue(book.restore(ViewerOrigin.SERVER, SHIP, saved));
        assertEquals(saved, book.selection(SHIP));
        assertFalse(book.restore(ViewerOrigin.SERVER, SHIP, ViewerSelection.DEFAULT.apply(ViewerRequest.SHOW_AFT)),
                "a second tile with an older save does not undo the first");

        book.request(ViewerOrigin.SERVER, OTHER, ViewerRequest.SHOW_PORT);
        assertFalse(book.restore(ViewerOrigin.SERVER, OTHER, saved), "an officer's choice outranks a save");
        assertEquals(Optional.of(ViewerView.PORT), book.selection(OTHER).view());
    }

    @Test
    @DisplayName("once an officer has pressed anything this run, even RESET or zooming back out, no save puts it back")
    void aPressOutranksEveryLaterSave() {
        ViewerSelectionBook book = new ViewerSelectionBook();
        ViewerSelection saved = new ViewerSelection(Optional.of(ViewerView.AFT), false, 2);
        book.request(ViewerOrigin.SERVER, SHIP, ViewerRequest.SHOW_AFT);
        book.request(ViewerOrigin.SERVER, SHIP, ViewerRequest.RESET);
        // The screens still hold AFT from the tick before the reset; the next tile tick offers it.
        assertFalse(book.restore(ViewerOrigin.SERVER, SHIP, saved), "RESET is a choice, and it stands");
        assertEquals(ViewerSelection.DEFAULT, book.selection(SHIP));

        book.request(ViewerOrigin.SERVER, OTHER, ViewerRequest.ZOOM_IN);
        book.request(ViewerOrigin.SERVER, OTHER, ViewerRequest.ZOOM_OUT);
        assertTrue(book.explicit(OTHER).isEmpty(), "back on the default, the entry is gone");
        assertFalse(book.restore(ViewerOrigin.SERVER, OTHER, saved), "and the 2x save does not come back");
    }

    @Test
    @DisplayName("a ship is restored once per run: a second restore after the first is refused")
    void restoredOnce() {
        ViewerSelectionBook book = new ViewerSelectionBook();
        assertTrue(book.restore(ViewerOrigin.SERVER, SHIP, new ViewerSelection(Optional.of(ViewerView.UP), false, 1)));
        book.forget(SHIP);
        assertTrue(book.restore(ViewerOrigin.SERVER, SHIP, new ViewerSelection(Optional.of(ViewerView.DOWN), false, 1)),
                "a forgotten ship starts again");
    }

    @Test
    @DisplayName("a retired ship's selection is forgotten, so the book is bounded by the ships alive")
    void aRetiredShipIsForgotten() {
        ViewerSelectionBook book = new ViewerSelectionBook();
        book.request(ViewerOrigin.SERVER, SHIP, ViewerRequest.SHOW_DOWN);
        book.request(ViewerOrigin.SERVER, OTHER, ViewerRequest.SHOW_UP);
        ShipHandle active = new ShipHandle(SHIP, ShipEpoch.INITIAL);
        ShipHandle retired = new ShipHandle(SHIP, ShipEpoch.INITIAL.next());
        book.onLifecycleTransition(new ShipLifecycleTransition(active, retired, ShipLifecycleState.ACTIVE,
                ShipLifecycleState.RETIRED, LifecycleReason.RETENTION_WINDOW_EXPIRED, new TickStamp(9)));
        assertEquals(1, book.size());
        assertTrue(book.explicit(SHIP).isEmpty());
        assertEquals(Optional.of(ViewerView.UP), book.selection(OTHER).view(), "only the retired ship is forgotten");

        ShipHandle quiescing = new ShipHandle(OTHER, ShipEpoch.INITIAL.next());
        book.onLifecycleTransition(new ShipLifecycleTransition(new ShipHandle(OTHER, ShipEpoch.INITIAL), quiescing,
                ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING, LifecycleReason.ABSENT_FROM_LOADED_SET,
                new TickStamp(10)));
        assertEquals(1, book.size(), "a ship that is only unloading keeps its selection for when it returns");
    }
}
