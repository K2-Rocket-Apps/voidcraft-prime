package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.match.MatchParticipantPort;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Issue #313's participants in-process: who is connected, what each was told, and every game mode each held. */
final class FakeMatchParticipants implements MatchParticipantPort {

    private final Set<UUID> online = new HashSet<>();
    private final Map<UUID, String> modes = new HashMap<>();
    private final Map<UUID, String> held = new HashMap<>();
    private final Map<UUID, List<String>> told = new HashMap<>();
    private final Map<UUID, List<String>> modeHistory = new HashMap<>();
    private RuntimeException onlineFault;
    private final Map<UUID, List<dev.voidcraft.contract.match.MatchResultsProjection>> results = new HashMap<>();

    @Override
    public boolean sendResults(UUID player, dev.voidcraft.contract.match.MatchResultsProjection result) {
        if (!online.contains(player)) {
            return false;
        }
        results.computeIfAbsent(player, key -> new ArrayList<>()).add(result);
        return true;
    }

    List<dev.voidcraft.contract.match.MatchResultsProjection> resultsReceived(UUID player) {
        return List.copyOf(results.getOrDefault(player, List.of()));
    }

    void join(UUID player, String mode) {
        online.add(player);
        modes.putIfAbsent(player, mode);
        modeHistory.computeIfAbsent(player, k -> new ArrayList<>()).add(modes.get(player));
    }

    void leave(UUID player) {
        online.remove(player);
    }

    /** The next {@link #online} call throws this, once. */
    void failNextOnline(RuntimeException fault) {
        onlineFault = fault;
    }

    List<String> told(UUID player) {
        return told.getOrDefault(player, List.of());
    }

    List<String> modeHistory(UUID player) {
        return modeHistory.getOrDefault(player, List.of());
    }

    String modeOf(UUID player) {
        return modes.get(player);
    }

    int holding() {
        return held.size();
    }

    @Override
    public boolean online(UUID player) {
        RuntimeException fault = onlineFault;
        if (fault != null) {
            onlineFault = null;
            throw fault;
        }
        return online.contains(player);
    }

    @Override
    public void tell(UUID player, String line) {
        if (online.contains(player)) {
            told.computeIfAbsent(player, k -> new ArrayList<>()).add(line);
        }
    }

    @Override
    public Optional<String> holdGameMode(UUID player, String mode) {
        if (!online.contains(player)) {
            return Optional.empty();
        }
        if ("creative".equals(mode)) {
            throw new IllegalArgumentException("a match never puts a participant in Creative");
        }
        held.putIfAbsent(player, modes.get(player));
        set(player, mode);
        return Optional.of(held.get(player));
    }

    @Override
    public boolean restoreGameMode(UUID player) {
        String own = held.remove(player);
        if (own != null) {
            set(player, own);
        }
        return true;
    }

    @Override
    public Optional<String> gameMode(UUID player) {
        return online.contains(player) ? Optional.ofNullable(modes.get(player)) : Optional.empty();
    }

    private void set(UUID player, String mode) {
        modes.put(player, mode);
        modeHistory.computeIfAbsent(player, k -> new ArrayList<>()).add(mode);
    }
}
