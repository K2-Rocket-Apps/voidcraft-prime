package dev.voidcraft.domain.farhull;

import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * One player's far hulls of a break-in (ADR-0187): the ships {@link FarHullSight#shownInBreach} shows them, which
 * their ordinary far hulls never send from the corridor. Kept apart from {@link FarHullStream}: no distance, no range
 * and no hello decide it, and nothing is asked for; each level of her shape is pushed once, her coarsest first, so that
 * something of her is there at once. Pure and per player.
 *
 * <p>Her pose is never told: every update is at the world's origin, unturned and at rest, so nothing sent says where a
 * corridor slot is. The client draws her where the picture of the break-in puts her, from her shape alone.
 */
public final class FarHullBreachStream {

    /** Ticks between two updates of a hull still shown, so the client holds her fresh (it lets one go after 6 s). */
    public static final int KEEP_TICKS = 40;
    /** The most hulls one player is shown in break-ins: a bubble holds six. */
    public static final int MAX_SHOWN = 16;

    /**
     * One ship shown, as her shape is now.
     *
     * @param id her engine id
     * @param incarnation her incarnation
     * @param revision her shape's revision
     * @param radius her bounding radius, metres
     * @param levels bit {@code n}: her shape holds level {@code n}
     */
    public record Shown(long id, int incarnation, int revision, double radius, int levels) { }

    /** One level of one shape to push to this player. */
    public record Push(long id, int incarnation, int revision, int level) { }

    /**
     * @param entries the updates and gones to send now
     * @param pushes the levels to queue for sending, in order
     */
    public record Plan(List<FarHullEntry> entries, List<Push> pushes) { }

    private static final class Sent {
        int incarnation;
        int revision;
        long tick;
        /** Bit {@code n}: level {@code n} of this revision is queued for this player. */
        int pushed;
    }

    private final Map<Long, Sent> sent = new LinkedHashMap<>();

    /**
     * @param tick this tick
     * @param shown the ships this player is shown now, at most {@value #MAX_SHOWN} are taken
     * @return what to send
     */
    public Plan plan(long tick, List<Shown> shown) {
        Objects.requireNonNull(shown, "shown");
        Map<Long, Shown> now = new LinkedHashMap<>();
        for (Shown each : shown) {
            if (now.size() < MAX_SHOWN) {
                now.putIfAbsent(each.id(), each);
            }
        }
        List<FarHullEntry> entries = new ArrayList<>();
        for (Iterator<Map.Entry<Long, Sent>> it = sent.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<Long, Sent> entry = it.next();
            if (!now.containsKey(entry.getKey())) {
                entries.add(new FarHullEntry.Gone(entry.getKey(), entry.getValue().incarnation,
                        entry.getValue().revision, FarHullEntry.Reason.LEFT_RANGE));
                it.remove();
            }
        }
        List<Push> pushes = new ArrayList<>();
        for (Shown each : now.values()) {
            Sent last = sent.get(each.id());
            boolean changed = last == null || last.incarnation != each.incarnation()
                    || last.revision != each.revision();
            if (changed || tick - last.tick >= KEEP_TICKS) {
                Sent next = last == null ? new Sent() : last;
                if (changed) {
                    next.pushed = 0;
                }
                next.incarnation = each.incarnation();
                next.revision = each.revision();
                next.tick = tick;
                sent.put(each.id(), next);
                entries.add(new FarHullEntry.Update(each.id(), each.incarnation(), each.revision(), WorldPoint.ORIGIN,
                        ModelPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO,
                        (float) each.radius(), 0));
            }
            Sent held = sent.get(each.id());
            for (int level = 2; level >= 0; level--) {
                int bit = 1 << level;
                if ((each.levels() & bit) != 0 && (held.pushed & bit) == 0) {
                    held.pushed |= bit;
                    pushes.add(new Push(each.id(), each.incarnation(), each.revision(), level));
                }
            }
        }
        return new Plan(List.copyOf(entries), List.copyOf(pushes));
    }

    /**
     * Every update and every level goes again at the next plan: what was sent or queued for this player was dropped on
     * the way. The update first, since a client takes a level only for a ship it was told of.
     */
    public void resend() {
        for (Sent each : sent.values()) {
            each.pushed = 0;
            each.tick = Long.MIN_VALUE / 2;
        }
    }

    /** @return whether nothing is shown to this player */
    public boolean idle() {
        return sent.isEmpty();
    }

    /** @return the counters, for diagnostics */
    public String describe() {
        return "breach=" + sent.size();
    }
}
