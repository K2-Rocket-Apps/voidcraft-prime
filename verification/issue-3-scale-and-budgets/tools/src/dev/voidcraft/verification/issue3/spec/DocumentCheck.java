package dev.voidcraft.verification.issue3.spec;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Checks the budget tables printed in the decision record and the performance
 * plan against the machine-readable specification.
 *
 * <p>This rule exists because of a defect it caught: a derived total —
 * the capital tier's authored block count — was restated by hand in two
 * documents as 604,000 when the ship mix gives 600,000. The harness already
 * asserted the <em>fixture</em> matched the specification, so the fixture was
 * right and only the prose was wrong, which is the failure mode a budget record
 * rots by. Numbers a reader will quote have to be checked, not proofread.</p>
 *
 * <p>Tables are marked in the documents with invisible HTML comments so parsing
 * is unambiguous rather than a guess about which markdown table was meant:</p>
 *
 * <pre>
 *   &lt;!-- generated:phase-budgets --&gt; ... &lt;!-- /generated:phase-budgets --&gt;
 *   &lt;!-- generated:tier-totals --&gt;   ... &lt;!-- /generated:tier-totals --&gt;
 * </pre>
 *
 * <p>Column meaning comes from the header row, so the two documents may present
 * the same quantities in different orders with different headings.</p>
 */
public final class DocumentCheck {

    /** One mismatch between a document table cell and the specification. */
    public record Mismatch(String document, String row, String column, String documentValue,
                           String specificationValue) {

        public String render() {
            return document + " row=" + row + " column=" + column
                    + " document=" + documentValue + " specification=" + specificationValue;
        }
    }

    public record Report(List<Mismatch> mismatches, List<String> checked, List<String> skipped) {
    }

    private static final List<String> TIER_ORDER =
            List.of("tier-s-patrol", "tier-l-capital", "tier-m-mega", "tier-fleet");

    private DocumentCheck() {
    }

    public static Report check(Spec spec, String documentName, List<String> lines) {
        List<Mismatch> mismatches = new ArrayList<>();
        List<String> checked = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        List<List<String>> phaseSections = sections(lines, "phase-budgets");
        if (phaseSections.isEmpty()) {
            mismatches.add(new Mismatch(documentName, "(whole table)", "phase-budgets",
                    "missing marked section", "expected"));
        }
        for (List<String> section : phaseSections) {
            checkPhaseBudgets(spec, documentName, section, mismatches, checked, skipped);
        }
        List<List<String>> tierSections = sections(lines, "tier-totals");
        tierSections.addAll(sections(lines, "tier-budgets"));
        if (tierSections.isEmpty()) {
            mismatches.add(new Mismatch(documentName, "(whole table)", "tier-totals",
                    "missing marked section", "expected"));
        }
        for (List<String> section : tierSections) {
            checkTierTable(spec, documentName, section, mismatches, checked, skipped);
        }
        return new Report(mismatches, checked, skipped);
    }

