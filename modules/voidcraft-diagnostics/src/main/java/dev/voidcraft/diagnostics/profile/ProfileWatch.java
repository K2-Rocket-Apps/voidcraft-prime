package dev.voidcraft.diagnostics.profile;

import dev.voidcraft.contract.profile.ProfileView;
import dev.voidcraft.contract.profile.ProfileRequest;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Server-thread subscriptions. Authorization comes from the server at both boundaries. */
public final class ProfileWatch {
    private record Lease(ProfileRequest ask, long since) { }

    private final Map<UUID, Lease> leases = new HashMap<>();
    private int detailed;
    private final Map<UUID, Long> attempts = new java.util.LinkedHashMap<>();

    public enum Decision { ACCEPT, DENY, THROTTLE }

    public boolean request(UUID id, ProfileRequest ask, boolean operator, boolean aggregate, long now) {
        return decide(id, ask, operator, aggregate, now) == Decision.ACCEPT;
    }

    public Decision decide(UUID id, ProfileRequest ask, boolean operator, boolean aggregate, long now) {
        if (ask.view() == ProfileView.OFF) {
            cancel(id);
            return Decision.ACCEPT;
        }
        Long last = attempts.get(id);
        if (last != null && now - last < 100_000_000L) {
            var current = leases.get(id);
            if (current != null && (!current.ask.equals(ask) || !operator && (!aggregate || ask.detailed()))) {
                cancel(id);
            }
            return Decision.THROTTLE;
        }
        cancel(id);
        attempts.remove(id);
        if (attempts.size() >= 256) {
            attempts.remove(attempts.keySet().iterator().next());
        }
        attempts.put(id, now);
        if (!operator && (!aggregate || ask.detailed()) || leases.size() >= 128) {
            return Decision.DENY;
        }
        leases.put(id, new Lease(ask, now));
        if (ask.detailed()) {
            detailed++;
        }
        return Decision.ACCEPT;
    }

    public Optional<ProfileRequest> allowed(UUID id, boolean operator, boolean aggregate, long now) {
        var lease = leases.get(id);
        if (expired(id, now)
                || !operator && (!aggregate || lease.ask.detailed())) {
            cancel(id);
            return Optional.empty();
        }
        return Optional.of(lease.ask);
    }

    public boolean expired(UUID id, long now) {
        var lease = leases.get(id);
        return lease == null || now - lease.since >= 12_000_000_000L;
    }

    public int requestId(UUID id) {
        var lease = leases.get(id);
        return lease == null ? 0 : lease.ask.requestId();
    }

    public Set<UUID> players() {
        return Set.copyOf(leases.keySet());
    }

    public boolean detailed() {
        return detailed > 0;
    }

    public void remove(UUID id) {
        attempts.remove(id);
        cancel(id);
    }

    private void cancel(UUID id) {
        var old = leases.remove(id);
        if (old != null && old.ask.detailed()) {
            detailed--;
        }
    }

    public void clear() {
        leases.clear();
        attempts.clear();
        detailed = 0;
    }
}
