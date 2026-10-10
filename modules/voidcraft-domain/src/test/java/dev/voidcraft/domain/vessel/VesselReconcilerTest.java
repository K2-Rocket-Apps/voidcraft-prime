package dev.voidcraft.domain.vessel;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.domain.vessel.VesselReconciler.Adopt;
import dev.voidcraft.domain.vessel.VesselReconciler.Bind;
import dev.voidcraft.domain.vessel.VesselReconciler.Build;
import dev.voidcraft.domain.vessel.VesselReconciler.Decision;
import dev.voidcraft.domain.vessel.VesselReconciler.Nothing;
import dev.voidcraft.domain.vessel.VesselReconciler.Undeclared;
import dev.voidcraft.domain.vessel.VesselReconciler.Unresolved;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselLedgerRecord;
import dev.voidcraft.model.content.VesselRecordState;
import dev.voidcraft.model.ship.ShipKey;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VesselReconcilerTest {

    private static final CelestialKey KEY = new CelestialKey("voidcraft", "skiff");
    private static final ShipKey A = new ShipKey(1);
    private static final ShipKey B = new ShipKey(2);
    private static final long SPEC = 0x1234L;

    private static Optional<VesselLedgerRecord> record(VesselRecordState state, long spec) {
        return Optional.of(new VesselLedgerRecord(KEY, 1, state, spec, 5L));
    }

    private static Labelled ships(ShipKey... keys) {
        return new Labelled(List.of(keys), 0);
    }

    private static Decision declared(Optional<VesselLedgerRecord> record, Labelled labelled, boolean settled) {
        return VesselReconciler.decide(OptionalLong.of(SPEC), record, labelled, settled);
    }

    @Test
    @DisplayName("declared with no ledger record: build once the grace is over, whatever the label finds")
    void noRecord() {
        assertEquals(new Build(), declared(Optional.empty(), ships(), true));
        assertEquals(new Nothing(Optional.of(VesselCause.STARTUP_GRACE)), declared(Optional.empty(), ships(), false),
                "the site check cannot see a ship the engine has not loaded yet, so a first build waits as well");
        assertEquals(new Unresolved(VesselCause.LABEL_WITHOUT_RECORD), declared(Optional.empty(), ships(A), true),
                "a ship that carries the label with no record is the vessel, wherever it has been flown: a lost or "
                        + "older ledger must not make a second one");
        assertEquals(new Nothing(Optional.of(VesselCause.LABEL_UNDISCOVERED)),
                declared(Optional.empty(), new Labelled(List.of(), 1), true),
                "a labelled ship Voidcraft has not discovered yet is waited for, and named");
    }

    @Test
    @DisplayName("a labelled ship that is never discovered is LABEL_UNDISCOVERED once the grace is over, not the grace")
    void undiscovered() {
        Optional<VesselLedgerRecord> standing = record(VesselRecordState.STANDING, SPEC);
        assertEquals(new Nothing(Optional.of(VesselCause.STARTUP_GRACE)),
                declared(standing, new Labelled(List.of(), 1), false));
        assertEquals(new Nothing(Optional.of(VesselCause.LABEL_UNDISCOVERED)),
                declared(standing, new Labelled(List.of(), 1), true));
    }

    @Test
    @DisplayName("SPAWNING: no ship builds again, one ship is adopted, several are ambiguous")
    void spawning() {
        Optional<VesselLedgerRecord> spawning = record(VesselRecordState.SPAWNING, SPEC);
        assertEquals(new Build(), declared(spawning, ships(), true));
        assertEquals(new Adopt(A), declared(spawning, ships(A), true));
        assertEquals(new Unresolved(VesselCause.LABEL_AMBIGUOUS), declared(spawning, ships(A, B), true));
    }

    @Test
    @DisplayName("STANDING: one ship is bound, none or several are unresolved and never built")
    void standing() {
        Optional<VesselLedgerRecord> standing = record(VesselRecordState.STANDING, SPEC);
        assertEquals(new Bind(A, false), declared(standing, ships(A), true));
        assertEquals(new Unresolved(VesselCause.NO_SHIP_WITH_LABEL), declared(standing, ships(), true));
        assertEquals(new Unresolved(VesselCause.LABEL_AMBIGUOUS), declared(standing, ships(A, B), true));
    }

    @Test
    @DisplayName("REMOVED is finished whatever the world shows")
    void removed() {
        Optional<VesselLedgerRecord> removed = record(VesselRecordState.REMOVED, SPEC);
        assertEquals(Nothing.done(), declared(removed, ships(), true));
        assertEquals(Nothing.done(), declared(removed, ships(A), true));
    }

    @Test
    @DisplayName("before the grace is over a decision that needs the world waits, and so does one while a labelled "
            + "ship is undiscovered, which is named once the grace is over")
    void grace() {
        Nothing waiting = new Nothing(Optional.of(VesselCause.STARTUP_GRACE));
        Nothing undiscovered = new Nothing(Optional.of(VesselCause.LABEL_UNDISCOVERED));
        for (VesselRecordState state : List.of(VesselRecordState.SPAWNING, VesselRecordState.STANDING)) {
            assertEquals(waiting, declared(record(state, SPEC), ships(), false));
            assertEquals(waiting, declared(record(state, SPEC), ships(A), false));
            assertEquals(undiscovered, declared(record(state, SPEC), new Labelled(List.of(), 1), true));
        }
    }

    @Test
    @DisplayName("an edited place, bow or template flips drifted, and nothing else does")
    void drift() {
        assertEquals(new Bind(A, true), declared(record(VesselRecordState.STANDING, SPEC + 1), ships(A), true));
        assertEquals(new Bind(A, false), declared(record(VesselRecordState.STANDING, SPEC), ships(A), true));
    }

    @Test
    @DisplayName("a record at one revision is nothing to a declaration at another, and its ship stays")
    void otherRevision() {
        // The caller looks up the record for the declared (key, revision): none, so a build.
        assertEquals(new Build(), declared(Optional.empty(), ships(), true));
        // The old revision's record is no longer declared: its ship is left alone.
        assertEquals(new Undeclared(A), VesselReconciler.decide(OptionalLong.empty(),
                record(VesselRecordState.STANDING, SPEC), ships(A), true));
    }

    @Test
    @DisplayName("a declaration that is gone leaves its ship alone and acts on nothing else")
    void undeclared() {
        OptionalLong gone = OptionalLong.empty();
        assertEquals(new Undeclared(A),
                VesselReconciler.decide(gone, record(VesselRecordState.STANDING, SPEC), ships(A), true));
        assertEquals(Nothing.done(),
                VesselReconciler.decide(gone, record(VesselRecordState.STANDING, SPEC), ships(), true));
        assertEquals(Nothing.done(),
                VesselReconciler.decide(gone, record(VesselRecordState.STANDING, SPEC), ships(A, B), true));
        assertEquals(Nothing.done(),
                VesselReconciler.decide(gone, record(VesselRecordState.SPAWNING, SPEC), ships(A), true));
        assertEquals(Nothing.done(),
                VesselReconciler.decide(gone, record(VesselRecordState.REMOVED, SPEC), ships(A), true));
        assertEquals(Nothing.done(), VesselReconciler.decide(gone, Optional.empty(), ships(), true));
    }
}
