package dev.voidcraft.adapter.fabric.bridge;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.SessionKey;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Consent and order state for occupied Tactical desks. Only the receiving desk can act on an order. */
public final class TacticalFleetLinks {
    public static final int LIMIT = 8;

    public enum Action {
        NONE, INVITE, ACCEPT, DECLINE, LEAVE, FOCUS, FORM, HOLD, BREAK, FREE
    }

    public record Seat(ShipKey ship, SessionKey session) {
    }

    public interface Access {
        boolean friendly(Seat first, Seat second);

        /** Positive only when visible to this observer. */
        long token(Seat observer, ShipKey contact);

        Optional<ShipKey> hostile(Seat observer, long token);

        Optional<ShipKey> designated(Seat observer);
    }

    public record Member(long contact, long target, Action order) {
    }

    /** Opaque observer tokens only. The reply number is meaningful only to this receiving session. */
    public record View(boolean leading, List<Member> members, Action pending, int reply, long sender, long focus) {
        public static final View EMPTY = new View(false, List.of(), Action.NONE, 0, 0, 0);

        public View {
            members = List.copyOf(members);
            if (members.size() > LIMIT) {
                throw new IllegalArgumentException("fleet capacity");
            }
        }
    }

    private record Proposal(Seat from, Action action, int id, long expires, Optional<ShipKey> target) {
    }

    private final Map<Seat, Seat> leaders = new HashMap<>();
    private final Map<Seat, Proposal> pending = new HashMap<>();
    private final Map<Seat, Action> received = new HashMap<>();
    private int sequence;

    private int count(Seat leader) {
        int size = 0;
        for (var seat : leaders.values()) {
            if (leader.equals(seat)) {
                size++;
            }
        }
        return size;
    }

    private static boolean mutual(Access access, Seat a, Seat b) {
        return !a.ship.equals(b.ship) && access.friendly(a, b)
                && access.token(a, b.ship) > 0 && access.token(b, a.ship) > 0;
    }

    private static long translated(Access access, Seat seat, ShipKey ship) {
        long id = access.token(seat, ship);
        return id > 0 && access.hostile(seat, id).filter(ship::equals).isPresent() ? id : 0;
    }

    /** Called before each request and publication, including when the last player has left. */
    void refresh(Access access, List<Seat> active, long now) {
        leaders.entrySet().removeIf(e -> !active.contains(e.getKey()) || !active.contains(e.getValue())
                || !mutual(access, e.getKey(), e.getValue()));
        pending.entrySet().removeIf(e -> {
            Proposal p = e.getValue();
            Seat member = e.getKey();
            if (now >= p.expires || !active.contains(member) || !active.contains(p.from)
                    || !mutual(access, member, p.from)) {
                return true;
            }
            if (p.action == Action.INVITE) {
                return leaders.containsKey(member) || leaders.containsKey(p.from) || count(member) != 0
                        || count(p.from) >= LIMIT;
            }
            return !p.from.equals(leaders.get(member)) || p.target.filter(ship ->
                    translated(access, member, ship) == 0 || translated(access, p.from, ship) == 0).isPresent();
        });
        received.keySet().retainAll(leaders.keySet());
    }

    // Only an accepted focus order returns a token to the ordinary local designation gateway.
    long press(Access access, List<Seat> active, Seat seat, Action action, long who, long target, int id, long now) {
        refresh(access, active, now);
        if (!active.contains(seat) || who < 0 || target < 0) {
            return 0;
        }
        if (action == Action.ACCEPT || action == Action.DECLINE) {
            Proposal proposal = pending.get(seat);
            if (proposal == null || proposal.id != id || who != access.token(seat, proposal.from.ship)) {
                return 0;
            }
            pending.remove(seat);
            if (action == Action.DECLINE) {
                return 0;
            }
            if (proposal.action == Action.INVITE) {
                leaders.put(seat, proposal.from);
                return 0;
            }
            long local = proposal.target.map(ship -> translated(access, seat, ship)).orElse(0L);
            if (target != local || proposal.action == Action.FOCUS && local == 0) {
                return 0;
            }
            received.put(seat, proposal.action);
            return local;
        }
        if (action == Action.LEAVE) {
            if (who == 0) {
                leaders.remove(seat);
                leaders.values().removeIf(seat::equals);
                pending.remove(seat);
                pending.values().removeIf(p -> p.from.equals(seat));
            } else {
                leaders.entrySet().removeIf(e -> seat.equals(e.getValue())
                        && access.token(seat, e.getKey().ship) == who);
            }
            refresh(access, active, now);
            return 0;
        }
        if (action == Action.NONE || leaders.containsKey(seat)) {
            return 0;
        }
        Optional<ShipKey> focus = action == Action.FOCUS ? access.hostile(seat, target) : Optional.empty();
        if (action == Action.FOCUS && focus.isEmpty()) {
            return 0;
        }
        for (Seat other : active) {
            if (other.equals(seat) || who != 0 && access.token(seat, other.ship) != who) {
                continue;
            }
            if (action == Action.INVITE) {
                if (who == 0 || count(seat) >= LIMIT || leaders.containsKey(other) || count(other) > 0
                        || pending.containsKey(other) || !mutual(access, seat, other)) {
                    continue;
                }
            } else if (!seat.equals(leaders.get(other))
                    || focus.filter(ship -> translated(access, other, ship) == 0).isPresent()) {
                continue;
            }
            pending.put(other, new Proposal(seat, action, ++sequence, now + 600, focus));
        }
        return 0;
    }

    View view(Access access, Seat seat) {
        Seat leader = leaders.getOrDefault(seat, seat);
        var members = new ArrayList<Member>();
        for (var entry : leaders.entrySet()) {
            if (leader.equals(entry.getValue())) {
                Seat other = entry.getKey().equals(seat) ? leader : entry.getKey();
                long token = access.token(seat, other.ship);
                if (token > 0) {
                    long target = access.designated(other).map(ship -> translated(access, seat, ship)).orElse(0L);
                    members.add(new Member(token, target, received.getOrDefault(other, Action.NONE)));
                }
            }
        }
        members.sort(java.util.Comparator.comparingLong(Member::contact));
        Proposal p = pending.get(seat);
        return new View(seat.equals(leader) && !members.isEmpty(), members, p == null ? Action.NONE : p.action,
                p == null ? 0 : p.id, p == null ? 0 : access.token(seat, p.from.ship),
                p == null ? 0 : p.target.map(ship -> translated(access, seat, ship)).orElse(0L));
    }

    boolean empty() {
        return pending.isEmpty() && leaders.isEmpty();
    }
}
