package dev.voidcraft.client.tractor;

import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupCue;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.LongPredicate;

/**
 * Which tractor one-shots a player hears, decided only from what the server said (tractor v2, join item A).
 *
 * <p>Each sound has one source, so nothing is heard twice: the emitter's own state says BOOT, CHARGE (or the quick
 * charge), FIRE, LATCH ({@link #REACH_TICKS} after the fire, as the beam lands), TRIP, POWER_DOWN and CLOSE; the
 * group's events say STRAIN, SNAP and RELEASE. A group is heard once: emitters of one group (or of no group) of one
 * ship that say the same thing within {@link #ONCE_TICKS} are one sound, so a sync latch of three beams is one FIRE and
 * one LATCH.
 *
 * <p><b>No old news.</b> A change is heard only when it is fresh: a timed phase no more than {@link #FRESH_TICKS} in,
 * an untimed one only when the client knew the emitter before. An emitter first seen while it holds, charges half way
 * or is tripped is silent. A ship hidden from the player (ADR-0148) is silent.
 *
 * <p>Pure, single-threaded: the client thread owns an instance; the platform places and plays what it returns.
 */
public final class TractorSoundCues {

    /** How long after the beam fires it lands, ticks: the film's 0.42 s. */
    public static final int REACH_TICKS = 8;

    /** How far into a timed phase a change still counts as news, ticks. */
    public static final int FRESH_TICKS = 2;

    /** How close together one group's same sound is one sound, ticks. */
    public static final int ONCE_TICKS = 2;

    /** Where a sound is heard. */
    public enum Where {
        /** at the emitter */
        EMITTER,
        /** at the held hull, where the beam holds her */
        HULL,
        /** at the point of the beam nearest the listener */
        BEAM
    }

    /**
     * One sound to play.
     *
     * @param cue what
     * @param where where
     * @param sourceId the ship whose emitter it is
     * @param targetId the held ship, {@code 0} when the emitter's state does not name her (the platform finds her
     *     from the emitter's beam)
     * @param emitter the emitter it is about
     * @param ticks for a charge, how long it has left, so that its sound ends as the beam fires; {@code 0} otherwise
     */
    public record Sound(CombatCue cue, Where where, long sourceId, long targetId, BlockCell emitter, int ticks) {

        public Sound {
            Objects.requireNonNull(cue, "cue");
            Objects.requireNonNull(where, "where");
            Objects.requireNonNull(emitter, "emitter");
        }
    }

    private record Once(long sourceId, int groupId, CombatCue cue) {
    }

    private record Landing(long sourceId, BlockCell emitter, long dueTick) {
    }

    private final Map<Once, Long> heard = new HashMap<>();
    private final List<Landing> landings = new ArrayList<>();

