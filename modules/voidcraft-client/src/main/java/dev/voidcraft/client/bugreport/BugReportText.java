package dev.voidcraft.client.bugreport;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The words of a bug report (ADR-0159 D4): numbered reproduction steps a player can paste to a developer, the
 * summary with expected against observed, and the regression candidate. Pure text from a recording; nothing here
 * reads the game.
 */
public final class BugReportText {

    private BugReportText() {
    }

    /** Numbered reproduction steps, each action with the server's answer under it. */
    public static String steps(BugRecording recording) {
        Objects.requireNonNull(recording, "recording");
        StringBuilder out = new StringBuilder();
        out.append("# Reproduction steps: ").append(recording.id()).append("\n\n");
        Optional<RecordedEvent> start = recording.events().stream()
                .filter(event -> event.kind().equals(RecordedEvent.Kinds.SERVER_SNAPSHOT)).findFirst();
        out.append("Starting conditions:\n");
        if (start.isPresent()) {
            RecordedEvent snapshot = start.get();
            out.append("- Player ").append(snapshot.field("player")).append(" in ").append(snapshot.field("dimension"))
                    .append(" at ").append(snapshot.field("pos")).append(", looking ").append(snapshot.field("rot"))
                    .append(", ").append(snapshot.field("gamemode")).append(", vehicle ")
                    .append(snapshot.field("vehicle")).append('\n');
            out.append("- Station sessions: ").append(snapshot.field("sessions")).append('\n');
            out.append("- Spawned ships: ").append(snapshot.field("spawned")).append('\n');
        } else {
            out.append("- No server snapshot (").append(serverTraceState(recording)).append(").\n");
            out.append("- Client start: ").append(recording.environment().getOrDefault("player_start", "unknown"))
                    .append('\n');
        }
        out.append('\n');
        int step = 0;
        Map<RecordedEvent, OutcomeChains.Chain> chains = new LinkedHashMap<>();
        for (OutcomeChains.Chain chain : OutcomeChains.of(recording)) {
            chains.put(chain.action(), chain);
        }
        long lastTick = 0;
        for (RecordedEvent event : recording.events()) {
            if (event.source().equals(RecordedEvent.SERVER)
                    && (event.kind().equals("server.collision_open")
                    || event.kind().equals("server.collision_commit")
                    || event.kind().equals("server.collision_close"))) {
                String stage = event.kind().substring("server.collision_".length());
                out.append("   - server collision ").append(stage).append(": ").append(event.field("episode"))
                        .append(" ship#").append(event.field("ship_a")).append(" vs ")
                        .append(event.field("ship_b").equals("terrain") ? "terrain" : "ship#" + event.field("ship_b"))
                        .append(", server tick ").append(event.serverTick()).append(", ")
                        .append(event.field("joules")).append(" J\n");
                continue;
            }
            if (event.kind().equals(RecordedEvent.Kinds.MARK)) {
                out.append("   >> BUG MARKED (incident ").append(event.field("incident")).append(") at ")
                        .append(seconds(event.millis())).append(": expected \"").append(event.field("expected"))
                        .append("\", observed \"").append(event.field("observed")).append("\"\n");
                continue;
            }
            if (event.kind().equals(RecordedEvent.Kinds.SCREEN_OPEN)) {
                out.append("   -> screen opened: ").append(event.field("screen")).append('\n');
                continue;
            }
            OutcomeChains.Chain chain = chains.get(event);
            if (chain == null) {
                continue;
            }
            step++;
            long wait = event.clientTick() - lastTick;
            lastTick = event.clientTick();
            out.append(step).append(". ").append(describe(event, chain.pressed()))
                    .append(String.format(Locale.ROOT, "  [t=%s, %d ticks after the previous step]",
                            seconds(event.millis()), wait))
                    .append('\n');
            for (OutcomeChains.Outcome outcome : chain.outcomes()) {
                out.append("   - server: ").append(outcome.text()).append('\n');
            }
            if (chain.outcomes().isEmpty() && event.kind().equals(RecordedEvent.Kinds.BUTTON)
                    && recording.hasServerTrace()) {
                out.append("   - server: no station command was submitted for this action\n");
            }
        }
        if (step == 0) {
            out.append("(No Voidcraft actions were recorded.)\n");
        }
        if (recording.dropped() > 0) {
            out.append("\nNote: ").append(recording.dropped()).append(" events were dropped after the recording")
                    .append(" reached its limit.\n");
        }
        return out.toString();
    }

    /** One action in words. */
    public static String describe(RecordedEvent event, Optional<RecordedEvent> pressed) {
        return switch (event.kind()) {
            case RecordedEvent.Kinds.USE_BLOCK -> "Right-click " + event.field("block") + " at "
                    + event.field("block_pos") + " (face " + event.field("face") + "), standing at "
                    + event.field("player_pos") + " looking " + event.field("player_rot");
            case RecordedEvent.Kinds.BUTTON -> "In " + event.field("screen")
                    + pressed.map(press -> " (" + press.field("console") + " console, station "
                            + press.field("station") + ", " + press.field("ship") + ")").orElse("")
                    + ", press button " + event.field("button")
                    + (event.field("label").isEmpty() ? "" : " \"" + event.field("label") + "\"");
            case RecordedEvent.Kinds.PAYLOAD -> "Send " + event.field("channel") + " (" + event.field("bytes")
                    + " bytes" + ("true".equals(event.field("withheld")) ? ", content withheld" : "") + ")"
                    + (event.field("screen").isEmpty() ? "" : " from " + event.field("screen"));
            case RecordedEvent.Kinds.COMMAND -> "Run /" + event.field("command");
            case RecordedEvent.Kinds.SCREEN_CLOSE -> "Close " + event.field("screen");
            default -> event.kind();
        };
    }

