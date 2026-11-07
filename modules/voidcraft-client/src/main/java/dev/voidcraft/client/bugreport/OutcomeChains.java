package dev.voidcraft.client.bugreport;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The action-to-server-result chain of a recording (ADR-0159 D4): every replayable client action, in order, with
 * what the server decided for it.
 *
 * <p>A press, a submit and a console's server-side press carry the action id the client tagged them with. A drain
 * carries none and is joined to its submit by {@code (session, sequence)}. A fire result carries none either and is
 * given to the latest action that submitted anything, which the steps say ("by order").
 */
public final class OutcomeChains {

    private OutcomeChains() {
    }

    /**
     * One action and its chain.
     *
     * @param index 1-based position among the recording's replayable actions
     * @param action the client's action
     * @param pressed the server's record of the press reaching a console, if any
     * @param outcomes the chain, one line per submit (with its drain) and per fire result
     */
    public record Chain(int index, RecordedEvent action, Optional<RecordedEvent> pressed, List<Outcome> outcomes) {

        /** The comparable signature of the chain: kinds, statuses and reasons, no ids or numbers. */
        public List<String> signature() {
            return outcomes.stream().map(Outcome::signature).toList();
        }
    }

    /**
     * One outcome.
     *
     * @param kind {@code submit} or {@code fire}
     * @param text what the steps print
     * @param signature what a comparison compares
     */
    public record Outcome(String kind, String text, String signature) {
    }

    /** Builds every chain of a recording. */
    public static List<Chain> of(BugRecording recording) {
        Objects.requireNonNull(recording, "recording");
        List<RecordedEvent> actions = new ArrayList<>();
        Map<Long, Integer> byAction = new LinkedHashMap<>();
        Map<Integer, RecordedEvent> pressed = new LinkedHashMap<>();
        Map<Integer, List<Submit>> submits = new LinkedHashMap<>();
        Map<Integer, List<Outcome>> fires = new LinkedHashMap<>();
        Map<String, Submit> bySequence = new LinkedHashMap<>();
        int lastSubmitting = -1;
        for (RecordedEvent event : recording.events()) {
            if (event.replayable()) {
                actions.add(event);
                if (event.actionId() > 0) {
                    byAction.put(event.actionId(), actions.size() - 1);
                }
                continue;
            }
            if (!event.source().equals(RecordedEvent.SERVER)) {
                continue;
            }
            Integer owner = event.actionId() > 0 ? byAction.get(event.actionId()) : null;
            switch (event.kind()) {
                case RecordedEvent.Kinds.SERVER_BUTTON -> {
                    if (owner != null) {
                        pressed.putIfAbsent(owner, event);
                    }
                }
                case RecordedEvent.Kinds.SERVER_SUBMIT -> {
                    int index = owner != null ? owner : actions.size() - 1;
                    if (index < 0) {
                        continue;
                    }
                    Submit submit = new Submit(event);
                    submits.computeIfAbsent(index, ignored -> new ArrayList<>()).add(submit);
                    bySequence.put(event.field("session") + "/" + event.field("sequence"), submit);
                    lastSubmitting = index;
                }
                case RecordedEvent.Kinds.SERVER_DRAIN -> {
                    Submit submit = bySequence.get(event.field("session") + "/" + event.field("sequence"));
                    if (submit != null) {
                        submit.drain = event;
                    }
                }
                case RecordedEvent.Kinds.SERVER_FIRE -> {
                    if (lastSubmitting >= 0) {
                        String result = event.field("result");
                        fires.computeIfAbsent(lastSubmitting, ignored -> new ArrayList<>()).add(new Outcome("fire",
                                event.field("kind") + " result (by order): " + result,
                                "fire " + event.field("kind") + " " + normalized(result)));
                    }
                }
                default -> {
                }
            }
        }
        List<Chain> chains = new ArrayList<>();
        for (int index = 0; index < actions.size(); index++) {
            List<Outcome> outcomes = new ArrayList<>();
            for (Submit submit : submits.getOrDefault(index, List.of())) {
                outcomes.add(submit.outcome());
            }
            outcomes.addAll(fires.getOrDefault(index, List.of()));
            chains.add(new Chain(index + 1, actions.get(index), Optional.ofNullable(pressed.get(index)),
                    List.copyOf(outcomes)));
        }
        return chains;
    }

    /** Numbers and ids taken out, so two runs of the same outcome compare equal. */
    static String normalized(String text) {
        return text.replaceAll("#?-?\\d+(\\.\\d+)?", "#").replaceAll("\\s+", " ").trim();
    }

    private static final class Submit {

        private final RecordedEvent submit;
        private RecordedEvent drain;

        private Submit(RecordedEvent submit) {
            this.submit = submit;
        }

        private Outcome outcome() {
            String immediate = submit.field("status") + reason(submit);
            String later = drain == null ? "not drained in the recording" : drain.field("status") + reason(drain);
            String text = submit.field("kind") + ": submit " + immediate + ", drained " + later
                    + ("order".equals(submit.field("attributed")) ? " (attributed by order)" : "");
            String signature = "submit " + submit.field("kind") + " " + immediate + " -> "
                    + (drain == null ? "UNDRAINED" : drain.field("status") + reason(drain));
            return new Outcome("submit", text, signature);
        }

        private static String reason(RecordedEvent event) {
            String reason = event.field("reason");
            return reason.isEmpty() ? "" : " " + reason;
        }
    }
}
