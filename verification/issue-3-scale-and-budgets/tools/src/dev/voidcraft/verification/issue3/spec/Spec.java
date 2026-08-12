package dev.voidcraft.verification.issue3.spec;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Typed model of {@code spec/voidcraft-budgets.txt}.
 *
 * <p>Parsing never throws. A malformed, unknown, or duplicated record becomes a
 * {@link Finding} so that the mutation fixtures can target the parser's own
 * rules with the same mechanism they use for the semantic rules.</p>
 */
public final class Spec {

    public record ShipClass(String id, long blocks, int components, int compartments,
                            int entities, int activeSystems, int line) {
    }

    public record Tier(String id, String label, int activeShips, int observers, int line) {
    }

    public record PhaseDecl(String id, String name, List<String> policies, int line) {
    }

    public record TierTotal(String tierId, double voidcraftP50, double voidcraftP95, double voidcraftP99,
                            double serverP50, double serverP95, double serverP99, int line) {
    }

    public record QueueDecl(String id, String scope, String overflow, String streamClass, int line) {
    }

    public record CommandBudget(String tierId, int validationBudget, int desiredCapacity,
                                int actionCapacity, int ackCapacity, int line) {
    }

    public record TopologyBudget(String tierId, int workers, int jobWallMs, long jobInputMax,
                                 long jobOutputMax, int dirtyRegionsPerTick, int line) {
    }

    public record MutationBudget(String tierId, int commitUnitsPerTick, int maxPlanUnits, int line) {
    }

    public record JournalBudget(String tierId, int detailRing, int aggregateTable, int globalDetail,
                                int globalAggregate, int perTickAppend, int line) {
    }

    public record MemoryBudget(String tierId, double allocKibTick, double allocKibSecond,
                               double retainedMib, double gcP99Ms, double gcMaxMs,
                               double gcOverheadPct, int line) {
    }

    public record NetworkBudget(String tierId, double meanKibSecond, double p95KibSecond,
                                double burstMultiple, double tickCeilingKib,
                                int interestSetMax, int line) {
    }

    public record SnapshotBudget(String tierId, double bytesKib, double seconds, int line) {
    }

    public record StreamClass(String id, String reliability, String ordering, String overflow,
                              double byteSharePct, String entitlement, int line) {
    }

    public record SaveClass(String classId, double stateKib, double indexBuildMs, int line) {
    }

    public record SaveTier(String tierId, double enqueueP95Ms, double asyncWriteMs,
                           double migrationMultiple, int line) {
    }

    public record SoakBudget(String tierId, double ciMinutes, double gateHours, double releaseHours,
                             double heapDriftPct, double p99DriftPct,
                             double resyncPerObserverHour, int line) {
    }

    public record IdleBudget(String tierId, double perShipMicros, int solves, int payloads, int line) {
    }

    public record Workload(String id, long ticks, double damagePerThousand,
                           double commandsPerObserverSecond, double editsPerThousand,
                           double observerChurnPerThousand, String backpressure, int line) {

        /** True when the specification claims its budgets absorb this fixture without refusing work. */
        public boolean absorbed() {
            return "no".equals(backpressure);
        }
    }

    public record Regression(String metric, double thresholdPct, String policy, int line) {
    }

    public record Cadence(String trigger, String tierId, long warmupTicks, long measureTicks,
                          String hostProfile, String assertion, int line) {
    }