    /** The summary: what was expected against what was observed, the refusals, and what is missing. */
    public static String summary(BugRecording recording) {
        Objects.requireNonNull(recording, "recording");
        StringBuilder out = new StringBuilder();
        out.append("# Bug report ").append(recording.id()).append("\n\n");
        List<RecordedEvent> marks = recording.events().stream()
                .filter(event -> event.kind().equals(RecordedEvent.Kinds.MARK)).toList();
        out.append("## Expected versus observed\n\n");
        if (marks.isEmpty()) {
            out.append("No incident was marked.\n");
        }
        for (RecordedEvent mark : marks) {
            out.append("- Incident ").append(mark.field("incident")).append(" at ").append(seconds(mark.millis()))
                    .append(" (after action ").append(mark.field("after_action")).append(")\n")
                    .append("  - Expected: ").append(orNone(mark.field("expected"))).append('\n')
                    .append("  - Observed: ").append(orNone(mark.field("observed"))).append('\n');
        }
        out.append("\n## What the server refused\n\n");
        List<String> refusals = new ArrayList<>();
        for (OutcomeChains.Chain chain : OutcomeChains.of(recording)) {
            for (OutcomeChains.Outcome outcome : chain.outcomes()) {
                if (outcome.signature().contains("REJECTED") || outcome.signature().contains("SUPERSEDED")
                        || outcome.signature().contains("UNDRAINED")) {
                    refusals.add("- Step " + chain.index() + ": " + outcome.text());
                }
            }
        }
        out.append(refusals.isEmpty() ? "Nothing was refused.\n" : String.join("\n", refusals) + "\n");
        out.append("\n## Warnings and errors logged\n\n");
        List<String> logged = recording.events().stream()
                .filter(event -> event.kind().equals(RecordedEvent.Kinds.SERVER_LOG)
                        && (event.field("line").contains("[WARN]") || event.field("line").contains("[ERROR]")))
                .map(event -> "- server: " + event.field("line")).limit(40).toList();
        out.append(logged.isEmpty() ? "None from the server.\n" : String.join("\n", logged) + "\n");
        out.append("\n## Recording\n\n");
        out.append("- Scope: ").append(recording.scope()).append('\n');
        out.append("- Events: ").append(recording.events().size()).append(", dropped ").append(recording.dropped())
                .append('\n');
        out.append("- Server trace: ").append(serverTraceState(recording)).append('\n');
        recording.environment().forEach((key, value) -> out.append("- ").append(key).append(": ").append(value)
                .append('\n'));
        out.append("\n## What this recording cannot establish\n\n");
        for (String gap : gaps(recording)) {
            out.append("- ").append(gap).append('\n');
        }
        return out.toString();
    }

    /** The regression candidate: how to replay it and the chain a fix must change. */
    public static String regressionCandidate(BugRecording recording) {
        StringBuilder out = new StringBuilder();
        out.append("# Regression candidate: ").append(recording.id()).append("\n\n");
        out.append("Replay it in a game with the same starting conditions (see steps.md): open the Bug Recorder")
                .append(" and press Replay Latest after putting this folder's recording.json in")
                .append(" `voidcraft/bug-reports/`, or start the client with")
                .append(" `-Dvoidcraft.bugReplay=<path>/recording.json`. The live harness is")
                .append(" `BUG_REPLAY=<path>/recording.json scripts/bug-recorder-smoke.sh`.\n\n");
        out.append("The outcome chain recorded (a fix should change at least the marked step's line):\n\n");
        for (OutcomeChains.Chain chain : OutcomeChains.of(recording)) {
            out.append(chain.index()).append(". ").append(chain.action().kind()).append(' ')
                    .append(chain.signature().isEmpty() ? "(no server outcome)" : String.join(" | ",
                            chain.signature()))
                    .append('\n');
        }
        return out.toString();
    }

    /** Why a replay of this recording could differ from it. */
    public static List<String> gaps(BugRecording recording) {
        List<String> gaps = new ArrayList<>();
        if (!recording.hasServerTrace()) {
            gaps.add("No server trace: the server's decisions are unknown (" + serverTraceState(recording) + ").");
        }
        gaps.add("Ship pose, velocity, power, damage and component state at the start are not restored by a replay;"
                + " only the player's position and look are.");
        gaps.add("Other players, automation, scenarios and the ship computer act on their own timing and are not"
                + " recorded.");
        gaps.add("Timing is kept to the client tick; server ticks between actions can differ on a replay.");
        if (recording.dropped() > 0) {
            gaps.add(recording.dropped() + " events were dropped.");
        }
        if (recording.events().stream().anyMatch(event -> event.kind().equals(RecordedEvent.Kinds.SERVER_OVERFLOW))) {
            gaps.add("The server dropped some of its trace (server.overflow).");
        }
        long withheld = recording.events().stream().filter(event -> "true".equals(event.field("withheld"))).count();
        if (withheld > 0) {
            gaps.add(withheld + " withheld payloads (Lumen) were sent and are not replayed or counted as steps.");
        }
        return gaps;
    }

    private static String serverTraceState(BugRecording recording) {
        Optional<RecordedEvent> refused = recording.events().stream()
                .filter(event -> event.kind().equals(RecordedEvent.Kinds.SERVER_REFUSED)).findFirst();
        if (refused.isPresent()) {
            return "refused: " + refused.get().field("reason");
        }
        return recording.hasServerTrace() ? "received" : "none received (a server without Voidcraft's recorder?)";
    }

    private static String orNone(String text) {
        return text.isBlank() ? "(not given)" : text;
    }

    static String seconds(long millis) {
        return String.format(Locale.ROOT, "%.2fs", millis / 1000.0);
    }
}
