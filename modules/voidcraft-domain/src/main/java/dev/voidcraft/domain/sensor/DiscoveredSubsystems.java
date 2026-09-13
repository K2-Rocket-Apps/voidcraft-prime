package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Which physical component each observer's deep scan resolved, for each target.
 *
 * <p>This is the server-side join between what an observer was told and what is actually there. An
 * analysis discloses a list of subsystem classes, healths, and cells; this records, against the
 * same indices, the {@link dev.voidcraft.model.component.ComponentKey} and revision each entry
 * came from. Tactical then selects "subsystem 3 of contact 7" and the server resolves it, so a
 * client never holds — and can never forge — another ship's component identity.
 *
 * <p>The mapping is per observer, exactly like the contact set it indexes into. Two officers who
 * scanned the same hull at different moments hold different mappings, and neither can resolve the
 * other's: {@link #resolve} is scoped by observer, so a borrowed index behaves like an invented
 * one.
 *
 * <p>Entries are replaced, never merged. A fresh analysis of a hull that has been rebuilt since is
 * the current answer, and quietly keeping a stale entry that a newer scan did not find would leave
 * a Tactical officer aiming at something the scan no longer sees.
 *
 * <p>The store is bounded per observer by the same deep-contact cap ADR-0031 Decision D11 gives
 * the knowledge budget, and evicts the oldest discovery when it is full. Without that, an observer
 * sweeping past a fleet would accumulate one mapping per hull it ever analysed, which is an
 * unbounded server-side store keyed by something a player controls.
 */
public final class DiscoveredSubsystems {

    /**
     * One deep scan's result: the subsystems it resolved and when.
     *
     * @param subsystems the resolved components, in disclosure order
     * @param discoveredAt the tick of the scan that resolved them
     */
    public record Discovery(List<SubsystemIdentity> subsystems, TickStamp discoveredAt) {

        public Discovery {
            Objects.requireNonNull(subsystems, "subsystems");
            Objects.requireNonNull(discoveredAt, "discoveredAt");
            subsystems = List.copyOf(subsystems);
        }
    }

    private final Map<ObserverId, LinkedHashMap<ShipKey, Discovery>> byObserver =
            new LinkedHashMap<>();
    private final int maximumTargetsPerObserver;

    /**
     * @param maximumTargetsPerObserver how many analysed targets one observer may hold, positive
     */
    public DiscoveredSubsystems(int maximumTargetsPerObserver) {
        if (maximumTargetsPerObserver < 1) {
            throw new IllegalArgumentException(
                    "an observer must be able to hold one analysis, got " + maximumTargetsPerObserver);
        }
        this.maximumTargetsPerObserver = maximumTargetsPerObserver;
    }

    /**
     * Records what one observer's analysis of one target resolved.
     *
     * @param observer whose scan it was
     * @param target the analysed ship
     * @param subsystems the resolved components, in disclosure order
     * @param now the tick of the scan
     */
    public void record(
            ObserverId observer, ShipKey target, List<SubsystemIdentity> subsystems, TickStamp now) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(subsystems, "subsystems");
        Objects.requireNonNull(now, "now");
        LinkedHashMap<ShipKey, Discovery> targets =
                byObserver.computeIfAbsent(observer, key -> new LinkedHashMap<>());
        targets.remove(target);
        while (targets.size() >= maximumTargetsPerObserver) {
            targets.remove(targets.keySet().iterator().next());
        }
        targets.put(target, new Discovery(subsystems, now));
    }

    /**
     * One subsystem an observer resolved on one target.
     *
     * @param observer who is asking
     * @param target the analysed ship
     * @param index the disclosed subsystem index
     * @return the identity, empty when this observer never analysed that target or the index is
     *     outside what their analysis resolved
     */
    public Optional<SubsystemIdentity> resolve(ObserverId observer, ShipKey target, int index) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        return discoveryOf(observer, target)
                .filter(discovery -> index >= 0 && index < discovery.subsystems().size())
                .map(discovery -> discovery.subsystems().get(index));
    }

    /**
     * One observer's whole analysis of one target.
     *
     * @param observer who is asking
     * @param target the analysed ship
     * @return the discovery, empty when this observer never analysed that target
     */
    public Optional<Discovery> discoveryOf(ObserverId observer, ShipKey target) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Map<ShipKey, Discovery> targets = byObserver.get(observer);
        return targets == null ? Optional.empty() : Optional.ofNullable(targets.get(target));
    }

    /**
     * Drops one observer's analysis of one target.
     *
     * <p>Called when the contact itself is lost or the observer's entitlement changes, so a
     * mapping never outlives the knowledge that justified it.
     *
     * @param observer the observer
     * @param target the target
     * @return true when something was dropped
     */
    public boolean forget(ObserverId observer, ShipKey target) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Map<ShipKey, Discovery> targets = byObserver.get(observer);
        return targets != null && targets.remove(target) != null;
    }

    /**
     * Drops everything one observer discovered.
     *
     * @param observer the observer
     * @return how many target mappings were dropped
     */
    public int forgetObserver(ObserverId observer) {
        Objects.requireNonNull(observer, "observer");
        Map<ShipKey, Discovery> targets = byObserver.remove(observer);
        return targets == null ? 0 : targets.size();
    }

    /** @return how many observer-target mappings are held in total */
    public int size() {
        int size = 0;
        for (Map<ShipKey, Discovery> targets : byObserver.values()) {
            size += targets.size();
        }
        return size;
    }
}
