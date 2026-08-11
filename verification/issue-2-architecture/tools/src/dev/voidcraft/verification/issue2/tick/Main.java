package dev.voidcraft.verification.issue2.tick;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs every ADR-0002 scenario walkthrough, race analysis, and adversarial check
 * and writes one trace file per scenario.
 *
 * <p>Exit code 0 means every invariant held and every seeded violation was
 * refused. Any other exit code means the model contradicted the decision
 * record.</p>
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        Path traceDirectory = null;
        for (int index = 0; index + 1 < args.length; index += 2) {
            if ("--traces".equals(args[index])) {
                traceDirectory = Path.of(args[index + 1]);
            }
        }

        List<String> summary = new ArrayList<>();
        summary.add("# tick-specification report");
        summary.add("phases: " + Phase.values().length);
        int failures = 0;
        int totalChecks = 0;

        List<Scenarios.Result> results;
        try {
            results = Scenarios.all();
        } catch (SpecViolation violation) {
            System.out.println(String.join(System.lineSeparator(), summary));
            System.out.println("SCENARIO SUITE ABORTED: " + violation.getMessage());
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
                } catch (IOException failure) {
                    summary.add("  TRACE WRITE FAILED: " + failure);
                    failures++;
                }
            }
        }

        summary.add("");
        summary.add("scenarios: " + results.size());
        summary.add("checks: " + totalChecks);
        summary.add(failures == 0 ? "RESULT: PASS" : "RESULT: FAIL");

        String rendered = String.join(System.lineSeparator(), summary) + System.lineSeparator();
        System.out.print(rendered);
        if (traceDirectory != null) {
            try {
                Files.writeString(traceDirectory.resolve("scenario-report.txt"), rendered,
                        StandardCharsets.UTF_8);
            } catch (IOException failure) {
                System.err.println("could not write the scenario report: " + failure);
                failures++;
            }
        }
        System.exit(failures == 0 ? 0 : 1);
    }
}
