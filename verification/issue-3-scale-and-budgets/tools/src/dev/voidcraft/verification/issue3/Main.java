package dev.voidcraft.verification.issue3;

import dev.voidcraft.verification.issue3.fixture.Digest;
import dev.voidcraft.verification.issue3.fixture.Fixture;
import dev.voidcraft.verification.issue3.fixture.FixtureGenerator;
import dev.voidcraft.verification.issue3.harness.RunResult;
import dev.voidcraft.verification.issue3.spec.Spec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs every Issue #3 scenario, writes one trace per scenario, archives the
 * generated fixture manifests and benchmark results, and exits non-zero if any
 * invariant was contradicted.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) throws IOException {
        Path specPath = null;
        Path mutationsPath = null;
        Path traceDirectory = null;
        Path fixtureDirectory = null;
        List<Path> documentPaths = new ArrayList<>();
        for (int index = 0; index + 1 < args.length; index += 2) {
            switch (args[index]) {
                case "--spec" -> specPath = Path.of(args[index + 1]);
                case "--mutations" -> mutationsPath = Path.of(args[index + 1]);
                case "--traces" -> traceDirectory = Path.of(args[index + 1]);
                case "--fixtures" -> fixtureDirectory = Path.of(args[index + 1]);
                case "--document" -> documentPaths.add(Path.of(args[index + 1]));
                default -> throw new IllegalArgumentException("unknown argument: " + args[index]);
            }
        }
        if (specPath == null || mutationsPath == null) {
            throw new IllegalArgumentException("--spec and --mutations are required");
        }
        if (documentPaths.isEmpty()) {
            throw new IllegalArgumentException(
                    "at least one --document is required: the decision record and the performance plan"
                            + " quote these budgets and are checked against them");
        }

        List<String> specLines = Files.readAllLines(specPath, StandardCharsets.UTF_8);
        List<String> mutationLines = Files.readAllLines(mutationsPath, StandardCharsets.UTF_8);
        Map<String, List<String>> documents = new LinkedHashMap<>();
        for (Path document : documentPaths) {
            documents.put(document.getFileName().toString(),
                    Files.readAllLines(document, StandardCharsets.UTF_8));
        }

        List<String> summary = new ArrayList<>();
        summary.add("# issue-3 scale, budget, fixture, and replication verification");
        summary.add("spec: " + specPath.getFileName() + " digest=" + Digest.ofLines(specLines));
        summary.add("fixtureRevision: " + FixtureGenerator.REVISION);

        int failures = 0;
        int totalChecks = 0;
        List<Scenarios.Result> results;
        try {
            results = new Scenarios(specLines, mutationLines, documents).all();
        } catch (RuntimeException violation) {
            System.out.println(String.join(System.lineSeparator(), summary));
            System.out.println("SCENARIO SUITE ABORTED: " + violation);
            System.exit(1);
            return;
        }

        for (Scenarios.Result result : results) {
            totalChecks += result.checks().size();
            summary.add("");
            summary.add("## " + result.name());
            summary.add(result.requirement());
            summary.add("checks: " + result.checks().size());
            for (String passed : result.checks()) {
                summary.add("  PASS " + passed);
            }
            if (traceDirectory != null) {
                try {
                    Files.createDirectories(traceDirectory);
                    Files.write(traceDirectory.resolve(result.name() + ".trace.txt"),
                            result.trace(), StandardCharsets.UTF_8);
                    int reportIndex = 0;
                    for (RunResult report : result.reports()) {
                        Files.write(traceDirectory.resolve(
                                        result.name() + "." + reportIndex++ + ".result.txt"),
                                report.render(), StandardCharsets.UTF_8);
                    }
                } catch (IOException failure) {
                    summary.add("  TRACE WRITE FAILED: " + failure);
                    failures++;
                }
            }
        }

        if (fixtureDirectory != null) {
            failures += archiveFixtures(Spec.parse(specLines), Digest.ofLines(specLines),
                    fixtureDirectory, summary);
        }

        summary.add("");
        summary.add("scenarios: " + results.size());
        summary.add("checks: " + totalChecks);
        summary.add(failures == 0 ? "RESULT: PASS" : "RESULT: FAIL");

        String rendered = String.join(System.lineSeparator(), summary) + System.lineSeparator();
        System.out.print(rendered);
        if (traceDirectory != null) {
            Files.writeString(traceDirectory.resolve("scenario-report.txt"), rendered,
                    StandardCharsets.UTF_8);
        }
        System.exit(failures == 0 ? 0 : 1);
    }

    /**
     * Archives one manifest per tier fixture, plus the complete body of the
     * smallest tier as a worked example. The larger bodies are tens of thousands
     * of lines; their digests are what later issues compare against, and those
     * are in the manifest.
     */
    private static int archiveFixtures(Spec spec, String specDigest, Path directory,
                                       List<String> summary) throws IOException {
        Files.createDirectories(directory);
        List<String> index = new ArrayList<>();
        index.add("# generated fixture manifest index");
        index.add("spec-digest " + specDigest);
        index.add("fixture-revision " + FixtureGenerator.REVISION);
        for (String tierId : spec.tiers().keySet()) {
            for (String workloadId : spec.workloads().keySet()) {
                Fixture fixture = FixtureGenerator.generate(spec, specDigest, tierId, workloadId,
                        20260811L);
                index.add(String.format(
                        "%s/%s digest=%s lines=%d ships=%d blocks=%d components=%d compartments=%d"
                                + " conduits=%d systems=%d observers=%d seed=%d",
                        tierId, workloadId, fixture.digest(), fixture.body().size(),
                        fixture.ships().size(), fixture.blockCount(), fixture.componentCount(),
                        fixture.compartmentCount(), fixture.conduitCount(),
                        fixture.activeSystemCount(), fixture.observers().size(),
                        fixture.declaredSeed()));
                if ("tier-s-patrol".equals(tierId) && "normal-operation".equals(workloadId)) {
                    Files.write(directory.resolve("tier-s-patrol.normal-operation.fixture.txt"),
                            fixture.body(), StandardCharsets.UTF_8);
                }
            }
        }
        Files.write(directory.resolve("fixture-manifest.txt"), index, StandardCharsets.UTF_8);
        summary.add("");
        summary.add("archivedFixtureManifests: " + (index.size() - 3));
        return 0;
    }
}