    private final Map<String, String> policy = new LinkedHashMap<>();
    private final Map<String, Map<String, String>> hardware = new LinkedHashMap<>();
    private final Map<String, Integer> hardwareLine = new LinkedHashMap<>();
    private final Map<String, ShipClass> shipClasses = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> systemKinds = new LinkedHashMap<>();
    private final Map<String, Tier> tiers = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> tierShips = new LinkedHashMap<>();
    private final Map<String, PhaseDecl> phases = new LinkedHashMap<>();
    private final Map<String, Map<String, Double>> phaseBudget = new LinkedHashMap<>();
    private final Map<String, Integer> phaseBudgetLine = new LinkedHashMap<>();
    private final Map<String, TierTotal> tierTotals = new LinkedHashMap<>();
    private final Map<String, QueueDecl> queues = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> queueCapacity = new LinkedHashMap<>();
    private final Map<String, Integer> queueCapacityLine = new LinkedHashMap<>();
    private final Map<String, CommandBudget> commands = new LinkedHashMap<>();
    private final Map<String, TopologyBudget> topology = new LinkedHashMap<>();
    private final Map<String, MutationBudget> mutationBudgets = new LinkedHashMap<>();
    private final Map<String, JournalBudget> journal = new LinkedHashMap<>();
    private final Map<String, MemoryBudget> memory = new LinkedHashMap<>();
    private final Map<String, NetworkBudget> network = new LinkedHashMap<>();
    private final Map<String, SnapshotBudget> snapshot = new LinkedHashMap<>();
    private final Map<String, StreamClass> streamClasses = new LinkedHashMap<>();
    private final Map<String, SaveClass> saveClasses = new LinkedHashMap<>();
    private final Map<String, SaveTier> saveTiers = new LinkedHashMap<>();
    private final Map<String, SoakBudget> soak = new LinkedHashMap<>();
    private final Map<String, IdleBudget> idle = new LinkedHashMap<>();
    private final Map<String, Workload> workloads = new LinkedHashMap<>();
    private final Map<String, String> sampling = new LinkedHashMap<>();
    private final Map<String, Integer> samplingLine = new LinkedHashMap<>();
    private final Map<String, String> retention = new LinkedHashMap<>();
    private final Map<String, Regression> regressions = new LinkedHashMap<>();
    private final List<Cadence> cadences = new ArrayList<>();
    private final Map<String, String> reportFields = new LinkedHashMap<>();
    private final List<Finding> parseFindings = new ArrayList<>();

    private Spec() {
    }

    public static Spec parse(List<String> lines) {
        Spec spec = new Spec();
        for (int index = 0; index < lines.size(); index++) {
            int lineNumber = index + 1;
            String raw = lines.get(index);
            int comment = raw.indexOf('#');
            String body = (comment < 0 ? raw : raw.substring(0, comment)).trim();
            if (body.isEmpty()) {
                continue;
            }
            String[] fields = body.split("\\s+");
            spec.accept(fields, lineNumber, body);
        }
        return spec;
    }

    private void accept(String[] f, int line, String body) {
        switch (f[0]) {
            case "policy" -> put(policy, arity(f, 3, line, body) ? f[1] : null, f.length > 2 ? f[2] : "", line, "policy");
            case "hardware" -> hardware(f, line, body);
            case "ship-class" -> shipClass(f, line, body);
            case "system-kind" -> systemKind(f, line, body);
            case "tier" -> tier(f, line, body);
            case "tier-ship" -> tierShip(f, line, body);
            case "phase" -> phase(f, line, body);
            case "phase-budget" -> phaseBudget(f, line, body);
            case "tier-total" -> tierTotal(f, line, body);
            case "queue" -> queue(f, line, body);
            case "queue-cap" -> queueCap(f, line, body);
            case "command" -> command(f, line, body);
            case "topology" -> topology(f, line, body);
            case "mutation" -> mutationBudget(f, line, body);
            case "journal" -> journal(f, line, body);
            case "memory" -> memory(f, line, body);
            case "network" -> network(f, line, body);
            case "snapshot" -> snapshot(f, line, body);
            case "stream-class" -> streamClass(f, line, body);
            case "save-class" -> saveClass(f, line, body);
            case "save-tier" -> saveTier(f, line, body);
            case "soak" -> soak(f, line, body);
            case "idle" -> idle(f, line, body);
            case "workload" -> workload(f, line, body);
            case "sampling" -> sampling(f, line, body);
            case "retention" -> put(retention, arity(f, 3, line, body) ? f[1] : null,
                    f.length > 2 ? f[2] : "", line, "retention");
            case "regression" -> regression(f, line, body);
            case "cadence" -> cadence(f, line, body);
            case "report-field" -> reportField(f, line, body);
            default -> parseFindings.add(new Finding("UNKNOWN_DIRECTIVE", line, "directive=" + f[0]));
        }
    }

