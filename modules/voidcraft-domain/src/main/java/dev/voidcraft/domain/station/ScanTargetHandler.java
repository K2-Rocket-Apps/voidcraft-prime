package dev.voidcraft.domain.station;

import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.sensor.SensorArrayRuntime;
import dev.voidcraft.domain.sensor.SensorSuiteIndex;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.LeaseEndReason;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;

/** SCAN TARGET borrows one survey dish for a WEAPONS lease. Neither dish nor contact comes from the client. */
@CalledOn(ThreadRole.GAME)
public final class ScanTargetHandler implements StationCommandHandler, StationLeaseListener {

    private final SensorSuiteIndex suites;
    private final SensorArrayRuntime runtime;
    private final KnowledgeLedger knowledge;
    private final ObserverDirectory observers;
    private final TargetDesignationRegistry targets;

    /** Bind the same runtime as the sweep so no saved component mode is overwritten. */
    public ScanTargetHandler(SensorSuiteIndex suites, SensorArrayRuntime runtime, KnowledgeLedger knowledge,
            TargetDesignationRegistry targets) {
        this.suites = suites;
        this.runtime = runtime;
        this.knowledge = knowledge;
        this.observers = ObserverDirectory.ofLedger(knowledge);
        this.targets = targets;
        targets.onRelease(runtime.surveyLoans()::release);
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.SENSOR_SCAN_TARGET;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return target instanceof CommandTarget.None && payload instanceof CommandPayload.SensorModePayload mode
                && mode.mode() == SensorMode.FOCUSED;
    }

    private Optional<ContactRecord> target(ObserverId observer) {
        return targets.of(observer).flatMap(held -> knowledge.resolve(observer, held.contact()))
                .filter(contact -> contact.state().plotted());
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        var session = command.session();
        var seat = observers.observerFor(session);
        if (seat.isEmpty() || target(seat.get().id()).isEmpty()) {
            return Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE, session.ship(), session.station()));
        }
        ObserverId observer = seat.get().id();
        // The suite supplies a stable component-key order. Repeating a press never takes a second array.
        for (var array : suites.surveyArrays(session.ship())) {
            if (runtime.surveyLoans().borrow(array, observer, command.lease(),
                    () -> suites.availableSurvey(session.ship(), array, runtime)
                            ? target(observer) : Optional.empty())) {
                return Optional.empty();
            }
        }
        return Optional.of(StationFault.of(StationFaultCode.COMPONENT_UNAVAILABLE, session.ship(), session.station()));
    }

    @Override
    public void onLeaseEnded(ControlLease lease, LeaseEndReason reason, ShipHandle ship, TickStamp tick) {
        runtime.surveyLoans().revoke(lease);
    }
}
