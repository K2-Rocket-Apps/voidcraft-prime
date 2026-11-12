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

    /** What each player carries: their own items, or the kit a match gave them. */
    private final Map<UUID, List<String>> inventories = new HashMap<>();
    private final Map<UUID, List<String>> storedInventories = new HashMap<>();
    private final Map<UUID, List<dev.voidcraft.application.match.KitItem>> kits = new HashMap<>();

    /** Gives a player their own items, as they carry them outside any match. */
    void carry(UUID player, String... items) {
        inventories.put(player, new ArrayList<>(List.of(items)));
    }

    /** @return what a player carries now: their own items, or {@code match:<id>} for each kit stack */
    List<String> inventory(UUID player) {
        return List.copyOf(inventories.getOrDefault(player, List.of()));
    }

    /** @return the kit a player holds now, empty when they hold none */
    List<dev.voidcraft.application.match.KitItem> kit(UUID player) {
        return kits.getOrDefault(player, List.of());
    }

    @Override
    public boolean holdInventory(UUID player, List<dev.voidcraft.application.match.KitItem> kit) {
        if (!online.contains(player)) {
            return false;
        }
        storedInventories.putIfAbsent(player, inventory(player));
        kits.put(player, List.copyOf(kit));
        inventories.put(player, new ArrayList<>(kit.stream().map(item -> "match:" + item.id()).toList()));
        return true;
    }

    private final List<java.util.function.Consumer<UUID>> respawnListeners = new ArrayList<>();

    @Override
    public boolean issueKitItems(UUID player, List<dev.voidcraft.application.match.KitItem> items) {
        if (!online.contains(player) || !kits.containsKey(player)) {
            return false;
        }
        List<dev.voidcraft.application.match.KitItem> held = new ArrayList<>(kits.get(player));
        held.addAll(items);
        kits.put(player, List.copyOf(held));
        inventories.computeIfAbsent(player, key -> new ArrayList<>())
                .addAll(items.stream().map(item -> "match:" + item.id()).toList());
        return true;
    }

    @Override
    public void onRespawn(java.util.function.Consumer<UUID> listener) {
        respawnListeners.add(listener);
    }

    /** A player died and respawned where vanilla puts them: every match item they carried is gone. */
    void dieAndRespawn(UUID player) {
        inventories.put(player, new ArrayList<>());
        kits.remove(player);
        respawnListeners.forEach(listener -> listener.accept(player));
    }

    @Override
    public boolean restoreInventory(UUID player) {
        List<String> own = storedInventories.remove(player);
        kits.remove(player);
        if (own != null) {
            inventories.put(player, new ArrayList<>(own));
        }
        return online.contains(player);
    }

    private void set(UUID player, String mode) {
        modes.put(player, mode);
        modeHistory.computeIfAbsent(player, k -> new ArrayList<>()).add(mode);
    }
}
