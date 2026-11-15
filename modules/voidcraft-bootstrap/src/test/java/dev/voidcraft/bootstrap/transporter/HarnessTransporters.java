package dev.voidcraft.bootstrap.transporter;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.transporter.TransportJournalPort;
import dev.voidcraft.domain.transporter.TransportOperations;
import dev.voidcraft.domain.transporter.TransportPassengerPort;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.transporter.TransportJournalEntry;
import dev.voidcraft.model.transporter.TransportOperationId;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Transport operations for an in-process rig with no players (ADR-0152): powered and steppable as production's are,
 * with a passenger port that names nobody, an actor port that refuses, and an in-memory journal that is durable at
 * once. Nothing is ever moved through it.
 */
public final class HarnessTransporters {

    private HarnessTransporters() {
    }

    /**
     * The transport window command over a rig's own shields (ADR-0156).
     *
     * @param shields the rig's shield power system
     * @param raiseGate its stealth field's hold on a raise
     * @param directory its live ships
     * @return the handler
     */
    public static dev.voidcraft.domain.station.TransportWindowHandler windowHandler(
            dev.voidcraft.domain.shield.ShieldPowerSystem shields,
            dev.voidcraft.domain.shield.ShieldRaiseGate raiseGate,
            dev.voidcraft.domain.ship.ShipDirectory directory) {
        return new dev.voidcraft.domain.station.TransportWindowHandler(new dev.voidcraft.domain.transporter
                .TransportWindows(shields, raiseGate, directory,
                        new dev.voidcraft.domain.transporter.TransportWindowLedger()));
    }

    /**
     * The window request, answer, policy and Engineering transporter commands over a rig's own operations (plan
     * section 12.3, D-07, 13.5): every ship of a rig is friendly, and no match is LIVE.
     *
     * @param operations the rig's transport operations
     * @param shields its shields
     * @param raiseGate the stealth hold on a raise
     * @param directory its live ships
     * @return the handlers
     */
    public static List<dev.voidcraft.domain.station.StationCommandHandler> windowRequestHandlers(
            TransportOperations operations, dev.voidcraft.domain.shield.ShieldPowerSystem shields,
            dev.voidcraft.domain.shield.ShieldRaiseGate raiseGate, dev.voidcraft.domain.ship.ShipDirectory directory) {
        dev.voidcraft.domain.transporter.TransportWindows windows = new dev.voidcraft.domain.transporter
                .TransportWindows(shields, raiseGate, directory, new dev.voidcraft.domain.transporter
                        .TransportWindowLedger());
        return dev.voidcraft.domain.station.TransportWindowRequestHandler.all(
                new dev.voidcraft.domain.transporter.TransportWindowRequests(operations,
                        dev.voidcraft.domain.transporter.TransportWindowRequests.WindowOpener.of(windows), directory,
                        dev.voidcraft.domain.transporter.TransportAffiliation.EVERYONE, () -> false), operations);
    }

    /**
     * The scan and pattern-lock commands over a rig's own operations (ADR-0155): a rig holds no deep contact and
     * nobody aboard, so every scan is refused as it would be live without one.
     *
     * @param operations the rig's transport operations
     * @param directory its live ships
     * @param state their frames
     * @param blocks their blocks
     * @return the handlers
     */
    public static List<dev.voidcraft.domain.station.StationCommandHandler> sensingHandlers(
            TransportOperations operations, dev.voidcraft.domain.ship.ShipDirectory directory,
            dev.voidcraft.domain.ship.ShipStatePort state, dev.voidcraft.domain.ship.ShipBlockPort blocks) {
        dev.voidcraft.domain.transporter.TransportSiteCatalog sites =
                new dev.voidcraft.domain.transporter.TransportSiteCatalog(ship -> Optional.empty(), blocks, directory,
                        ship -> List.of());
        dev.voidcraft.domain.transporter.PersonnelSensing sensing =
                new dev.voidcraft.domain.transporter.PersonnelSensing(operations.installations(), directory, state,
                        Optional.empty(), new dev.voidcraft.domain.transporter.InteriorDisclosure(
                                (player, ship) -> false, (a, b) -> true), ship -> Optional.empty(), sites,
                        new dev.voidcraft.domain.transporter.PersonnelSensing.Ports() {
                            @Override
                            public dev.voidcraft.model.sensor.ScanTier deepest(
                                    dev.voidcraft.model.ship.ShipKey observer,
                                    dev.voidcraft.model.ship.ShipKey target) {
                                return dev.voidcraft.model.sensor.ScanTier.NONE;
                            }

                            @Override
                            public dev.voidcraft.model.ewar.InterferenceBand jamming(
                                    dev.voidcraft.model.ship.ShipKey observer) {
                                return dev.voidcraft.model.ewar.InterferenceBand.NONE;
                            }

                            @Override
                            public List<dev.voidcraft.domain.transporter.PersonnelSensing.Person> aboard(
                                    dev.voidcraft.model.ship.ShipKey ship) {
                                return List.of();
                            }

                            @Override
                            public boolean polarizedAt(dev.voidcraft.model.ship.ShipKey ship, BlockCell cell) {
                                return false;
                            }

                            @Override
                            public boolean scrambled(UUID person) {
                                return false;
                            }

                            @Override
                            public boolean identifiable(dev.voidcraft.model.ship.ShipKey observer, UUID person) {
                                return false;
                            }

                            @Override
                            public Optional<String> nameOf(UUID person) {
                                return Optional.empty();
                            }
                        });
        return dev.voidcraft.domain.station.PersonnelSensingHandler.all(sensing);
    }

