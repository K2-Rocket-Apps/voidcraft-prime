package dev.voidcraft.domain.vessel;

import dev.voidcraft.model.content.VesselLedgerRecord;
import dev.voidcraft.model.content.VesselRecordState;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * ADR-0111 D6's recovery table, as one pure function: what to do about a vessel given what the ledger decided and what
 * the world shows.
 *
 * <p>The ledger says what was decided; the label finds the ship; the rules here never act on absence. A vessel the
 * ledger says stands, and for which no ship is found, is {@link Unresolved} and nothing is built, ever: a renamed ship,
 * a lost save and a destroyed one look alike, and rebuilding any of them would undo what a player did (D7).
 */
public final class VesselReconciler {

    /** What the spawner should do about one vessel. */
    public sealed interface Decision permits Build, Adopt, Bind, Unresolved, Undeclared, Nothing {
    }

    /** Begin a build from the site phase; the intent is made durable first if it is not yet. */
    public record Build() implements Decision {
    }

    /**
     * A ship carrying the label exists from an interrupted build: take it and commit the whole template again, which
     * is idempotent onto a ship nobody has been told about.
     *
     * @param ship the ship
     */
    public record Adopt(ShipKey ship) implements Decision {

        public Adopt {
            Objects.requireNonNull(ship, "ship");
        }
    }

    /**
     * The vessel stands: track it.
     *
     * @param ship the ship carrying the label
     * @param drifted whether the declaration no longer says what the ledger recorded when it was built
     */
    public record Bind(ShipKey ship, boolean drifted) implements Decision {

        public Bind {
            Objects.requireNonNull(ship, "ship");
        }
    }

    /**
     * The ledger says the vessel stands and the world cannot say which ship it is. Nothing is done.
     *
     * @param cause {@link VesselCause#NO_SHIP_WITH_LABEL} or {@link VesselCause#LABEL_AMBIGUOUS}
     */
    public record Unresolved(VesselCause cause) implements Decision {

        public Unresolved {
            Objects.requireNonNull(cause, "cause");
        }
    }

    /**
     * The declaration is gone, or is at another revision, and its ship stands. It stays, untouched.
     *
     * @param ship the ship carrying the label
     */
    public record Undeclared(ShipKey ship) implements Decision {

        public Undeclared {
            Objects.requireNonNull(ship, "ship");
        }
    }

    /**
     * Nothing to do.
     *
     * @param cause why it is waiting, when it is waiting rather than finished
     */
    public record Nothing(Optional<VesselCause> cause) implements Decision {

        public Nothing {
            Objects.requireNonNull(cause, "cause");
        }

        /** @return finished: nothing is waiting on anything */
        public static Nothing done() {
            return new Nothing(Optional.empty());
        }
    }

    private VesselReconciler() {
    }

    /**
     * @param currentSpec what the declaration asks for now ({@code VesselSpec.fingerprint}), or empty when this
     *     {@code (key, revision)} is not declared
     * @param record the ledger's record for this {@code (key, revision)}
     * @param labelled the ships carrying the label of this {@code (key, revision)}
     * @param settled whether the startup grace is over; before it, every decision that depends on the world waits,
     *     a first build included
     * @return what to do
     */
    public static Decision decide(
            OptionalLong currentSpec, Optional<VesselLedgerRecord> record, Labelled labelled, boolean settled) {
        Objects.requireNonNull(currentSpec, "currentSpec");
        Objects.requireNonNull(record, "record");
        Objects.requireNonNull(labelled, "labelled");
        boolean declared = currentSpec.isPresent();
        if (record.isEmpty()) {
            if (!declared) {
                return Nothing.done();
            }
            // No record normally means no ship of this revision exists, but a lost or older ledger looks the same
            // as a new vessel: a ship that carries the label is then the vessel, however far it has been flown,
            // and building another would duplicate it. The site check cannot see a ship the engine has not loaded
            // yet either, so a first build waits out the grace like every other decision about the world.
            if (!settled) {
                return new Nothing(Optional.of(VesselCause.STARTUP_GRACE));
            }
            if (labelled.undiscovered() > 0) {
                return new Nothing(Optional.of(VesselCause.LABEL_UNDISCOVERED));
            }
            return labelled.ships().isEmpty() ? new Build() : new Unresolved(VesselCause.LABEL_WITHOUT_RECORD);
        }
        VesselLedgerRecord held = record.orElseThrow();
        if (held.state() == VesselRecordState.REMOVED) {
            return Nothing.done();
        }
        boolean worldKnown = settled && labelled.undiscovered() == 0;
        if (!declared) {
            if (held.state() == VesselRecordState.STANDING && worldKnown && labelled.ships().size() == 1) {
                return new Undeclared(labelled.ships().get(0));
            }
            return Nothing.done();
        }
        if (!worldKnown) {
            return new Nothing(Optional.of(settled ? VesselCause.LABEL_UNDISCOVERED : VesselCause.STARTUP_GRACE));
        }
        int found = labelled.ships().size();
        if (held.state() == VesselRecordState.SPAWNING) {
            if (found == 0) {
                return new Build();
            }
            return found == 1 ? new Adopt(labelled.ships().get(0)) : new Unresolved(VesselCause.LABEL_AMBIGUOUS);
        }
        if (found == 0) {
            return new Unresolved(VesselCause.NO_SHIP_WITH_LABEL);
        }
        if (found > 1) {
            return new Unresolved(VesselCause.LABEL_AMBIGUOUS);
        }
        return new Bind(labelled.ships().get(0), held.specFingerprint() != currentSpec.getAsLong());
    }
}
