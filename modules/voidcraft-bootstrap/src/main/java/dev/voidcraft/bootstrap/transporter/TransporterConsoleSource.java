package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.adapter.fabric.transporter.TransporterConsoles;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransportPassengerPort;
import dev.voidcraft.domain.transporter.TransporterInstallations;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.transporter.TransporterConsoleView;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The server's side of a Transporter Operations console (ADR-0152 Amendment 3). A console operates the installation
 * whose core is nearest to it within that core's binding radius (ties to the lower key), as a pad binds; one with no
 * core in reach shows {@link TransporterConsoleView#UNBOUND} and its keys do nothing.
 */
public final class TransporterConsoleSource implements TransporterConsoles.Source {

    private final ShipDirectory directory;
    private final TransportOperations operations;
    private final TransportPassengerPort passengers;

    /**
     * @param directory the live ships
     * @param operations the transport operations
     * @param passengers where the server holds each player
     */
    public TransporterConsoleSource(ShipDirectory directory, TransportOperations operations,
            TransportPassengerPort passengers) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.operations = Objects.requireNonNull(operations, "operations");
        this.passengers = Objects.requireNonNull(passengers, "passengers");
    }

    @Override
    public TransporterConsoleView view(ShipKey ship, BlockCell console, long tick) {
        Optional<TransporterSystem.InstallationView> bound = boundTo(ship, console);
        ShipResult<ShipHandle> handle = directory.resolve(ship);
        if (bound.isEmpty() || !handle.isAvailable()) {
            return TransporterConsoleView.UNBOUND;
        }
        TransporterSystem.InstallationView installation = bound.orElseThrow();
        TransporterInstallations.Installation parts = installation.installation();
        ComponentKey core = parts.core().key();
        TransportOperations.OperationView operation = operations.viewOf(ship, core, tick).orElseThrow();
        List<ComponentRecord> pads = sortedPads(parts);
        List<TransporterConsoleView.Pad> listed = new ArrayList<>();
        int source = -1;
        int destination = -1;
        for (ComponentRecord pad : pads.subList(0, Math.min(pads.size(), TransporterConsoleView.MAX_PADS))) {
            BlockCell cell = pad.placement().cell();
            listed.add(new TransporterConsoleView.Pad(pad.key().value(), cell.x(), cell.y(), cell.z(),
                    TransporterInstallations.inService(pad),
                    passengers.standingOn(handle.orElseThrow(), cell).size(),
                    parts.emitterOver().containsKey(pad.key())));
            if (operation.sourcePad().filter(pad.key()::equals).isPresent()) {
                source = listed.size() - 1;
            }
            if (operation.destinationPad().filter(pad.key()::equals).isPresent()) {
                destination = listed.size() - 1;
            }
        }
        int capacitor = operation.requiredEnergy() <= 0 ? 0
                : (int) Math.min(1000L, 1000L * operation.capacitor() / operation.requiredEnergy());
        int heat = (int) Math.min(1000L, 1000L * installation.heat() / parts.tuning().heatCapacity());
        return new TransporterConsoleView(true, core.value(), parts.core().grade(),
                installation.state() == TransporterSystem.InstallationState.IDLE, operation.standby(),
                operation.stage(), operation.sequenceTick(), capacitor, heat, installation.alarm(),
                (int) Math.min(Integer.MAX_VALUE, operation.cooldownTicks()),
                (int) Math.min(Integer.MAX_VALUE, operation.selfCountdownTicks()),
                (int) Math.round(1000 * operation.lockQuality()), source, destination, listed, operation.lastFault(),
                operation.transports());
    }

    @Override
    public Optional<TransporterConsoles.Press> press(ShipKey ship, BlockCell console, int button) {
        Optional<TransporterSystem.InstallationView> bound = boundTo(ship, console);
        if (bound.isEmpty()) {
            return Optional.empty();
        }
        TransporterInstallations.Installation parts = bound.orElseThrow().installation();
        long core = parts.core().key().value();
        TransportOperations.OperationView operation = operations.viewOf(ship, parts.core().key(), 0).orElseThrow();
        return switch (button) {
            case TransporterConsoles.BUTTON_SOURCE_NEXT, TransporterConsoles.BUTTON_DESTINATION_NEXT ->
                    choose(parts, operation, button == TransporterConsoles.BUTTON_SOURCE_NEXT);
            case TransporterConsoles.BUTTON_LOCK -> Optional.of(new TransporterConsoles.Press(
                    StationCommandKinds.TRANSPORTER_LOCK, new CommandPayload.TransporterCorePayload(core)));
            case TransporterConsoles.BUTTON_ENERGIZE -> Optional.of(new TransporterConsoles.Press(
                    StationCommandKinds.TRANSPORTER_ENERGIZE, new CommandPayload.TransporterEnergizePayload(core, 0)));
            case TransporterConsoles.BUTTON_ENERGIZE_SELF -> Optional.of(new TransporterConsoles.Press(
                    StationCommandKinds.TRANSPORTER_ENERGIZE, new CommandPayload.TransporterEnergizePayload(core,
                            TransportOperations.DEFAULT_SELF_DELAY_TICKS)));
            case TransporterConsoles.BUTTON_ABORT -> Optional.of(new TransporterConsoles.Press(
                    StationCommandKinds.TRANSPORTER_ABORT, new CommandPayload.TransporterCorePayload(core)));
            case TransporterConsoles.BUTTON_STANDBY -> Optional.of(new TransporterConsoles.Press(
                    StationCommandKinds.TRANSPORTER_SET_STANDBY,
                    new CommandPayload.TransporterStandbyPayload(core, !operation.standby())));
            default -> Optional.empty();
        };
    }

    /**
     * The installation a console at a cell operates.
     *
     * @param ship the ship
     * @param console the console's cell
     * @return the nearest core's installation within that core's binding radius
     */
    public Optional<TransporterSystem.InstallationView> boundTo(ShipKey ship, BlockCell console) {
        Objects.requireNonNull(console, "console");
        TransporterSystem.InstallationView best = null;
        int bestDistance = Integer.MAX_VALUE;
        for (TransporterSystem.InstallationView view : operations.installations().installationsOf(ship)) {
            BlockCell core = view.installation().core().placement().cell();
            int distance = Math.max(Math.abs(core.x() - console.x()),
                    Math.max(Math.abs(core.y() - console.y()), Math.abs(core.z() - console.z())));
            if (distance <= view.installation().tuning().bindingRadius() && distance < bestDistance) {
                best = view;
                bestDistance = distance;
            }
        }
        return Optional.ofNullable(best);
    }

    /** The next in-service pad for one end of the transport, never the other end's. */
    private static Optional<TransporterConsoles.Press> choose(TransporterInstallations.Installation parts,
            TransportOperations.OperationView operation, boolean sourceEnd) {
        List<ComponentRecord> usable = sortedPads(parts).stream().filter(TransporterInstallations::inService)
                .toList();
        if (usable.size() < 2) {
            return Optional.empty();
        }
        ComponentKey source = operation.sourcePad().orElse(usable.get(0).key());
        ComponentKey destination = operation.destinationPad().orElse(usable.get(1).key());
        if (operation.sourcePad().isPresent() || !sourceEnd) {
            ComponentKey moving = sourceEnd ? source : destination;
            ComponentKey other = sourceEnd ? destination : source;
            int index = indexOf(usable, moving);
            for (int step = 1; step <= usable.size(); step++) {
                ComponentKey candidate = usable.get(Math.floorMod(index + step, usable.size())).key();
                if (!candidate.equals(other)) {
                    moving = candidate;
                    break;
                }
            }
            if (sourceEnd) {
                source = moving;
            } else {
                destination = moving;
            }
        }
        return Optional.of(new TransporterConsoles.Press(StationCommandKinds.TRANSPORTER_SELECT_TARGET,
                new CommandPayload.TransporterTargetPayload(parts.core().key().value(), source.value(),
                        destination.value())));
    }

    private static int indexOf(List<ComponentRecord> pads, ComponentKey key) {
        for (int i = 0; i < pads.size(); i++) {
            if (pads.get(i).key().equals(key)) {
                return i;
            }
        }
        return -1;
    }

    private static List<ComponentRecord> sortedPads(TransporterInstallations.Installation parts) {
        List<ComponentRecord> pads = new ArrayList<>(parts.pads());
        pads.sort(Comparator.comparingLong(pad -> pad.key().value()));
        return pads;
    }
}
