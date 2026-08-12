package dev.voidcraft.model.fault;

import java.io.Serial;

/**
 * A caller broke a Ship API precondition that no running server should ever break.
 *
 * <p>Thrown rather than returned, and the distinction is deliberate. Reading authoritative state
 * from the physics thread, committing a mutation outside phase P8, or handing the bridge a force
 * built out of a NaN are defects in the caller: there is no correct handling, and a
 * {@link ShipResult} would invite one to be written. ADR-0002 takes the same position on outbound
 * frames — a non-finite force or a non-monotonic frame version "is a defect in the game thread, not
 * something to hand a physics backend, and is refused as a specification violation rather than
 * counted as backpressure".
 */
public class ShipApiContractViolation extends IllegalStateException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * @param message what the caller did, in terms a developer reading a stack trace can act on
     */
    public ShipApiContractViolation(String message) {
        super(message);
    }
}
