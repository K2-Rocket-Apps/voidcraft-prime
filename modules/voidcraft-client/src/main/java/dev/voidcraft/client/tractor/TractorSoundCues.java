package dev.voidcraft.client.tractor;

import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupCue;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.LongPredicate;

/**
 * Which tractor one-shots a player hears, decided only from what the server said (tractor v2, join item A).
 *
 * <p>Each sound has one source, so nothing is heard twice: the emitter's own state says BOOT, CHARGE (or the quick
 * charge), FIRE, LATCH ({@link #REACH_TICKS} after the fire, as the beam lands), TRIP, POWER_DOWN, CLOSE and HOT (as
 * it passes the damage heat); the group's events say LOCK (an engage of a hull the ship did not hold), STRAIN, SNAP,
 * ALARM ({@link #ALARM_TICKS} after a snap of a hull still wanted), RELEASE, DOCK_CLAMP and LAMPS ({@link
 * #LAMPS_TICKS} after a hull is let go with her own power on). The seat's own designation says SEEK; a held ship's own
 * engines say COUGH and, {@link #SURGE_TICKS} later, SURGE ({@link #fight}). A group is heard once: emitters of one
 * group (or of no group) of one ship that say the same thing within {@link #ONCE_TICKS} are one sound, so a sync latch
 * of three beams is one FIRE and one LATCH.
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

    /** How long after a snap the alarm sounds, ticks: the film's 0.12 s. */
    public static final int ALARM_TICKS = 2;

    /** How long after a hull is let go her lamps come on, ticks: the film's 1.4 s. */
    public static final int LAMPS_TICKS = 28;

    /** How long after a held ship's engines cough they surge against the beam, ticks: the film's 0.65 s. */
    public static final int SURGE_TICKS = 13;

    /** How long after a cough no other is heard from the same ship, ticks. */
    public static final int FIGHT_QUIET_TICKS = 200;

    /** How long a group heard of stays known, so that a second engage of her is not a new lock, ticks. */
    public static final int LOCK_MEMORY_TICKS = 200;

    /** The heat an emitter starts taking damage at, of 1000: HOT as it passes it. */
    public static final int DAMAGE_HEAT = 800;

    /** Where a sound is heard. */
    public enum Where {
        /** at the emitter */
        EMITTER,
        /** at the held hull, where the beam holds her */
        HULL,
        /** at the point of the beam nearest the listener */
        BEAM,
        /** at the listener: the seat's own console */
        LISTENER
    }

    /**
     * Who holds a ship: the source and the emitter of one of the beams on her.
     *
     * @param sourceId the holding ship
     * @param emitter one of its emitters holding her
     */
    public record Holder(long sourceId, BlockCell emitter) {

        public Holder {
            Objects.requireNonNull(emitter, "emitter");
        }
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

    /** A sound due later: the alarm after a snap, the lamps after a release. */
    private record Later(Sound sound, int groupId, long dueTick) {
    }

    /** What is known of one ship's engines while she is held. */
    private static final class Engines {
        boolean burning;
        long coughTick = Long.MIN_VALUE / 2;
        boolean surged = true;

        static Engines seen(boolean burning) {
            Engines engines = new Engines();
            engines.burning = burning;
            return engines;
        }
    }

    private record Pair(long sourceId, long targetId) {
    }

    private final Map<Once, Long> heard = new HashMap<>();
    private final List<Landing> landings = new ArrayList<>();
    private final List<Later> later = new ArrayList<>();
    private final Map<Long, Engines> engines = new HashMap<>();
    private final Map<Pair, Long> pairs = new HashMap<>();
    private boolean seatKnown;
    private OptionalLong seat = OptionalLong.empty();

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
            if (was != null && was.heat() < DAMAGE_HEAT && sample.heat() >= DAMAGE_HEAT
                    && once(sourceId, sample.groupId(), CombatCue.TRACTOR_HOT, tick)) {
                sounds.add(new Sound(CombatCue.TRACTOR_HOT, Where.EMITTER, sourceId, 0L, sample.cell(), 0));
            }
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
     * One group event, when it is not known which hulls this client's ships hold.
     *
     * @param cue what the server said
     * @param hidden whether a ship is hidden from this player
     * @param tick the client's tractor clock
     * @return what to play
     */
    public List<Sound> cue(TractorGroupCue cue, LongPredicate hidden, long tick) {
        return cue(cue, hidden, (source, target) -> false, tick);
    }

    /**
     * One group event.
     *
     * @param cue what the server said
     * @param hidden whether a ship is hidden from this player
     * @param holding whether a beam of the first ship holds the second now, as the beams drawn say
     * @param tick the client's tractor clock
     * @return what to play
     */
    public List<Sound> cue(TractorGroupCue cue, LongPredicate hidden, BiPredicate<Long, Long> holding, long tick) {
        Objects.requireNonNull(cue, "cue");
        Objects.requireNonNull(hidden, "hidden");
        Objects.requireNonNull(holding, "holding");
        forget(tick);
        if (hidden.test(cue.sourceId()) || cue.targetId() != 0L && hidden.test(cue.targetId())) {
            return List.of();
        }
        BlockCell lead = cue.lead().or(() -> cue.members().stream().findFirst()).orElse(null);
        if (lead == null) {
            return List.of();
        }
        Pair pair = new Pair(cue.sourceId(), cue.targetId());
        Long lastOfPair = pairs.get(pair);
        if (cue.targetId() != 0L) {
            pairs.put(pair, tick);
        }
        List<Sound> sounds = new ArrayList<>();
        TractorFaultCode why = cue.reason().orElse(TractorFaultCode.RELEASED_BY_CREW);
        if (cue.kind() == TractorGroupEventKind.RELEASE && why == TractorFaultCode.RELEASED_BY_CREW
                || cue.kind() == TractorGroupEventKind.RELEASE && why == TractorFaultCode.PUSHED_CLEAR) {
            // The crew let go (or she is clear): nobody wants her now, so no alarm is coming.
            later.removeIf(due -> due.sound().cue() == CombatCue.TRACTOR_ALARM
                    && due.sound().sourceId() == cue.sourceId() && due.groupId() == cue.groupId());
        }
        CombatCue sound = switch (cue.kind()) {
            case STRAIN_WARNING -> CombatCue.TRACTOR_STRAIN;
            case SNAP -> CombatCue.TRACTOR_SNAP;
            case RELEASE -> released(why);
            case DOCKED -> CombatCue.TRACTOR_DOCK_CLAMP;
            // The engage was accepted: a hull this ship did not hold, and had not of late.
            case BOOT_START, CHARGE_START -> cue.targetId() != 0L && !holding.test(cue.sourceId(), cue.targetId())
                    && (lastOfPair == null || tick - lastOfPair > LOCK_MEMORY_TICKS || tick < lastOfPair)
                    ? CombatCue.TRACTOR_LOCK : null;
            // The emitters' own states say these.
            case LATCH, SYNC_LATCH, HANDOVER, TRIP -> null;
        };
        if (sound == null || !once(cue.sourceId(), cue.groupId(), sound, tick)) {
            return List.of();
        }
        if (sound == CombatCue.TRACTOR_SNAP) {
            landings.removeIf(landing -> landing.sourceId() == cue.sourceId());
            if (why != TractorFaultCode.CANT_HOLD) {
                // A hull still wanted: torn off, not given up. The alarm, a moment after the snap, aboard.
                later.add(new Later(new Sound(CombatCue.TRACTOR_ALARM, Where.EMITTER, cue.sourceId(),
                        cue.targetId(), lead, 0), cue.groupId(), tick + ALARM_TICKS));
            }
        }
        if (cue.kind() == TractorGroupEventKind.RELEASE && why == TractorFaultCode.RELEASED_BY_CREW
                && cue.has(TractorGroupCue.TARGET_POWERED) && cue.targetId() != 0L) {
            later.add(new Later(new Sound(CombatCue.TRACTOR_LAMPS, Where.HULL, cue.sourceId(), cue.targetId(), lead,
                    0), cue.groupId(), tick + LAMPS_TICKS));
        }
        Where where = switch (sound) {
            case TRACTOR_DOCK_CLAMP -> Where.HULL;
            case TRACTOR_LOCK -> Where.EMITTER;
            default -> Where.BEAM;
        };
        sounds.add(new Sound(sound, where, cue.sourceId(), cue.targetId(), lead, 0));
        return List.copyOf(sounds);
    }

    /**
     * The seat's own tractor designation, as its own sensor report says it now: SEEK when it marks a hull it did not
     * hold. The first report after a join (or {@link #reset}) is no news.
     *
     * @param designation the designated contact, empty when none
     * @param tick the client's tractor clock
     * @return what to play
     */
    public List<Sound> seek(OptionalLong designation, long tick) {
        Objects.requireNonNull(designation, "designation");
        OptionalLong was = seat;
        boolean known = seatKnown;
        seat = designation;
        seatKnown = true;
        if (!known || designation.isEmpty() || designation.equals(was)) {
            return List.of();
        }
        return List.of(new Sound(CombatCue.TRACTOR_SEEK, Where.LISTENER, 0L, 0L, new BlockCell(0, 0, 0), 0));
    }

    /** The seat left its console: whatever it holds when it sits down again is no news. */
    public void unseated() {
        seatKnown = false;
        seat = OptionalLong.empty();
    }

    /**
     * One tick of the held ships' own engines: COUGH as a held ship's engines light, SURGE {@link #SURGE_TICKS} later
     * if they still burn and she is still held; once in {@link #FIGHT_QUIET_TICKS}. Heard at her hull.
     *
     * @param tick the client's tractor clock
     * @param held every held ship, with a beam that holds her
     * @param burning the ships whose engines the server says burn now
     * @param hidden whether a ship is hidden from this player
     * @return what to play
     */
    public List<Sound> fight(long tick, Map<Long, Holder> held, Set<Long> burning, LongPredicate hidden) {
        Objects.requireNonNull(held, "held");
        Objects.requireNonNull(burning, "burning");
        Objects.requireNonNull(hidden, "hidden");
        List<Sound> sounds = new ArrayList<>();
        // A ship first seen now is no news: whatever her engines do is where the client starts from.
        for (Long ship : held.keySet()) {
            engines.computeIfAbsent(ship, key -> Engines.seen(burning.contains(key)));
        }
        for (Long ship : burning) {
            engines.computeIfAbsent(ship, key -> Engines.seen(true));
        }
        for (Iterator<Map.Entry<Long, Engines>> it = engines.entrySet().iterator(); it.hasNext();) {
            Map.Entry<Long, Engines> entry = it.next();
            long ship = entry.getKey();
            Engines state = entry.getValue();
            boolean burns = burning.contains(ship);
            Holder holder = held.get(ship);
            boolean audible = holder != null && !hidden.test(ship) && !hidden.test(holder.sourceId());
            if (burns && !state.burning && audible && (tick - state.coughTick > FIGHT_QUIET_TICKS
                    || tick < state.coughTick)) {
                state.coughTick = tick;
                state.surged = false;
                sounds.add(new Sound(CombatCue.TRACTOR_COUGH, Where.HULL, holder.sourceId(), ship, holder.emitter(),
                        0));
            } else if (!state.surged && tick - state.coughTick >= SURGE_TICKS) {
                state.surged = true;
                if (burns && audible) {
                    sounds.add(new Sound(CombatCue.TRACTOR_SURGE, Where.HULL, holder.sourceId(), ship,
                            holder.emitter(), 0));
                }
            } else if (!state.surged && !burns) {
                state.surged = true;
            }
            state.burning = burns;
            if (!burns && holder == null && state.surged && tick - state.coughTick > FIGHT_QUIET_TICKS) {
                it.remove();
            }
        }
        return List.copyOf(sounds);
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
        for (Iterator<Later> it = later.iterator(); it.hasNext();) {
            Later due = it.next();
            if (due.dueTick() > tick) {
                continue;
            }
            it.remove();
            if (!hidden.test(due.sound().sourceId())
                    && (due.sound().targetId() == 0L || !hidden.test(due.sound().targetId()))) {
                sounds.add(due.sound());
            }
        }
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
        later.clear();
        engines.clear();
        pairs.clear();
        seatKnown = false;
        seat = OptionalLong.empty();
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
        pairs.values().removeIf(last -> tick - last > LOCK_MEMORY_TICKS || tick < last);
    }
}
