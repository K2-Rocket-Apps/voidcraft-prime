package dev.voidcraft.replication.bridge;

import dev.voidcraft.contract.bridge.BridgeAlertProjection;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.bridge.DamageControlStationProjection;
import dev.voidcraft.contract.bridge.EngineeringStationProjection;
import dev.voidcraft.contract.bridge.HelmImpactProjection;
import dev.voidcraft.contract.bridge.HelmStationProjection;
import dev.voidcraft.contract.bridge.HelmWarningProjection;
import dev.voidcraft.contract.bridge.NavTargetProjection;
import dev.voidcraft.contract.bridge.ScienceStationProjection;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.contract.bridge.TowState;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.station.ControlLeaseProjection;
import dev.voidcraft.contract.station.StationSessionProjection;
import dev.voidcraft.model.helm.KinematicsSample;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.station.StationProjector;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Composes one seat's whole bridge readout from the four projectors that already decide what that
 * seat may see.
 *
 * <p>This class adds no disclosure rule of its own, and that is the point of it existing at all.
 * Issue #110's finding was that {@link BridgeAlertProjector}, {@link HelmStationProjector},
 * {@link EngineeringStationProjector}, and {@link StationProjector} each implemented a role scope
 * that nothing in production ever ran. Every one of them is called here, with the permission flags
 * the server's own table granted the seat, and their answers are carried unmodified. A rule
 * restated here would be a second answer to a question the projectors already answer.
 *
 * <p>The one thing it does decide is the roster bound: {@link BridgeReadoutProjection#MAX_CREW}
 * rows travel and any overflow is counted rather than carried, because the wire's size has to be a
 * property of the contract rather than of how many people sat down.
 */
public final class BridgeReadoutProjector {

    private final BridgeAlertProjector alerts = new BridgeAlertProjector();
    private final HelmStationProjector helm = new HelmStationProjector();
    private final EngineeringStationProjector engineering = new EngineeringStationProjector();
    private final StationProjector stations = new StationProjector();
    private final TacticalStationProjector tactical = new TacticalStationProjector();
    private final ScienceStationProjector science = new ScienceStationProjector();
    private final DamageControlStationProjector damageControl = new DamageControlStationProjector();
    private long damageControlFailures;

    /** @return how many Damage Control projections failed and were sent omitted, for diagnostics */
    public long damageControlFailures() {
        return damageControlFailures;
    }

    /**
     * The navigation target of the seat this observer occupies at this station, with its believed
     * range from the ship's own position.
     *
     * <p>The seat is found as the open session at the observer's station held by the observer's
     * actor, which is exactly the session the Helm's commands were admitted under, so the target
     * shown is the one "Next contact" selected and APPROACH and FOLLOW fly toward.
     */
    static Optional<NavTargetProjection> navTargetOf(
            BridgeReadoutSources sources, ShipKey ship, BridgeReadoutCoordinator.Observer observer) {
        if (sources.navigation().isEmpty()) {
            return Optional.empty();
        }
        Optional<WorldPoint> from = sources.helm().lastSample(ship).map(KinematicsSample::position);
        if (from.isEmpty()) {
            return Optional.empty();
        }
        for (StationSession session : sources.stations().sessionsOf(ship)) {
            if (session.state() == SessionState.OPEN && !session.serverSeat()
                    && session.actor().value() == observer.id()
                    && session.station().equals(observer.station())) {
                return sources.navigation().get().selection(session.key(), ship, session.role(), from.get())
                        .map(selection -> new NavTargetProjection(selection.contact().value(),
                                selection.rangeMetres().isPresent()
                                        ? (int) Math.min(Integer.MAX_VALUE,
                                                Math.round(selection.rangeMetres().getAsDouble()))
                                        : NavTargetProjection.UNRESOLVED));
            }
        }
        return Optional.empty();
    }

    /**
     * Projects one ship's bridge readout for one seated observer.
     *
     * @param sources the committed state to read
     * @param ship the ship
     * @param observer the seat and the domains its role is granted
     * @param tick the projecting tick, for the lease countdown
     * @return the readout, omitted when the observer is not crew of this ship
     */
    public BridgeReadoutProjection project(
            BridgeReadoutSources sources,
            ShipKey ship,
            BridgeReadoutCoordinator.Observer observer,
            TickStamp tick) {
        Objects.requireNonNull(sources, "sources");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(tick, "tick");
        ObserverRelation relation = observer.relation();
        BridgeAlertProjection alertProjection = alerts.project(
                sources.alerts(),
                ship,
                relation,
                observer.powerPermitted(),
                observer.damageControlPermitted(),
                observer.shieldsPermitted());
        if (!alertProjection.available()) {
            // The alert projector's own crew gate is the readout's crew gate. A non-crew observer
            // is refused here rather than receiving a readout with every member blanked, on the
            // rule every projection in this module follows: an omitted projection, never a
            // redacted one.
            return BridgeReadoutProjection.omitted();
        }
        HelmStationProjection helmProjection = helm.project(
                sources.helm(), sources.components(), ship, relation, observer.flightPermitted());
        if (helmProjection.present()) {
            // Issue #283: the seat's own navigation target rides only inside the Helm projection a
            // FLIGHT-holding seat already receives, and only for that seat. Issue #276: so does the
            // hull's tow state, which names no other hull.
            Optional<NavTargetProjection> navTarget = navTargetOf(sources, ship, observer);
            TowState tow = Objects.requireNonNull(sources.tow().apply(ship), "tow");
            if (navTarget.isPresent() || tow != TowState.NONE) {
                helmProjection = helmProjection.with(navTarget, tow);
            }
            // Issue #685: her own hull's last collision, which names only her own face, never the other body.
            Optional<HelmImpactProjection> impact =
                    Objects.requireNonNull(sources.impact().apply(ship), "impact");
            if (impact.isPresent()) {
                helmProjection = helmProjection.withImpact(impact.get());
            }
            Optional<HelmWarningProjection> warning =
                    Objects.requireNonNull(sources.warning().apply(ship), "warning");
            if (warning.isPresent() && warning.get().shown()) {
                helmProjection = helmProjection.withWarning(warning.get());
            }
        }
        EngineeringStationProjection engineeringProjection =
                engineering.project(sources.reactors(), ship, observer.powerPermitted());
        if (engineeringProjection.present()) {
            // Issue #682 (D6): her dampers, beside her reactors, only for a seat already shown them.
            engineeringProjection = engineeringProjection.withDampers(
                    Objects.requireNonNull(sources.dampers().apply(ship), "dampers"));
        }
        TacticalStationProjection tacticalProjection =
                tactical.project(
                        sources.shields(), sources.shieldPower().apply(ship), ship, observer.shieldsPermitted());
        ScienceStationProjection scienceProjection =
                science.project(sources.components(), ship, observer.sensorsPermitted());
        DamageControlStationProjection damageControlProjection;
        try {
            // Damage Control words every position as an offset from the seat's own console. A seat
            // whose console the registry no longer holds has nowhere to measure from, and is shown no
            // positions rather than shipyard cells.
            Optional<BlockCell> console = sources.registry().descriptor(observer.station())
                    .filter(descriptor -> descriptor.ship().equals(ship))
                    .map(StationDescriptor::cell);
            damageControlProjection = console.isEmpty()
                    ? DamageControlStationProjection.omitted()
                    : damageControl.project(
                            sources.hazards(), sources.repairs(), sources.decompression(), sources.breaches(),
                            sources.condition(), ship, console.get(), observer.damageControlPermitted());
        } catch (RuntimeException refused) {
            // ADR-0068: one member that cannot be projected costs the seat that member, never the
            // whole readout — which carries the ship's condition every console shows.
            damageControlFailures++;
            damageControlProjection = DamageControlStationProjection.omitted();
        }
        List<StationSessionProjection> roster =
                stations.projectCrew(sources.stations(), ship, relation, sources.names());
        List<StationSessionProjection> crew = new ArrayList<>();
        int omitted = 0;
        for (StationSessionProjection seat : roster) {
            if (!seat.present()) {
                // A seat the protocol stopped knowing about between the roster call and this one.
                // It is not an overflow and is not a row; it is simply gone.
                continue;
            }
            if (crew.size() < BridgeReadoutProjection.MAX_CREW) {
                crew.add(seat);
            } else {
                omitted++;
            }
        }
        ControlLeaseProjection control = stations.projectControl(
                sources.stations(),
                sources.registry(),
                observer.station(),
                relation,
                sources.names(),
                tick);
        return new BridgeReadoutProjection(
                true, 0L, alertProjection, helmProjection, engineeringProjection,
                List.copyOf(crew), omitted, control,
                tacticalProjection, scienceProjection, damageControlProjection);
    }
}
