package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.ControlLease;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Transient focus for SCAN TARGET (plan 3.9 R3). A loan overrides the effective mode and boresight,
 * never the component extension. Returning an array therefore cannot restore an obsolete Science order.
 * At most one entry per installed survey array and per controlling seat.
 */
public final class SurveyArrayLoans {

    private record Loan(ObserverId owner, ControlLease lease, Supplier<Optional<ContactRecord>> resolve,
            ContactRecord focus) {
        Loan withFocus(ContactRecord record) {
            return focus == record ? this : new Loan(owner, lease, resolve, record);
        }
    }

    private final Map<ComponentKey, Loan> loans = new LinkedHashMap<>();

    /**
     * Reserve a free array. Repeated presses by the same seat keep the original array even if a
     * lower-numbered one has since become available.
     */
    public boolean borrow(ComponentKey array, ObserverId owner, ControlLease lease,
            Supplier<Optional<ContactRecord>> resolve) {
        for (Loan loan : loans.values()) {
            if (loan.owner().equals(owner)) {
                return loan.lease().id() == lease.id() && loan.lease().holder().equals(lease.holder());
            }
        }
        if (loans.containsKey(array)) {
            return false;
        }
        Optional<ContactRecord> contact = resolve.get();
        if (contact.isEmpty()) {
            return false;
        }
        loans.put(array, new Loan(owner, lease, resolve, contact.get()));
        return true;
    }

    /** Return a dish to Science on a successful Science order, including an idempotent one. */
    public void reclaim(ComponentKey array) {
        loans.remove(array);
    }

    /** Return a seat's dish when its designation ends. */
    public void release(ObserverId owner) {
        loans.values().removeIf(loan -> loan.owner().equals(owner));
    }

    /** An old lease's delayed cancellation must not affect a new operator. */
    public void revoke(ControlLease lease) {
        loans.values().removeIf(loan -> loan.lease().id() == lease.id()
                && loan.lease().holder().equals(lease.holder()));
    }

    void forgetShip(ShipKey ship) {
        loans.values().removeIf(loan -> loan.lease().ship().equals(ship));
    }

    /** Recheck even a dish whose ship is outside this tick's round-robin sweep budget. */
    void refresh() {
        var entries = loans.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            Loan loan = entry.getValue();
            Optional<ContactRecord> focus = loan.resolve().get();
            if (focus.isEmpty()) {
                entries.remove();
            } else {
                entry.setValue(loan.withFocus(focus.get()));
            }
        }
    }

    /** The borrowing seat's believed kinematics, never another seat's handle or the true target position. */
    public Optional<ContactRecord> focusOf(ComponentKey array) {
        Loan loan = loans.get(array);
        return loan == null ? Optional.empty() : Optional.of(loan.focus());
    }

    boolean borrowed(ComponentKey array) {
        return loans.containsKey(array);
    }
}