    private boolean arity(String[] f, int expected, int line, String body) {
        if (f.length != expected) {
            parseFindings.add(new Finding("MALFORMED_RECORD", line,
                    "directive=" + f[0] + " expected=" + expected + " got=" + f.length + " record=" + body));
            return false;
        }
        return true;
    }

    private <V> void put(Map<String, V> target, String key, V value, int line, String kind) {
        if (key == null) {
            return;
        }
        if (target.put(key, value) != null) {
            parseFindings.add(new Finding("DUPLICATE_RECORD", line, kind + " key=" + key));
        }
    }

    private void hardware(String[] f, int line, String body) {
        if (!arity(f, 4, line, body)) {
            return;
        }
        Map<String, String> profile = hardware.computeIfAbsent(f[1], key -> new LinkedHashMap<>());
        hardwareLine.putIfAbsent(f[1], line);
        if (profile.put(f[2], f[3]) != null) {
            parseFindings.add(new Finding("DUPLICATE_RECORD", line, "hardware key=" + f[1] + "." + f[2]));
        }
    }

    private void shipClass(String[] f, int line, String body) {
        if (!arity(f, 7, line, body)) {
            return;
        }
        put(shipClasses, f[1], new ShipClass(f[1], longOf(f[2], line), intOf(f[3], line), intOf(f[4], line),
                intOf(f[5], line), intOf(f[6], line), line), line, "ship-class");
    }

    private void systemKind(String[] f, int line, String body) {
        if (!arity(f, 4, line, body)) {
            return;
        }
        Map<String, Integer> kinds = systemKinds.computeIfAbsent(f[1], key -> new LinkedHashMap<>());
        if (kinds.put(f[2], intOf(f[3], line)) != null) {
            parseFindings.add(new Finding("DUPLICATE_RECORD", line, "system-kind key=" + f[1] + "." + f[2]));
        }
    }

    private void tier(String[] f, int line, String body) {
        if (!arity(f, 5, line, body)) {
            return;
        }
        put(tiers, f[1], new Tier(f[1], f[2], intOf(f[3], line), intOf(f[4], line), line), line, "tier");
    }

    private void tierShip(String[] f, int line, String body) {
        if (!arity(f, 4, line, body)) {
            return;
        }
        Map<String, Integer> ships = tierShips.computeIfAbsent(f[1], key -> new LinkedHashMap<>());
        if (ships.put(f[2], intOf(f[3], line)) != null) {
            parseFindings.add(new Finding("DUPLICATE_RECORD", line, "tier-ship key=" + f[1] + "." + f[2]));
        }
    }

    private void phase(String[] f, int line, String body) {
        if (!arity(f, 4, line, body)) {
            return;
        }
        put(phases, f[1], new PhaseDecl(f[1], f[2], List.of(f[3].split(",")), line), line, "phase");
    }

    private void phaseBudget(String[] f, int line, String body) {
        if (!arity(f, 4, line, body)) {
            return;
        }
        Map<String, Double> byTier = phaseBudget.computeIfAbsent(f[1], key -> new LinkedHashMap<>());
        phaseBudgetLine.put(f[1] + "/" + f[2], line);
        if (byTier.put(f[2], doubleOf(f[3], line)) != null) {
            parseFindings.add(new Finding("DUPLICATE_RECORD", line, "phase-budget key=" + f[1] + "/" + f[2]));
        }
    }

    private void tierTotal(String[] f, int line, String body) {
        if (!arity(f, 8, line, body)) {
            return;
        }
        put(tierTotals, f[1], new TierTotal(f[1], doubleOf(f[2], line), doubleOf(f[3], line),
                doubleOf(f[4], line), doubleOf(f[5], line), doubleOf(f[6], line),
                doubleOf(f[7], line), line), line, "tier-total");
    }

    private void queue(String[] f, int line, String body) {
        if (!arity(f, 5, line, body)) {
            return;
        }
        put(queues, f[1], new QueueDecl(f[1], f[2], f[3], f[4], line), line, "queue");
    }

