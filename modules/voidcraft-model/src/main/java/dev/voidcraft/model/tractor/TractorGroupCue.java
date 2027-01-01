package dev.voidcraft.model.tractor;

import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * One tractor group event as a watching client is told it (tractor v2): what the live cinematic and the
 * {@code =} movie cut on.
 *
 * <p><b>No positions ride.</b> Both hulls are named by the Valkyrien Skies ids the client already renders them
 * by, and emitters by their cells in the source's model space, so a camera places every shot from the client's
 * own ships. The beam's far end is in the beam packet.
 *
 * @param kind what happened
 * @param sourceId the Valkyrien Skies id of the ship whose emitters these are
 * @param targetId the Valkyrien Skies id of the held hull; {@code 0} when none (an emitter booting for Arm)
 * @param groupId the group aboard the source, {@code 1..255}; {@code 0} for an emitter outside any group
 * @param serverTick the Voidcraft tick it was committed on
 * @param lead the emitter this event is about (the one that booted, charged, fired, snapped, tripped), if one
 * @param members every emitter whose beam holds the hull after the event, ascending cell order
 * @param called the emitters called in to help, or that fired together in a sync latch
 * @param mode the group's mode; {@link TractorMode#RELEASE} after a release
 * @param strainTwentieths the hardest-working beam's strain, {@code 0..20}
 * @param heat the hottest member's heat, {@code 0..1000}
 * @param durationTicks for BOOT_START and CHARGE_START how long until it is done; {@code 0} otherwise
 * @param reason why it ended, for SNAP, TRIP and RELEASE
 * @param flags what more there is to say: {@link #TARGET_POWERED}
 */
public record TractorGroupCue(
        TractorGroupEventKind kind,
        long sourceId,
        long targetId,
        int groupId,
        long serverTick,
        Optional<BlockCell> lead,
        List<BlockCell> members,
        List<BlockCell> called,
        TractorMode mode,
        int strainTwentieths,
        int heat,
        int durationTicks,
        Optional<TractorFaultCode> reason,
        int flags) {

    /**
     * Flag: the held hull's own power was on when the event was committed (her plant or her batteries feeding a
     * network). Set on RELEASE, so a hull let go with her power on is heard switching her lamps back on.
     */
    public static final int TARGET_POWERED = 1;

    /** Every flag this version knows; any other bit is refused. */
    public static final int KNOWN_FLAGS = TARGET_POWERED;

    /** A cue with no flags. */
    public TractorGroupCue(TractorGroupEventKind kind, long sourceId, long targetId, int groupId, long serverTick,
            Optional<BlockCell> lead, List<BlockCell> members, List<BlockCell> called, TractorMode mode,
            int strainTwentieths, int heat, int durationTicks, Optional<TractorFaultCode> reason) {
        this(kind, sourceId, targetId, groupId, serverTick, lead, members, called, mode, strainTwentieths, heat,
                durationTicks, reason, 0);
    }

    /** @return whether a flag is set */
    public boolean has(int flag) {
        return (flags & flag) != 0;
    }

    /** The most cells one cue lists in each of {@code members} and {@code called}. */
    public static final int MAX_CELLS = 12;

    public TractorGroupCue {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(lead, "lead");
        Objects.requireNonNull(members, "members");
        Objects.requireNonNull(called, "called");
        Objects.requireNonNull(mode, "mode");
        Objects.requireNonNull(reason, "reason");
        if (members.size() > MAX_CELLS || called.size() > MAX_CELLS) {
            throw new IllegalArgumentException("a cue lists at most " + MAX_CELLS + " cells each");
        }
        if (groupId < 0 || groupId > 255) {
            throw new IllegalArgumentException("groupId must be 0..255, got " + groupId);
        }
        if (strainTwentieths < 0 || strainTwentieths > TractorEmitterSample.STRAIN_SCALE) {
            throw new IllegalArgumentException("strain out of range: " + strainTwentieths);
        }
        if (heat < 0 || heat > TractorEmitterSample.MAX_HEAT) {
            throw new IllegalArgumentException("heat out of range: " + heat);
        }
        if (durationTicks < 0 || durationTicks > TractorEmitterSample.MAX_PHASE_TICKS) {
            throw new IllegalArgumentException("duration out of range: " + durationTicks);
        }
        if ((flags & ~KNOWN_FLAGS) != 0) {
            throw new IllegalArgumentException("unknown cue flags: " + flags);
        }
        members = List.copyOf(members);
        called = List.copyOf(called);
    }
}
