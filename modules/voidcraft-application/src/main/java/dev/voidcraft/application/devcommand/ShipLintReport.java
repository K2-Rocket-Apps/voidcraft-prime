package dev.voidcraft.application.devcommand;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** Immutable, versioned human and JSON report of one on-demand shipyard lint. */
public record ShipLintReport(
        ShipKey ship, Optional<String> fixtureClass, long elapsedNanos,
        List<ShipLintFinding> findings) {

    public static final int SCHEMA_VERSION = 1;

    public ShipLintReport {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(fixtureClass, "fixtureClass");
        Objects.requireNonNull(findings, "findings");
        if (elapsedNanos < 0L) {
            throw new IllegalArgumentException("elapsedNanos must be non-negative");
        }
        fixtureClass.ifPresent(value -> {
            if (value.isBlank()) {
                throw new IllegalArgumentException("fixture class must not be blank");
            }
        });
        findings = List.copyOf(findings);
    }

    public long failedCount() {
        return findings.stream().filter(f -> f.severity() == ShipLintSeverity.FAIL).count();
    }

    public long warningCount() {
        return findings.stream().filter(f -> f.severity() == ShipLintSeverity.WARN).count();
    }

    public long passedCount() {
        return findings.stream().filter(f -> f.severity() == ShipLintSeverity.PASS).count();
    }

    public boolean noFailures() {
        return failedCount() == 0L && complete();
    }

    /** Whether every requested check was evaluated against a published, bounded snapshot. */
    public boolean complete() {
        return findings.stream().noneMatch(f -> f.code().contains("budget")
                || f.code().contains("unpublished")
                || f.code().contains("omitted")
                || f.code().equals("power.absent")
                || f.code().equals("propulsion.absent")
                || f.code().equals("propulsion.power_inapplicable")
                || f.code().equals("propulsion.fixture_axis_unavailable")
                || f.code().equals("shield.absent")
                || f.code().equals("atmosphere.absent")
                || f.code().equals("access.no_interior")
                || f.code().equals("access.ship_mismatch")
                || f.code().equals("survivability.no_interior")
                || f.code().equals("survivability.hull_unproven")
                || f.code().equals("survivability.hull_depth_unproven")
                || f.code().endsWith("_unassigned")
                || f.code().endsWith(".kinematics_unavailable")
                || f.code().equals("class.unknown")
                || (f.code().startsWith("class.")
                        && f.severity() == ShipLintSeverity.WARN
                        && f.message().contains("not published")));
    }

    /** JSON v1; fields and findings keep their declared order for build-loop consumers. */
    public String toJson() {
        StringBuilder out = new StringBuilder(128 + findings.size() * 96);
        out.append("{\"schemaVersion\":").append(SCHEMA_VERSION)
                .append(",\"ship\":").append(ship.value())
                .append(",\"fixtureClass\":");
        if (fixtureClass.isPresent()) {
            appendString(out, fixtureClass.get());
        } else {
            out.append("null");
        }
        out.append(",\"elapsedNanos\":").append(elapsedNanos)
                .append(",\"complete\":").append(complete())
                .append(",\"findings\":[");
        for (int i = 0; i < findings.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            ShipLintFinding finding = findings.get(i);
            out.append("{\"severity\":");
            appendString(out, finding.severity().name());
            out.append(",\"code\":");
            appendString(out, finding.code());
            out.append(",\"message\":");
            appendString(out, finding.message());
            out.append(",\"cell\":");
            if (finding.cell().isPresent()) {
                BlockCell cell = finding.cell().get();
                out.append("{\"x\":").append(cell.x())
                        .append(",\"y\":").append(cell.y())
                        .append(",\"z\":").append(cell.z()).append('}');
            } else {
                out.append("null");
            }
            out.append('}');
        }
        return out.append("]}").toString();
    }

    private static void appendString(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append("\\u");
                        String digits = Integer.toHexString(c);
                        out.append("0".repeat(4 - digits.length())).append(digits);
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