    private void queueCap(String[] f, int line, String body) {
        if (!arity(f, 4, line, body)) {
            return;
        }
        Map<String, Integer> byTier = queueCapacity.computeIfAbsent(f[1], key -> new LinkedHashMap<>());
        queueCapacityLine.put(f[1] + "/" + f[2], line);
        if (byTier.put(f[2], intOf(f[3], line)) != null) {
            parseFindings.add(new Finding("DUPLICATE_RECORD", line, "queue-cap key=" + f[1] + "/" + f[2]));
        }
    }

    private void command(String[] f, int line, String body) {
        if (!arity(f, 6, line, body)) {
            return;
        }
        put(commands, f[1], new CommandBudget(f[1], intOf(f[2], line), intOf(f[3], line),
                intOf(f[4], line), intOf(f[5], line), line), line, "command");
    }

    private void topology(String[] f, int line, String body) {
        if (!arity(f, 7, line, body)) {
            return;
        }
        put(topology, f[1], new TopologyBudget(f[1], intOf(f[2], line), intOf(f[3], line),
                longOf(f[4], line), longOf(f[5], line), intOf(f[6], line), line), line, "topology");
    }

    private void mutationBudget(String[] f, int line, String body) {
        if (!arity(f, 4, line, body)) {
            return;
        }
        put(mutationBudgets, f[1], new MutationBudget(f[1], intOf(f[2], line), intOf(f[3], line), line),
                line, "mutation");
    }

    private void journal(String[] f, int line, String body) {
        if (!arity(f, 7, line, body)) {
            return;
        }
        put(journal, f[1], new JournalBudget(f[1], intOf(f[2], line), intOf(f[3], line), intOf(f[4], line),
                intOf(f[5], line), intOf(f[6], line), line), line, "journal");
    }

    private void memory(String[] f, int line, String body) {
        if (!arity(f, 8, line, body)) {
            return;
        }
        put(memory, f[1], new MemoryBudget(f[1], doubleOf(f[2], line), doubleOf(f[3], line),
                doubleOf(f[4], line), doubleOf(f[5], line), doubleOf(f[6], line),
                doubleOf(f[7], line), line), line, "memory");
    }

    private void network(String[] f, int line, String body) {
        if (!arity(f, 7, line, body)) {
            return;
        }
        put(network, f[1], new NetworkBudget(f[1], doubleOf(f[2], line), doubleOf(f[3], line),
                doubleOf(f[4], line), doubleOf(f[5], line), intOf(f[6], line), line), line, "network");
    }

    private void snapshot(String[] f, int line, String body) {
        if (!arity(f, 4, line, body)) {
            return;
        }
        put(snapshot, f[1], new SnapshotBudget(f[1], doubleOf(f[2], line), doubleOf(f[3], line), line),
                line, "snapshot");
    }

    private void streamClass(String[] f, int line, String body) {
        if (!arity(f, 7, line, body)) {
            return;
        }
        put(streamClasses, f[1], new StreamClass(f[1], f[2], f[3], f[4], doubleOf(f[5], line), f[6], line),
                line, "stream-class");
    }

    private void saveClass(String[] f, int line, String body) {
        if (!arity(f, 4, line, body)) {
            return;
        }
        put(saveClasses, f[1], new SaveClass(f[1], doubleOf(f[2], line), doubleOf(f[3], line), line),
                line, "save-class");
    }

    private void saveTier(String[] f, int line, String body) {
        if (!arity(f, 5, line, body)) {
            return;
        }
        put(saveTiers, f[1], new SaveTier(f[1], doubleOf(f[2], line), doubleOf(f[3], line),
                doubleOf(f[4], line), line), line, "save-tier");
    }

    private void soak(String[] f, int line, String body) {
        if (!arity(f, 8, line, body)) {
            return;
        }
        put(soak, f[1], new SoakBudget(f[1], doubleOf(f[2], line), doubleOf(f[3], line), doubleOf(f[4], line),
                doubleOf(f[5], line), doubleOf(f[6], line), doubleOf(f[7], line), line), line, "soak");
    }

