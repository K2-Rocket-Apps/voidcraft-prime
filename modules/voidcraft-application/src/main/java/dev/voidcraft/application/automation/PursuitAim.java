package dev.voidcraft.application.automation;

import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.domain.sensor.SubsystemIdentity;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** A pursuit retains the pressing seat's intent after that seat closes. Component identities stay server-side. */
record PursuitAim(ShipKey ship, AimSpec aim, Set<ComponentKey> members) {

    boolean explicitGoal() {
        return aim instanceof AimSpec.Salvo;
    }

    /** Both sides of the handoff use the same ordinary station targeting policy. */
    record Transfer(DiscoveredSubsystems discovered, TargetSolutionService solutions) {
        Optional<PursuitAim> capture(ObserverKnowledge source, TargetDesignation designation, ShipKey target,
                TickStamp now) {
            Optional<ContactRecord> held = source.byToken(designation.contact());
            AimSpec aim = designation.aim();
            if (held.isEmpty() || !held.get().target().equals(target)
                    || !solutions.solve(source.context(), designation, now).resolved()) {
                return Optional.empty();
            }
            Set<ComponentKey> keys = new HashSet<>();
            if (aim instanceof AimSpec.Subsystem part) {
                if (!collect(source, held.get(), part.index(), keys)) {
                    return Optional.empty();
                }
            } else if (aim instanceof AimSpec.Salvo salvo) {
                int mask = salvo.parts();
                if (salvo.networkIndex() != 0) {
                    mask = networks(source, target).stream().filter(network -> network.index() == salvo.networkIndex()
                            && network.version() == salvo.networkVersion()).mapToInt(PowerNetworkReading::members)
                            .findFirst().orElse(0);
                    if (mask == 0) {
                        return Optional.empty();
                    }
                }
                for (int i = 0; i < 16; i++) {
                    if ((mask & (1 << i)) != 0 && !collect(source, held.get(), i, keys)) {
                        return Optional.empty();
                    }
                }
            }
            return Optional.of(new PursuitAim(target, aim, Set.copyOf(keys)));
        }

        private boolean collect(ObserverKnowledge seat, ContactRecord held, int index, Set<ComponentKey> keys) {
            if (!current(seat, held) || !solutions.toldParts(seat.context(), held.token()).contains(index)) {
                return false;
            }
            return discovered.resolve(seat.context().id(), held.target(), index)
                    .map(identity -> keys.add(identity.component())).orElse(false);
        }

        private boolean current(ObserverKnowledge seat, ContactRecord held) {
            return held.tier() == ScanTier.DEEP && !held.spoofed()
                    && discovered.discoveryOf(seat.context().id(), held.target())
                    .filter(scan -> scan.discoveredAt().equals(held.lastObserved())).isPresent();
        }

        private List<PowerNetworkReading> networks(ObserverKnowledge seat, ShipKey target) {
            return discovered.networkReadings(seat.context().id(), target);
        }

        Optional<AimSpec> resolve(PursuitAim order, ObserverKnowledge receiver, ShipKey target, TickStamp now) {
            Optional<ContactRecord> contact = receiver.of(target);
            if (!order.ship().equals(target) || contact.isEmpty()) {
                return Optional.empty();
            }
            ContactRecord held = contact.get();
            if (!(order.aim() instanceof AimSpec.Area || order.aim() instanceof AimSpec.Centre)
                    && !current(receiver, held)) {
                return Optional.empty();
            }
            AimSpec resolved = order.aim();
            if (!order.members().isEmpty()) {
                List<Integer> told = solutions.toldParts(receiver.context(), held.token());
                int mask = 0;
                for (SubsystemIdentity part : discovered.discoveryOf(receiver.context().id(), target)
                        .orElseThrow().subsystems()) {
                    if (part.index() < 16 && told.contains(part.index())
                            && order.members().contains(part.component())) {
                        mask |= 1 << part.index();
                    }
                }
                if (Integer.bitCount(mask) != order.members().size()) {
                    return Optional.empty();
                }
                if (order.aim() instanceof AimSpec.Subsystem) {
                    resolved = new AimSpec.Subsystem(Integer.numberOfTrailingZeros(mask));
                } else if (order.aim() instanceof AimSpec.Salvo salvo) {
                    if (salvo.networkIndex() == 0) {
                        resolved = new AimSpec.Salvo((salvo.argument() & ~0xffff) | mask);
                    } else {
                        int local = mask;
                        Optional<PowerNetworkReading> match = networks(receiver, target).stream()
                                .filter(network -> network.members() == local).findFirst();
                        if (match.isEmpty()) {
                            return Optional.empty();
                        }
                        resolved = AimSpec.Salvo.network(match.get().index(), match.get().version(),
                                salvo.destroy(), salvo.spread());
                    }
                }
            }
            TargetDesignation local = TargetDesignation.of(held.token(), resolved, now);
            return solutions.solve(receiver.context(), local, now).resolved()
                    ? Optional.of(resolved) : Optional.empty();
        }
    }
}
