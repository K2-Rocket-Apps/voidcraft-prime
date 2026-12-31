package dev.voidcraft.bootstrap.bridge;

import dev.voidcraft.adapter.fabric.bridge.TacticalFleetChannel;
import dev.voidcraft.adapter.fabric.bridge.TacticalFleetLinks.Seat;
import dev.voidcraft.domain.iff.IffAssessor;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverKnowledge;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.ewar.DecoyIdentity;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Supplier;

/** Translate an order between two existing plots. This never adds a contact to either plot. */
public record TacticalFleetAccess(KnowledgeLedger ledger, IffAssessor iff, MatchSideRegistry sides,
        BridgeStatusSourceImpl status, Supplier<TickStamp> now, BiPredicate<ShipKey, UUID> owner,
        java.util.function.Function<ShipKey, String> vesselName)
        implements TacticalFleetChannel.Authority {
    @Override
    public String aboard(ShipKey ship) {
        return vesselName.apply(ship);
    }

    private Optional<ObserverKnowledge> plot(Seat seat) {
        return ledger.knowledgeOf(new ObserverId(seat.session().session()))
                .filter(held -> held.context().ship().equals(seat.ship()));
    }

    @Override
    public boolean commands(Seat seat, UUID player) {
        var actor = ActorKeys.fromUuid(player);
        return plot(seat).filter(held -> held.context().actor().equals(actor)).isPresent()
                && (sides.owns(seat.ship()) ? sides.admits(seat.ship(), actor) : owner.test(seat.ship(), player));
    }

    @Override
    public boolean friendly(Seat first, Seat second) {
        return iff.assess(first.ship(), second.ship()) == IffRelation.FRIENDLY
                && iff.assess(second.ship(), first.ship()) == IffRelation.FRIENDLY;
    }

    private boolean visible(ContactRecord record) {
        return record.state().plotted() && record.state() != ContactState.STALE && record.tier() != ScanTier.NONE
                && record.ageTicks(now.get()) <= 40 && !record.spoofed() && !DecoyIdentity.isDecoy(record.target())
                && record.provenance() == Provenance.OWN_SENSORS;
    }

    @Override
    public long token(Seat seat, ShipKey contact) {
        return plot(seat).flatMap(held -> held.of(contact)).filter(this::visible)
                .map(record -> record.token().value()).orElse(0L);
    }

    @Override
    public Optional<ShipKey> hostile(Seat seat, long token) {
        if (token <= 0) {
            return Optional.empty();
        }
        return plot(seat).flatMap(held -> held.byToken(new ContactToken(token))).filter(this::visible)
                .map(ContactRecord::target).filter(ship -> iff.assess(ship, seat.ship()) == IffRelation.HOSTILE);
    }

    @Override
    public Optional<ShipKey> designated(Seat seat) {
        return status.designatedTarget(seat.session(), seat.ship(), StationRoles.TACTICAL)
                .filter(ship -> token(seat, ship) > 0 && iff.assess(ship, seat.ship()) == IffRelation.HOSTILE);
    }
}