    private void idle(String[] f, int line, String body) {
        if (!arity(f, 5, line, body)) {
            return;
        }
        put(idle, f[1], new IdleBudget(f[1], doubleOf(f[2], line), intOf(f[3], line), intOf(f[4], line), line),
                line, "idle");
    }

    private void workload(String[] f, int line, String body) {
        if (!arity(f, 8, line, body)) {
            return;
        }
        put(workloads, f[1], new Workload(f[1], longOf(f[2], line), doubleOf(f[3], line), doubleOf(f[4], line),
                doubleOf(f[5], line), doubleOf(f[6], line), f[7], line), line, "workload");
    }

    private void sampling(String[] f, int line, String body) {
        if (!arity(f, 3, line, body)) {
            return;
        }
        samplingLine.put(f[1], line);
        put(sampling, f[1], f[2], line, "sampling");
    }

    private void regression(String[] f, int line, String body) {
        if (!arity(f, 4, line, body)) {
            return;
        }
        put(regressions, f[1], new Regression(f[1], doubleOf(f[2], line), f[3], line), line, "regression");
    }

    private void cadence(String[] f, int line, String body) {
        if (!arity(f, 7, line, body)) {
            return;
        }
        cadences.add(new Cadence(f[1], f[2], longOf(f[3], line), longOf(f[4], line), f[5], f[6], line));
    }

    private void reportField(String[] f, int line, String body) {
        if (!arity(f, 3, line, body)) {
            return;
        }
        put(reportFields, f[1], f[2], line, "report-field");
    }

