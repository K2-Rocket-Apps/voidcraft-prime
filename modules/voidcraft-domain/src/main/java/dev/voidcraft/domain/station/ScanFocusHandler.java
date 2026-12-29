package dev.voidcraft.domain.station;

import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.sensor.SensorSweep;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.LeaseEndReason;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;

/**
 * Science's standing analysis preference (plan 4.2). Reuse the opaque token and area carried by a target
 * selection. The centre choice restores automatic selection. This never designates a weapon target.
 */
@CalledOn(ThreadRole.GAME)
public final class ScanFocusHandler implements StationCommandHandler, StationLeaseListener {

    private final KnowledgeLedger knowledge;
    private final ObserverDirectory observers;
    private final SensorSweep sweep;

    /** Resolve the issuing seat and its contact in the very ledger the sweep maintains. */
    public ScanFocusHandler(KnowledgeLedger knowledge, SensorSweep sweep) {
        this.knowledge = knowledge;
        this.observers = ObserverDirectory.ofLedger(knowledge);
        this.sweep = sweep;
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.SENSOR_SET_SCAN_FOCUS;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return target instanceof CommandTarget.None && payload instanceof CommandPayload.TargetSelectionPayload select
                && (select.aim() instanceof AimSpec.Area || select.aim() instanceof AimSpec.Centre);
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        var session = command.session();
        var selection = (CommandPayload.TargetSelectionPayload) command.envelope().payload();
        Optional<HullArea> area = selection.aim() instanceof AimSpec.Area chosen
                ? Optional.of(chosen.area()) : Optional.empty();
        boolean applied = observers.observerFor(session).filter(observer ->
                knowledge.resolve(observer.id(), new ContactToken(selection.contactToken()))
                        .filter(contact -> contact.state().plotted())
                        .filter(contact -> sweep.setScanFocus(observer.id(), contact.target(), area))
                        .isPresent()).isPresent();
        return applied ? Optional.empty()
                : Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE, session.ship(), session.station()));
    }

    @Override
    public void onLeaseEnded(ControlLease lease, LeaseEndReason reason, ShipHandle ship, TickStamp tick) {
        sweep.releaseScanFocus(new ObserverId(lease.holder().session()), lease.ship());
    }
}