    /**
     * One emitter packet of a ship.
     *
     * @param sourceId the ship
     * @param before what the client knew of her emitters before it, by cell (empty when nothing)
     * @param now what the packet says
     * @param hidden whether the ship is hidden from this player
     * @param tick the client's tractor clock
     * @return what to play
     */
    public List<Sound> emitters(long sourceId, Map<BlockCell, TractorEmitterSample> before,
            List<TractorEmitterSample> now, boolean hidden, long tick) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(now, "now");
        forget(tick);
        if (hidden) {
            return List.of();
        }
        List<Sound> sounds = new ArrayList<>();
        for (TractorEmitterSample sample : now) {
            TractorEmitterSample was = before.get(sample.cell());
            TractorEmitterPhase phase = sample.phase();
            if (was != null && was.phase() == phase) {
                continue;
            }
            boolean fresh = phase.timed() ? sample.elapsedTicks() <= FRESH_TICKS : was != null;
            if (!fresh) {
                continue;
            }
            CombatCue cue = switch (phase) {
                case BOOTING -> CombatCue.TRACTOR_BOOT;
                case CHARGING -> sample.has(TractorEmitterSample.QUICK) ? CombatCue.TRACTOR_CHARGE_QUICK
                        : CombatCue.TRACTOR_CHARGE;
                case LATCHING -> CombatCue.TRACTOR_FIRE;
                case CLOSING -> CombatCue.TRACTOR_CLOSE;
                case TRIPPED -> CombatCue.TRACTOR_TRIP;
                case NO_POWER -> CombatCue.TRACTOR_POWER_DOWN;
                default -> null;
            };
            if (cue == null || !once(sourceId, sample.groupId(), cue, tick)) {
                continue;
            }
            int left = phase == TractorEmitterPhase.CHARGING
                    ? Math.max(1, sample.phaseTicks() - sample.elapsedTicks()) : 0;
            sounds.add(new Sound(cue, Where.EMITTER, sourceId, 0L, sample.cell(), left));
            if (phase == TractorEmitterPhase.LATCHING) {
                landings.add(new Landing(sourceId, sample.cell(),
                        tick + Math.max(0, REACH_TICKS - sample.elapsedTicks())));
            }
        }
        return List.copyOf(sounds);
    }

    /**
     * One group event.
     *
     * @param cue what the server said
     * @param hidden whether a ship is hidden from this player
     * @param tick the client's tractor clock
     * @return what to play
     */
    public List<Sound> cue(TractorGroupCue cue, LongPredicate hidden, long tick) {
        Objects.requireNonNull(cue, "cue");
        Objects.requireNonNull(hidden, "hidden");
        forget(tick);
        if (hidden.test(cue.sourceId()) || cue.targetId() != 0L && hidden.test(cue.targetId())) {
            return List.of();
        }
        CombatCue sound = switch (cue.kind()) {
            case STRAIN_WARNING -> CombatCue.TRACTOR_STRAIN;
            case SNAP -> CombatCue.TRACTOR_SNAP;
            case RELEASE -> released(cue.reason().orElse(TractorFaultCode.RELEASED_BY_CREW));
            // The emitters' own states say these.
            case BOOT_START, CHARGE_START, LATCH, SYNC_LATCH, HANDOVER, TRIP -> null;
        };
        BlockCell lead = cue.lead().or(() -> cue.members().stream().findFirst()).orElse(null);
        if (sound == null || lead == null || !once(cue.sourceId(), cue.groupId(), sound, tick)) {
            return List.of();
        }
        if (sound == CombatCue.TRACTOR_SNAP) {
            landings.removeIf(landing -> landing.sourceId() == cue.sourceId());
        }
        return List.of(new Sound(sound, Where.BEAM, cue.sourceId(), cue.targetId(), lead, 0));
    }

    /** A crew's release and a push that carried her clear let go softly; power and heat have their own sound. */
    private static CombatCue released(TractorFaultCode why) {
        return switch (why) {
            case RELEASED_BY_CREW, PUSHED_CLEAR -> CombatCue.TRACTOR_RELEASE;
            case POWER_LOST, EMITTER_OVERHEATED -> null;
            default -> CombatCue.TRACTOR_SNAP;
        };
    }

    /**
     * One tick: the beams that land now.
     *
     * @param tick the client's tractor clock
     * @param beamOut whether the emitter's beam is still out (its ship, its cell)
     * @param hidden whether a ship is hidden from this player
     * @return what to play
     */
    public List<Sound> due(long tick, BiPredicate<Long, BlockCell> beamOut, LongPredicate hidden) {
        Objects.requireNonNull(beamOut, "beamOut");
        Objects.requireNonNull(hidden, "hidden");
        List<Sound> sounds = new ArrayList<>();
        for (Iterator<Landing> it = landings.iterator(); it.hasNext();) {
            Landing landing = it.next();
            if (landing.dueTick() > tick) {
                continue;
            }
            it.remove();
            if (!hidden.test(landing.sourceId()) && beamOut.test(landing.sourceId(), landing.emitter())) {
                sounds.add(new Sound(CombatCue.TRACTOR_LATCH, Where.HULL, landing.sourceId(), 0L, landing.emitter(),
                        0));
            }
        }
        return List.copyOf(sounds);
    }

    /** Forgets everything, as on a join or a disconnect. */
    public void reset() {
        heard.clear();
        landings.clear();
    }

    private boolean once(long sourceId, int groupId, CombatCue cue, long tick) {
        Once key = new Once(sourceId, groupId, cue);
        Long last = heard.get(key);
        if (last != null && tick - last <= ONCE_TICKS && tick >= last) {
            return false;
        }
        heard.put(key, tick);
        return true;
    }

    private void forget(long tick) {
        heard.values().removeIf(last -> tick - last > ONCE_TICKS || tick < last);
    }
}