    private int intOf(String text, int line) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException failure) {
            parseFindings.add(new Finding("MALFORMED_NUMBER", line, "value=" + text));
            return Integer.MIN_VALUE;
        }
    }

    private long longOf(String text, int line) {
        try {
            return Long.parseLong(text);
        } catch (NumberFormatException failure) {
            parseFindings.add(new Finding("MALFORMED_NUMBER", line, "value=" + text));
            return Long.MIN_VALUE;
        }
    }

    private double doubleOf(String text, int line) {
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException failure) {
            parseFindings.add(new Finding("MALFORMED_NUMBER", line, "value=" + text));
            return Double.NaN;
        }
    }

    public Map<String, String> policy() {
        return Map.copyOf(policy);
    }

    public String policy(String key) {
        return policy.get(key);
    }

    public double policyDouble(String key, double fallback) {
        String value = policy.get(key);
        if (value == null) {
            return fallback;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException failure) {
            return fallback;
        }
    }

    public Map<String, Map<String, String>> hardware() {
        return hardware;
    }

    public int hardwareLine(String profile) {
        return hardwareLine.getOrDefault(profile, 0);
    }

    public Map<String, ShipClass> shipClasses() {
        return shipClasses;
    }

    public Map<String, Map<String, Integer>> systemKinds() {
        return systemKinds;
    }

    public Map<String, Tier> tiers() {
        return tiers;
    }

    public Map<String, Map<String, Integer>> tierShips() {
        return tierShips;
    }

    public Map<String, PhaseDecl> phases() {
        return phases;
    }

    public Map<String, Map<String, Double>> phaseBudget() {
        return phaseBudget;
    }

    public int phaseBudgetLine(String phaseId, String tierId) {
        return phaseBudgetLine.getOrDefault(phaseId + "/" + tierId, 0);
    }

    public Map<String, TierTotal> tierTotals() {
        return tierTotals;
    }

    public Map<String, QueueDecl> queues() {
        return queues;
    }

    public Map<String, Map<String, Integer>> queueCapacity() {
        return queueCapacity;
    }

    public int queueCapacityLine(String queueId, String tierId) {
        return queueCapacityLine.getOrDefault(queueId + "/" + tierId, 0);
    }

    public Integer capacity(String queueId, String tierId) {
        Map<String, Integer> byTier = queueCapacity.get(queueId);
        return byTier == null ? null : byTier.get(tierId);
    }

    public Map<String, CommandBudget> commands() {
        return commands;
    }

    public Map<String, TopologyBudget> topology() {
        return topology;
    }

    public Map<String, MutationBudget> mutationBudgets() {
        return mutationBudgets;
    }

    public Map<String, JournalBudget> journal() {
        return journal;
    }

    public Map<String, MemoryBudget> memory() {
        return memory;
    }

    public Map<String, NetworkBudget> network() {
        return network;
    }

    public Map<String, SnapshotBudget> snapshot() {
        return snapshot;
    }

    public Map<String, StreamClass> streamClasses() {
        return streamClasses;
    }

    public Map<String, SaveClass> saveClasses() {
        return saveClasses;
    }

    public Map<String, SaveTier> saveTiers() {
        return saveTiers;
    }

    public Map<String, SoakBudget> soak() {
        return soak;
    }

    public Map<String, IdleBudget> idle() {
        return idle;
    }

    public Map<String, Workload> workloads() {
        return workloads;
    }

    public Map<String, String> sampling() {
        return sampling;
    }

    public int samplingLine(String key) {
        return samplingLine.getOrDefault(key, 0);
    }

    public long samplingLong(String key, long fallback) {
        String value = sampling.get(key);
        if (value == null) {
            return fallback;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException failure) {
            return fallback;
        }
    }

    public double samplingDouble(String key, double fallback) {
        String value = sampling.get(key);
        if (value == null) {
            return fallback;
        }
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException failure) {
            return fallback;
        }
    }

    public Map<String, String> retention() {
        return retention;
    }

    public Map<String, Regression> regressions() {
        return regressions;
    }

    public List<Cadence> cadences() {
        return cadences;
    }

    public Map<String, String> reportFields() {
        return reportFields;
    }

    public List<Finding> parseFindings() {
        return List.copyOf(parseFindings);
    }

    /** Total component count for a tier, summed over its declared ship mix. */
    public long componentsOf(String tierId) {
        long total = 0;
        for (Map.Entry<String, Integer> entry : tierShips.getOrDefault(tierId, Map.of()).entrySet()) {
            ShipClass shipClass = shipClasses.get(entry.getKey());
            if (shipClass != null) {
                total += (long) shipClass.components() * entry.getValue();
            }
        }
        return total;
    }

    /** Total authored block count for a tier, summed over its declared ship mix. */
    public long blocksOf(String tierId) {
        long total = 0;
        for (Map.Entry<String, Integer> entry : tierShips.getOrDefault(tierId, Map.of()).entrySet()) {
            ShipClass shipClass = shipClasses.get(entry.getKey());
            if (shipClass != null) {
                total += shipClass.blocks() * entry.getValue();
            }
        }
        return total;
    }

    /** Total active system instances for a tier, summed over its declared ship mix. */
    public long activeSystemsOf(String tierId) {
        long total = 0;
        for (Map.Entry<String, Integer> entry : tierShips.getOrDefault(tierId, Map.of()).entrySet()) {
            ShipClass shipClass = shipClasses.get(entry.getKey());
            if (shipClass != null) {
                total += (long) shipClass.activeSystems() * entry.getValue();
            }
        }
        return total;
    }

    /**
     * Total crew and entity count for a tier, summed over its declared ship mix.
     *
     * <p>Entities carry no budget of their own in ADR-0003. They are declared
     * because the Issue #3 scope names entity counts and because Issues #30 and
     * #45 need a number to size decompression forces and NPC task planning
     * against; those issues own the budgets, this record owns the count.</p>
     */
    public long entitiesOf(String tierId) {
        long total = 0;
        for (Map.Entry<String, Integer> entry : tierShips.getOrDefault(tierId, Map.of()).entrySet()) {
            ShipClass shipClass = shipClasses.get(entry.getKey());
            if (shipClass != null) {
                total += (long) shipClass.entities() * entry.getValue();
            }
        }
        return total;
    }

    /** Total compartment count for a tier, summed over its declared ship mix. */
    public long compartmentsOf(String tierId) {
        long total = 0;
        for (Map.Entry<String, Integer> entry : tierShips.getOrDefault(tierId, Map.of()).entrySet()) {
            ShipClass shipClass = shipClasses.get(entry.getKey());
            if (shipClass != null) {
                total += (long) shipClass.compartments() * entry.getValue();
            }
        }
        return total;
    }
}
