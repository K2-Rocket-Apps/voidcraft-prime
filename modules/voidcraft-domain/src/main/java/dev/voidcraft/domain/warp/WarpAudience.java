package dev.voidcraft.domain.warp;

import dev.voidcraft.domain.warp.WarpCrew.Bubble;
import dev.voidcraft.domain.warp.WarpCrew.Person;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.warp.Warp.CrewReport;
import dev.voidcraft.model.warp.Warp.Progress;
import dev.voidcraft.model.warp.Warp.State;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Who is told a ship's warp progress, and when (ADR-0171 Amendment 7). It remembers what each player was last told, so
 * that a player aboard a ship is told at once and then on every change and four times a second while her drive is busy,
 * and a player who stops being aboard, for whatever reason, is told that in the same tick. Before it, only whoever was
 * aboard now was ever told anything, so nothing ended the last record a leaver held.
 *
 * <p>Pure: it decides, and the runtime sends. Not thread safe; the server thread owns it.
 */
public final class WarpAudience {

    /**
     * One ship's progress.
     *
     * @param shipId the id a client knows her by
     * @param progress her drive's progress
     * @param current whether it was judged from facts gathered this tick: the panel's facts of a drive at rest are
     *     first told only from such a report
     */
    public record Report(long shipId, Progress progress, boolean current) {
        public Report {
            Objects.requireNonNull(progress, "progress");
        }
    }

    /** One record to send to one player. */
    public record Message(UUID player, CrewReport report) { }

    /** What a player's client was last told, about which ship, and when. */
    private record Told(ShipKey ship, long shipId, Progress progress, long at) { }

    private final Map<UUID, Told> told = new HashMap<>();

    /**
     * One round of records.
     *
     * @param now the server tick. Not the simulation's: a client gives up on a drive it hears nothing of by its own
     *     clock, which no developer timescale slows (ADR-0059)
     * @param people every player on the server
     * @param bubbles every ship a player might be aboard
     * @param reports a ship's progress; asked only for ships somebody is aboard, once each
     * @return the records to send, in order
     */
    public List<Message> tick(long now, Collection<Person> people, Collection<Bubble> bubbles,
            Function<ShipKey, Optional<Report>> reports) {
        List<Message> messages = new ArrayList<>();
        Map<ShipKey, Optional<Report>> asked = new HashMap<>();
        Set<UUID> online = new HashSet<>();
        for (Person person : people) {
            UUID player = person.id();
            online.add(player);
            Optional<ShipKey> ship = WarpCrew.shipOf(person, bubbles);
            Optional<Report> report = ship.flatMap(key -> asked.computeIfAbsent(key, reports));
            Told before = told.get(player);
            boolean same = before != null && ship.filter(before.ship()::equals).isPresent();
            if (report.filter(r -> due(r, same ? before : null, now)).isPresent()) {
                told.put(player, new Told(ship.get(), report.get().shipId(), report.get().progress(), now));
                messages.add(new Message(player, CrewReport.aboard(report.get().shipId(), report.get().progress())));
            } else if (before != null && (!same || report.isEmpty())) {
                told.remove(player);
                messages.add(new Message(player, CrewReport.left(before.shipId())));
            }
        }
        told.keySet().retainAll(online);
        return messages;
    }

    /**
     * A player's client holds nothing: they logged out, or what this last had for them could not be sent.
     *
     * @param player the player
     */
    public void forget(UUID player) {
        told.remove(player);
    }

    /** Whether a player aboard this ship is to be told now, given what they were last told of her (null: nothing). */
    private static boolean due(Report report, Told before, long now) {
        Progress progress = report.progress();
        if (before == null) {
            // A drive at rest has nothing to say to someone new but what the warp panel shows of the coils she has.
            return progress.state() != State.IDLE || report.current() && progress.coils() > 0;
        }
        Progress last = before.progress();
        return last.state() != progress.state() || last.request() != progress.request()
                || last.refusal() != progress.refusal() || last.confirmed() != progress.confirmed()
                || last.emergency() != progress.emergency() || !sameReadiness(last, progress)
                || busy(progress.state()) && now - before.at() >= CrewReport.RENEW_TICKS;
    }

    /** @return whether a drive in this state is renewed though nothing about it changed */
    public static boolean busy(State state) {
        return state != State.IDLE && state != State.QUARANTINED;
    }

    /** Whether two reports agree on everything the warp panel shows about whether, and how, she could leave. */
    private static boolean sameReadiness(Progress a, Progress b) {
        return a.coils() == b.coils() && a.functionalCoils() == b.functionalCoils()
                && a.emergencyBlock() == b.emergencyBlock() && a.overridden().equals(b.overridden())
                && a.checks().equals(b.checks());
    }
}
