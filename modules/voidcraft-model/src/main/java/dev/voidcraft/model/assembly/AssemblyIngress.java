package dev.voidcraft.model.assembly;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Limits each connected player's rate and bounds outstanding server-thread work. */
public final class AssemblyIngress {
    private static final long GAP_NANOS = 250_000_000L;
    private final Map<UUID, Long> last = new HashMap<>();
    private final Map<UUID, Ticket> pending = new HashMap<>();

    /** Identity is intentionally unique even across disconnect and reconnect. */
    public static final class Ticket {
        private final UUID player;
        private Ticket(UUID player) { this.player = player; }
    }
    public synchronized Optional<Ticket> acquire(UUID player, long now) {
        Long previous = last.get(player);
        if (pending.containsKey(player) || previous != null && now - previous < GAP_NANOS) {
            return Optional.empty();
        }
        Ticket ticket = new Ticket(player);
        pending.put(player, ticket);
        last.put(player, now);
        return Optional.of(ticket);
    }
    public synchronized boolean current(Ticket ticket) { return pending.get(ticket.player) == ticket; }
    public synchronized void release(Ticket ticket) { pending.remove(ticket.player, ticket); }
    public synchronized void remove(UUID player) { pending.remove(player); last.remove(player); }
}
