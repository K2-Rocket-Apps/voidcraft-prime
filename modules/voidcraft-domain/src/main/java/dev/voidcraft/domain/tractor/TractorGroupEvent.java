package dev.voidcraft.domain.tractor;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One committed tractor group event (tractor v2), as the server knows it: the domain form of what the wire
 * sends as a {@code TractorGroupCue}, with the ships named by key. Emitters are named by their cells, which is
 * all a watcher may learn of them.
 *
 * @param kind what happened
 * @param source the ship whose emitters these are
 * @param target the held hull, if any
 * @param groupId the group aboard the source, {@code 1..255}, or {@code 0} outside a group
 * @param tick the committing tick
 * @param lead the emitter it is about, if one
 * @param members every emitter whose beam holds the hull after the event
 * @param called the emitters called in, or that fired together
 * @param mode the group's mode
 * @param strainTwentieths the hardest-working beam's strain, {@code 0..20}
 * @param heat the hottest member's heat
 * @param durationTicks how long a boot or charge takes, else {@code 0}
 * @param reason why it ended, for SNAP, TRIP and RELEASE
 */
public record TractorGroupEvent(
        TractorGroupEventKind kind,
        ShipKey source,
        Optional<ShipKey> target,
        int groupId,
        TickStamp tick,
        Optional<BlockCell> lead,
        List<BlockCell> members,
        List<BlockCell> called,
        TractorMode mode,
        int strainTwentieths,
        int heat,
        int durationTicks,
        Optional<TractorFaultCode> reason) {

    public TractorGroupEvent {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(lead, "lead");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(reason, "reason");
        members = List.copyOf(members);
        called = List.copyOf(called);
        strainTwentieths = Math.max(0, Math.min(TractorEmitterSample.STRAIN_SCALE, strainTwentieths));
        heat = Math.max(0, Math.min(TractorEmitterSample.MAX_HEAT, heat));
        durationTicks = Math.max(0, Math.min(TractorEmitterSample.MAX_PHASE_TICKS, durationTicks));
    }
}