    /**
     * Involuntary transport's three commands over a rig's own operations (ADR-0156 D5): the rig's rules leave it off,
     * so the transport is refused as it would be live by default; the Captain's authorization and RELEASE apply.
     *
     * @param operations the rig's transport operations
     * @param blocks its ships' blocks
     * @return the handlers
     */
    public static List<dev.voidcraft.domain.station.StationCommandHandler> involuntaryHandlers(
            TransportOperations operations, dev.voidcraft.domain.ship.ShipBlockPort blocks) {
        return dev.voidcraft.domain.station.InvoluntaryTransportHandler.all(operations,
                new dev.voidcraft.domain.transporter.CaptainAuthorizations(),
                new dev.voidcraft.domain.transporter.BrigFields(operations.installations(), blocks));
    }

    /**
     * The crew recall and revoke commands over a rig's own operations (ADR-0152 Amendment 8): nobody is paired in a
     * rig.
     *
     * @param operations the rig's transport operations
     * @param directory its live ships
     * @return the handler
     */
    public static List<dev.voidcraft.domain.station.StationCommandHandler> recallHandlers(
            TransportOperations operations,
            dev.voidcraft.domain.ship.ShipDirectory directory) {
        return dev.voidcraft.domain.station.TransportRecallHandler.all(
                new dev.voidcraft.domain.transporter.TransportRecallService(
                        new dev.voidcraft.domain.transporter.CommunicatorRegistry(),
                        new dev.voidcraft.domain.transporter.CommunicatorSeal(
                                new byte[dev.voidcraft.domain.transporter.CommunicatorSeal.SECRET_BYTES]),
                        operations, directory, new TransportPassengerPort() {
                            @Override
                            public List<Passenger> standingOn(ShipHandle ship, BlockCell pad) {
                                return List.of();
                            }

                            @Override
                            public Optional<Passenger> find(UUID actor, ShipHandle ship) {
                                return Optional.empty();
                            }
                        }, prompt -> {
                        }));
    }

    /**
     * @param registry the component registry
     * @param allocation the power allocator
     * @param state ship frames
     * @param blocks ship blocks
     * @return the operations
     */
    public static TransportOperations of(ComponentRegistry registry, PowerAllocationSystem allocation,
            ShipStatePort state, ShipBlockPort blocks) {
        return of(registry, allocation, state, blocks, Optional.empty());
    }

    /**
     * As {@link #of(ComponentRegistry, PowerAllocationSystem, ShipStatePort, ShipBlockPort)}, with the rig's live
     * ships, as production's operations have them, so another ship may be chosen as a destination (Amendment 24).
     *
     * @param registry the rig's components
     * @param allocation its power allocation
     * @param state its ships' frames
     * @param blocks its ships' blocks
     * @param directory its live ships, empty for a rig that never targets another ship
     * @return the operations
     */
    public static TransportOperations of(ComponentRegistry registry, PowerAllocationSystem allocation,
            ShipStatePort state, ShipBlockPort blocks, Optional<dev.voidcraft.domain.ship.ShipDirectory> directory) {
        Set<TransportOperationId> durable = new HashSet<>();
        return new TransportOperations(
                new TransporterSystem(registry, TransporterSystem.PowerPort.ofAllocation(allocation)),
                new TransportOperations.Ports(state, blocks, directory, new TransportPassengerPort() {
                    @Override
                    public List<Passenger> standingOn(ShipHandle ship, BlockCell pad) {
                        return List.of();
                    }

                    @Override
                    public Optional<Passenger> find(UUID actor, ShipHandle ship) {
                        return Optional.empty();
                    }
                }, move -> {
                    throw new IllegalStateException("this rig has no players to move");
                }, new TransportJournalPort() {
                    @Override
                    public void append(TransportJournalEntry entry) {
                        if (entry instanceof TransportJournalEntry.Intent intent) {
                            durable.add(intent.operation());
                        }
                    }

                    @Override
                    public boolean durable(TransportOperationId operation) {
                        return durable.contains(operation);
                    }

                    @Override
                    public long serverEpoch() {
                        return 1;
                    }
                }, Optional.empty(), dev.voidcraft.domain.transporter.TransportAffiliation.EVERYONE));
    }
}
