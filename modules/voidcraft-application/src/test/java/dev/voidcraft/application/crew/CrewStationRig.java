package dev.voidcraft.application.crew;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.repair.RepairActionGateway;
import dev.voidcraft.application.repair.RepairLocationGateway;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.domain.station.AdmittedCommand;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationCommandHandler;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.crew.CrewAction;
import dev.voidcraft.model.crew.CrewAttempt;
import dev.voidcraft.model.crew.CrewTaskId;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * A real station pipeline over the fake ship world: registry, protocol, command bus and gateway composed as the
 * server composes them, two Helms and a Tactical console (exclusive) and an Engineering console (shared) bound on
 * one plate ship, and the real repair
 * gate. Every handler applies, except a throttle of {@link #REFUSED_THROTTLE}, which the handler refuses — a
 * stand-in for a ship system saying no.
 */
final class CrewStationRig {

    static final int REFUSED_THROTTLE = 666;

    final FakeShipWorld world = FakeShipWorld.withOnePlateShip();
    final ShipKey ship;
    final ShipHandle handle;
    final StationRegistry registry = new StationRegistry();
    final StationProtocol protocol;
    final StationCommandBus bus;
    final StationGateway gateway;
    final RepairActionGateway repairs;
    final StationCrewActions actions;
    final StationDescriptor helm;
    final StationDescriptor tactical;
    final StationDescriptor helm2;
    final StationDescriptor engineering;
    final List<AdmittedCommand> applied = new ArrayList<>();
    private long sequence = 1L;

    CrewStationRig() {
        ship = world.directory().activeShips().iterator().next().ship();
        handle = world.handleOf(ship);
        protocol = new StationProtocol(registry, StationPolicy.standard(), StationPermissions.standard(),
                world.proximity());
        protocol.observe(handle);
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        for (StationCommandKind kind : StationCommandKinds.registered()) {
            bus.register(new StationCommandHandler() {
                @Override
                public StationCommandKind kind() {
                    return kind;
                }

                @Override
                public boolean accepts(CommandPayload payload, CommandTarget target) {
                    return true;
                }

                @Override
                public Optional<StationFault> apply(AdmittedCommand command) {
                    if (command.envelope().payload() instanceof CommandPayload.HelmThrottlePayload throttle
                            && throttle.permille() == REFUSED_THROTTLE) {
                        return Optional.of(StationFault.of(StationFaultCode.TARGET_UNAVAILABLE));
                    }
                    applied.add(command);
                    return Optional.empty();
                }
            });
        }
        bus.start();
        gateway = new StationGateway(registry, protocol, bus, world.locator(), world.state());
        RepairInventoryPort nothing = new RepairInventoryPort() {
            @Override
            public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool,
                    RepairMaterial material) {
                return Optional.empty();
            }

            @Override
            public void consume(RepairReservation reservation) {
            }

            @Override
            public void refund(RepairReservation reservation) {
            }
        };
        RepairSystem repairSystem = new RepairSystem(RepairTuning.defaults(), world.blocks(),
                new ComponentRegistry(new ComponentTypeCatalog()),
                (action, task) -> Optional.of(RepairFaultCode.INTERRUPTED), nothing, Optional.empty(),
                Optional.empty(), Optional.empty(), () -> 1L);
        repairs = new RepairActionGateway(repairSystem,
                new RepairLocationGateway(world.locator(), world.proximity(), world.state()));
        actions = new StationCrewActions(gateway, repairs, world.directory());
        helm = bind(new BlockCell(2, 8, 2), StationRoles.HELM, ControlSharing.EXCLUSIVE);
        tactical = bind(new BlockCell(4, 8, 2), StationRoles.TACTICAL, ControlSharing.EXCLUSIVE);
        helm2 = bind(new BlockCell(2, 8, 4), StationRoles.HELM, ControlSharing.EXCLUSIVE);
        engineering = bind(new BlockCell(4, 8, 4), StationRoles.ENGINEERING, ControlSharing.SHARED);
    }

    private StationDescriptor bind(BlockCell cell, dev.voidcraft.model.station.StationRole role,
            ControlSharing sharing) {
        return gateway.bindPlacedStation(PlacedBlock.host(world.frameOf(ship).dimension(), cell),
                role, sharing, now()).station()
                .orElseThrow();
    }

    TickStamp now() {
        return world.tick();
    }

    /** @return this tick's drained acknowledgements, then the next tick */
    List<CommandAcknowledgement> drainAndAdvance() {
        List<CommandAcknowledgement> drained = bus.drain(now());
        world.advanceTick();
        return drained;
    }

    CrewAttempt attempt(ActorKey actor, CrewAction action) {
        return new CrewAttempt(sequence++, actor, ship, new CrewTaskId(1L), 1L, action, now().tick());
    }

    static CrewAction throttle(StationDescriptor station, int permille) {
        return new CrewAction.IssueCommand(station.id(), StationCommandKinds.HELM_SET_THROTTLE, CommandTarget.NONE,
                new CommandPayload.HelmThrottlePayload(permille, false));
    }
}
