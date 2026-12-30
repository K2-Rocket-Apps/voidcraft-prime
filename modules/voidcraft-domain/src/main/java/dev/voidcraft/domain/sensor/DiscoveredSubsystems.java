package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.PowerNetworkReading;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.targeting.HullArea;
import dev.voidcraft.model.time.TickStamp;
import java.util.EnumMap;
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
 * unbounded server-side store keyed by something a player controls. {@link #forgetObserver} is the
 * other half, and the sweep's observer reconciliation calls it whenever a seat is given up.
 *
 * <p>A mapping is deliberately <em>not</em> dropped when the contact behind it decays. It does not
 * need to be: {@code TargetSolutionService} resolves the contact first and refuses before it ever
 * reaches this store, so a mapping whose contact is gone is unreachable rather than dangerous, and
 * it is still bounded by the per-observer cap. Dropping it eagerly would mean this store subscribing
 * to ledger lifecycle events for no gain.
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

    private static boolean sameOrder(List<SubsystemIdentity> a, List<SubsystemIdentity> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).component().equals(b.get(i).component()) || !a.get(i).cell().equals(b.get(i).cell())) {
                return false;
            }
        }
        return true;
    }

    private int nextMapVersion;

    private record Analysis(Discovery current, Map<HullArea, Discovery> regions, PowerNetworkSurvey networks,
            SurveyDetail detail, int nextOffset) {
    }

    // An unaccepted sweep must not advance the observer past a page they never earned.
    SurveyDetail nextPass(ObserverId observer, ShipKey target, TickStamp now) {
        var targets = byObserver.get(observer);
        var held = targets == null ? null : targets.get(target);
        if (held == null || held.nextOffset() == 0 || held.detail().cells().isEmpty()
                || SurveyDetail.expired(held.detail().cells().get(0).observed(), now.tick())) {
            return SurveyDetail.EMPTY;
        }
        return new SurveyDetail(List.of(), 0, held.nextOffset(), held.detail().generation());
    }

    private final Map<ObserverId, LinkedHashMap<ShipKey, Analysis>> byObserver =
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
        record(observer, target, subsystems, now, Optional.empty(), PowerNetworkSurvey.NONE);
    }

    /** A new region replaces just that region. The unqualified index always refers to the latest report. */
    void record(ObserverId observer, ShipKey target, List<SubsystemIdentity> subsystems, TickStamp now,
            Optional<HullArea> area, PowerNetworkSurvey networks) {
        record(observer, target, subsystems, now, area, networks, SurveyDetail.EMPTY);
    }

    void record(ObserverId observer, ShipKey target, List<SubsystemIdentity> subsystems, TickStamp now,
            Optional<HullArea> area, PowerNetworkSurvey networks, SurveyDetail detail) {
        Objects.requireNonNull(observer, "observer");
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(subsystems, "subsystems");
        Objects.requireNonNull(now, "now");
        LinkedHashMap<ShipKey, Analysis> targets =
                byObserver.computeIfAbsent(observer, key -> new LinkedHashMap<>());
        Analysis previous = targets.remove(target);
        while (targets.size() >= maximumTargetsPerObserver) {
            targets.remove(targets.keySet().iterator().next());
        }
        Discovery current = new Discovery(subsystems, now);
        Map<HullArea, Discovery> regions = new EnumMap<>(HullArea.class);
        if (area.isPresent()) {
            if (previous != null) {
                regions.putAll(previous.regions());
            }
            regions.put(area.get(), current);
        }
        var prior = previous != null && sameOrder(previous.current().subsystems(), subsystems)
                ? previous.detail() : SurveyDetail.EMPTY;
        int end = detail.offset() + detail.cells().size();
        boolean full = detail.generation() != 0
                && detail.cells().size() == ComponentTruthContributor.DEFAULT_SCAN_LIMIT - 16;
        detail = detail.appendTo(prior, now.tick());
        int next = full && end < SurveyDetail.MAX_EXTRA && end <= detail.cells().size() ? end : 0;
        if (!detail.cells().isEmpty()) {
            int version;
            if (previous != null && previous.detail().version() != 0 && detail.sameMapping(previous.detail())
                    && sameOrder(previous.current().subsystems(), subsystems)) {
                version = previous.detail().version();
            } else {
                nextMapVersion = nextMapVersion % 1023 + 1;
                version = nextMapVersion;
            }
            detail = new SurveyDetail(detail.cells(), version, 0, detail.generation());
        }
        targets.put(target, new Analysis(current, Map.copyOf(regions), networks, detail, next));
    }

    /** The map must belong to exactly this observer's current accepted analysis. */
    public SurveyDetail detailOf(ObserverId observer, ShipKey target, TickStamp observed) {
        var targets = byObserver.get(observer);
        var held = targets == null ? null : targets.get(target);
        return held == null || !held.current().discoveredAt().equals(observed) ? SurveyDetail.EMPTY : held.detail();
    }

    boolean observedAt(ObserverId observer, ShipKey target, TickStamp stamp) {
        var entries = byObserver.get(observer);
        var held = entries == null ? null : entries.get(target);
        return held != null && held.current().discoveredAt().equals(stamp);
    }

    SurveyDetail preview(ObserverId observer, ShipKey target, List<SubsystemIdentity> base, SurveyDetail sample,
            TickStamp now) {
        var entries = byObserver.get(observer);
        var prior = entries == null ? null : entries.get(target);
        return sample.appendTo(prior != null && sameOrder(prior.current().subsystems(), base)
                ? prior.detail() : SurveyDetail.EMPTY, now.tick());
    }

    /** The label is meaningless outside the matching observer, observation and topology revision. */
    public int networkOf(ObserverId observer, ShipKey target, TickStamp observed, SurveyDetail.Cell cell) {
        var entries = byObserver.get(observer);
        var held = entries == null ? null : entries.get(target);
        if (held == null || !held.current().discoveredAt().equals(observed) || !held.networks().current()) {
            return 0;
        }
        int slot = cell.identity().index() - 16;
        if (slot < 0 || slot >= held.detail().cells().size() || !held.detail().cells().get(slot).equals(cell)) {
            return 0;
        }
        return held.networks().additional().getOrDefault(cell.identity().component(), 0);
    }

    PowerNetworkSurvey networksOf(ObserverId observer, ShipKey target) {
        Map<ShipKey, Analysis> targets = byObserver.get(observer);
        Analysis held = targets == null ? null : targets.get(target);
        return held == null ? PowerNetworkSurvey.NONE : held.networks();
    }

    /** Only labels belonging to this observer's own most recent analysis can resolve a network order. */
    public List<PowerNetworkReading> networkReadings(ObserverId observer, ShipKey target) {
        return networksOf(observer, target).readings();
    }

    /** Server-side regional observations, each with its own age. Empty for a whole-hull analysis. */
    public Map<HullArea, Discovery> regionsOf(ObserverId observer, ShipKey target) {
        Map<ShipKey, Analysis> targets = byObserver.get(observer);
        Analysis held = targets == null ? null : targets.get(target);
        return held == null ? Map.of() : held.regions();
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
        Map<ShipKey, Analysis> targets = byObserver.get(observer);
        return targets == null ? Optional.empty() : Optional.ofNullable(targets.get(target)).map(Analysis::current);
    }

    /**
     * Drops everything one observer discovered.
     *
     * @param observer the observer
     * @return how many target mappings were dropped
     */
    public int forgetObserver(ObserverId observer) {
        Objects.requireNonNull(observer, "observer");
        Map<ShipKey, Analysis> targets = byObserver.remove(observer);
        return targets == null ? 0 : targets.size();
    }

    /** Keep the lifetime of the per-seat cache tied to its ledger even if the last seat just closed. */
    void retainObservers(KnowledgeLedger ledger) {
        byObserver.keySet().removeIf(id -> ledger.knowledgeOf(id).isEmpty());
    }

    /** @return how many observer-target mappings are held in total */
    public int size() {
        int size = 0;
        for (Map<ShipKey, Analysis> targets : byObserver.values()) {
            size += targets.size();
        }
        return size;
    }
}