    /** Every marked region with this name; a document may mark several tables the same way. */
    private static List<List<String>> sections(List<String> lines, String name) {
        String open = "<!-- generated:" + name + " -->";
        String close = "<!-- /generated:" + name + " -->";
        List<List<String>> found = new ArrayList<>();
        List<String> body = null;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.equals(open)) {
                body = new ArrayList<>();
                continue;
            }
            if (trimmed.equals(close)) {
                if (body != null) {
                    found.add(body);
                }
                body = null;
                continue;
            }
            if (body != null) {
                body.add(line);
            }
        }
        return found;
    }

    private static void checkPhaseBudgets(Spec spec, String document, List<String> section,
                                          List<Mismatch> mismatches, List<String> checked,
                                          List<String> skipped) {
        int rows = 0;
        for (String line : section) {
            List<String> cells = cells(line);
            if (cells.size() < 5 || isSeparator(cells)) {
                continue;
            }
            String label = normalise(cells.get(0));
            List<Double> numbers = numbers(cells);
            String budgetId = matchingPhase(spec, label);
            if (budgetId != null) {
                rows++;
                compareFourTiers(spec, document, budgetId, numbers, mismatches, checked,
                        tier -> spec.phaseBudget().get(budgetId).get(tier));
            } else if (label.contains("voidcraft") && label.contains("total")
                    && label.contains("p95")) {
                rows++;
                compareFourTiers(spec, document, "voidcraft-total-p95", numbers, mismatches, checked,
                        tier -> spec.tierTotals().get(tier).voidcraftP95());
            } else if (label.contains("voidcraft") && label.contains("total")
                    && label.contains("p99")) {
                rows++;
                compareFourTiers(spec, document, "voidcraft-total-p99", numbers, mismatches, checked,
                        tier -> spec.tierTotals().get(tier).voidcraftP99());
            } else if (label.contains("voidcraft") && label.contains("total")
                    && label.contains("p50")) {
                rows++;
                compareFourTiers(spec, document, "voidcraft-total-p50", numbers, mismatches, checked,
                        tier -> spec.tierTotals().get(tier).voidcraftP50());
            } else if (label.contains("share")) {
                rows++;
                double nominal = spec.policyDouble("nominal-tick-ms", 50);
                compareFourTiers(spec, document, "share-of-tick", numbers, mismatches, checked,
                        tier -> spec.tierTotals().get(tier).voidcraftP95() / nominal * 100.0);
            } else if (!label.isEmpty()) {
                skipped.add(document + " phase-budgets row not checked: " + cells.get(0));
            }
        }
        if (rows < Adr0002.PHASE_NAMES.size()) {
            mismatches.add(new Mismatch(document, "(whole table)", "phase-budgets",
                    rows + " checkable rows", Adr0002.PHASE_NAMES.size() + " phases at least"));
        }
    }

    private static void compareFourTiers(Spec spec, String document, String rowName,
                                         List<Double> numbers, List<Mismatch> mismatches,
                                         List<String> checked,
                                         java.util.function.Function<String, Double> expected) {
        if (numbers.size() < TIER_ORDER.size()) {
            mismatches.add(new Mismatch(document, rowName, "tier columns",
                    numbers.size() + " numeric cells", TIER_ORDER.size() + " expected"));
            return;
        }
        List<Double> lastFour = numbers.subList(numbers.size() - TIER_ORDER.size(), numbers.size());
        for (int index = 0; index < TIER_ORDER.size(); index++) {
            String tier = TIER_ORDER.get(index);
            Double want = expected.apply(tier);
            double got = lastFour.get(index);
            if (want == null || Math.abs(want - got) > 0.51) {
                mismatches.add(new Mismatch(document, rowName, tier, format(got), format(want)));
            } else {
                checked.add(document + " " + rowName + " " + tier + " = " + format(got));
            }
        }
    }

    private static void checkTierTable(Spec spec, String document, List<String> section,
                                       List<Mismatch> mismatches, List<String> checked,
                                       List<String> skipped) {
        List<String> header = null;
        int rows = 0;
        for (String line : section) {
            List<String> cells = cells(line);
            if (cells.isEmpty()) {
                continue;
            }
            if (isSeparator(cells)) {
                continue;
            }
            if (header == null) {
                header = cells;
                continue;
            }
            String tierId = matchingTier(spec, normalise(cells.get(0)));
            if (tierId == null) {
                skipped.add(document + " tier row not checked: " + cells.get(0));
                continue;
            }
            rows++;
            for (int column = 1; column < cells.size() && column < header.size(); column++) {
                String quantity = quantityOf(normalise(header.get(column)));
                if (quantity == null) {
                    continue;
                }
                Double want = expectedQuantity(spec, tierId, quantity);
                Double got = firstNumber(cells.get(column));
                if (want == null) {
                    continue;
                }
                if (got == null || Math.abs(want - got) > 0.01) {
                    mismatches.add(new Mismatch(document, tierId, quantity,
                            got == null ? cells.get(column) : format(got), format(want)));
                } else {
                    checked.add(document + " " + tierId + " " + quantity + " = " + format(got));
                }
            }
        }
        if (rows != TIER_ORDER.size()) {
            mismatches.add(new Mismatch(document, "(whole table)", "tier rows",
                    rows + " tier rows", TIER_ORDER.size() + " expected"));
        }
    }

    private static Double expectedQuantity(Spec spec, String tierId, String quantity) {
        Spec.Tier tier = spec.tiers().get(tierId);
        if (tier == null) {
            return null;
        }
        Spec.MemoryBudget memory = spec.memory().get(tierId);
        Spec.NetworkBudget network = spec.network().get(tierId);
        Spec.SnapshotBudget snapshot = spec.snapshot().get(tierId);
        Spec.MutationBudget mutation = spec.mutationBudgets().get(tierId);
        return switch (quantity) {
            case "ships" -> (double) tier.activeShips();
            case "observers" -> (double) tier.observers();
            case "components" -> (double) spec.componentsOf(tierId);
            case "compartments" -> (double) spec.compartmentsOf(tierId);
            case "blocks" -> (double) spec.blocksOf(tierId);
            case "entities" -> (double) spec.entitiesOf(tierId);
            case "active-systems" -> (double) spec.activeSystemsOf(tierId);
            case "alloc-tick" -> memory == null ? null : memory.allocKibTick();
            case "alloc-rate" -> memory == null ? null : memory.allocKibSecond();
            case "retained-mib" -> memory == null ? null : memory.retainedMib();
            case "gc-p99" -> memory == null ? null : memory.gcP99Ms();
            case "gc-max" -> memory == null ? null : memory.gcMaxMs();
            case "gc-overhead" -> memory == null ? null : memory.gcOverheadPct();
            case "net-mean" -> network == null ? null : network.meanKibSecond();
            case "net-p95" -> network == null ? null : network.p95KibSecond();
            case "burst-multiple" -> network == null ? null : network.burstMultiple();
            case "tick-ceiling" -> network == null ? null : network.tickCeilingKib();
            case "interest-set-max" -> network == null ? null : (double) network.interestSetMax();
            case "snapshot-bytes" -> snapshot == null ? null : snapshot.bytesKib();
            case "snapshot-seconds" -> snapshot == null ? null : snapshot.seconds();
            case "commit-units" -> mutation == null ? null : (double) mutation.commitUnitsPerTick();
            case "max-plan-units" -> mutation == null ? null : (double) mutation.maxPlanUnits();
            default -> null;
        };
    }

    /**
     * Maps a column heading to the quantity it must equal. Order matters: the
     * more specific tests come first, so "GC p99 pause" is not mistaken for the
     * network table's "p95" column.
     */
    private static String quantityOf(String header) {
        if (header.contains("activeship")) {
            return "ships";
        }
        if (header.contains("observer")) {
            return "observers";
        }
        if (header.contains("component")) {
            return "components";
        }
        if (header.contains("compartment")) {
            return "compartments";
        }
        if (header.contains("block")) {
            return "blocks";
        }
        if (header.contains("entit")) {
            return "entities";
        }
        if (header.contains("activesystem")) {
            return "active-systems";
        }
        if (header.contains("allocationpertick")) {
            return "alloc-tick";
        }
        if (header.contains("allocationrate")) {
            return "alloc-rate";
        }
        if (header.contains("retained")) {
            return "retained-mib";
        }
        if (header.contains("gcp99")) {
            return "gc-p99";
        }
        if (header.contains("gcmax")) {
            return "gc-max";
        }
        if (header.contains("gcoverhead")) {
            return "gc-overhead";
        }
        if (header.contains("mean")) {
            return "net-mean";
        }
        if (header.equals("p95")) {
            return "net-p95";
        }
        if (header.contains("burstmultiple")) {
            return "burst-multiple";
        }
        if (header.contains("ceiling")) {
            return "tick-ceiling";
        }
        if (header.contains("interestset")) {
            return "interest-set-max";
        }
        if (header.contains("baselinesize")) {
            return "snapshot-bytes";
        }
        if (header.contains("declaredcompletion")) {
            return "snapshot-seconds";
        }
        if (header.contains("commitunits")) {
            return "commit-units";
        }
        if (header.contains("maximumsingleplan")) {
            return "max-plan-units";
        }
        return null;
    }

    private static String matchingPhase(Spec spec, String normalisedLabel) {
        for (String budgetId : spec.phases().keySet()) {
            if (normalise(budgetId).equals(normalisedLabel)) {
                return budgetId;
            }
        }
        return null;
    }

    private static String matchingTier(Spec spec, String normalisedLabel) {
        if (normalisedLabel.isEmpty()) {
            return null;
        }
        for (Spec.Tier tier : spec.tiers().values()) {
            String id = normalise(tier.id());
            String label = normalise(tier.label());
            if (id.equals(normalisedLabel) || id.endsWith(normalisedLabel) || label.equals(normalisedLabel)) {
                return tier.id();
            }
        }
        return null;
    }

    private static List<String> cells(String line) {
        String trimmed = line.trim();
        if (!trimmed.startsWith("|")) {
            return List.of();
        }
        String[] parts = trimmed.split("\\|", -1);
        List<String> cells = new ArrayList<>();
        for (int index = 1; index < parts.length - 1; index++) {
            cells.add(parts[index].trim());
        }
        return cells;
    }

    private static boolean isSeparator(List<String> cells) {
        for (String cell : cells) {
            if (!cell.isEmpty() && !cell.matches("[:\\-]+")) {
                return false;
            }
        }
        return true;
    }

    private static List<Double> numbers(List<String> cells) {
        List<Double> values = new ArrayList<>();
        for (int index = 1; index < cells.size(); index++) {
            Double value = firstNumber(cells.get(index));
            if (value != null) {
                values.add(value);
            }
        }
        return values;
    }

    private static Double firstNumber(String cell) {
        String cleaned = cell.replace("**", "").replace("`", "").replace(",", "").trim();
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("-?\\d+(?:\\.\\d+)?").matcher(cleaned);
        return matcher.find() ? Double.valueOf(matcher.group()) : null;
    }

    private static String normalise(String cell) {
        return cell.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.]", "");
    }

    private static String format(Double value) {
        if (value == null) {
            return "(absent)";
        }
        return value == Math.floor(value)
                ? String.valueOf(value.longValue())
                : String.format(Locale.ROOT, "%.2f", value);
    }

    /** Convenience for reporting: the derived totals the documents must agree with. */
    public static Map<String, Map<String, Long>> derivedTotals(Spec spec) {
        Map<String, Map<String, Long>> totals = new LinkedHashMap<>();
        for (String tierId : TIER_ORDER) {
            Map<String, Long> row = new LinkedHashMap<>();
            row.put("ships", (long) spec.tiers().get(tierId).activeShips());
            row.put("observers", (long) spec.tiers().get(tierId).observers());
            row.put("components", spec.componentsOf(tierId));
            row.put("compartments", spec.compartmentsOf(tierId));
            row.put("blocks", spec.blocksOf(tierId));
            row.put("entities", spec.entitiesOf(tierId));
            row.put("active-systems", spec.activeSystemsOf(tierId));
            totals.put(tierId, row);
        }
        return totals;
    }
}
