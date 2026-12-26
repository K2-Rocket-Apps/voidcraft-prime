package dev.voidcraft.domain.planet;

import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Issue #41, ADR-0170 D6: which ship state crosses a planet transition, and how. Every system that keeps state about
 * a ship registers here and says one of three things: its state is keyed by the stable {@link ShipKey} and crosses
 * untouched ({@link Mode#KEYED}); it is rebuilt from the moved blocks ({@link Mode#DERIVED}); or, while it holds
 * something only one dimension can hold, it blocks the crossing by name ({@link Mode#BLOCKS_WHILE}). A ship whose
 * state no participant can vouch for is never moved silently: the report lists what blocks and why.
 */
public final class TransferCompatibility {
    public enum Mode { KEYED, DERIVED, BLOCKS_WHILE }

    /** One system's declaration. {@code blocker} answers a reason only for {@link Mode#BLOCKS_WHILE}. */
    public record Participant(String name, Mode mode, String note, Function<ShipKey, Optional<String>> blocker) {
        public Participant {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(note, "note");
            Objects.requireNonNull(blocker, "blocker");
            if (name.isBlank() || name.length() > 48 || note.length() > 200) {
                throw new IllegalArgumentException("invalid participant name or note");
            }
        }

        public static Participant keyed(String name, String note) {
            return new Participant(name, Mode.KEYED, note, ship -> Optional.empty());
        }

        public static Participant derived(String name, String note) {
            return new Participant(name, Mode.DERIVED, note, ship -> Optional.empty());
        }

        public static Participant blocksWhile(String name, String note, Function<ShipKey, Optional<String>> why) {
            return new Participant(name, Mode.BLOCKS_WHILE, note, why);
        }
    }

    /** One line of a report. */
    public record Line(String participant, Mode mode, Optional<String> blocking, String note) { }

    private final Map<String, Participant> participants = new LinkedHashMap<>();

    /** @throws IllegalArgumentException when the name is already registered */
    public void register(Participant participant) {
        Objects.requireNonNull(participant, "participant");
        if (participants.putIfAbsent(participant.name(), participant) != null) {
            throw new IllegalArgumentException("participant already registered: " + participant.name());
        }
    }

    public List<Participant> participants() { return List.copyOf(participants.values()); }

    /**
     * Every participant's answer for one ship. A participant that throws is reported as blocking: an answer nobody
     * could give is not evidence that the state can cross.
     */
    public List<Line> report(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        List<Line> out = new ArrayList<>(participants.size());
        for (Participant p : participants.values()) {
            Optional<String> blocking;
            try {
                blocking = p.mode() == Mode.BLOCKS_WHILE ? p.blocker().apply(ship) : Optional.empty();
                Objects.requireNonNull(blocking, "blocker answer");
            } catch (RuntimeException failed) {
                blocking = Optional.of("could not be assessed (" + failed.getClass().getSimpleName() + ")");
            }
            out.add(new Line(p.name(), p.mode(), blocking, p.note()));
        }
        return List.copyOf(out);
    }

    /** What one participant blocks her crossing with now; empty also when nobody registered under the name. */
    public Optional<String> blocking(String participant, ShipKey ship) {
        return report(ship).stream().filter(line -> line.participant().equals(participant))
                .flatMap(line -> line.blocking().stream()).findFirst();
    }

    /** The blocking lines only, as {@code name: reason}. */
    public List<String> blockers(ShipKey ship) {
        List<String> out = new ArrayList<>();
        for (Line line : report(ship)) {
            line.blocking().ifPresent(why -> out.add(line.participant() + ": " + why));
        }
        return List.copyOf(out);
    }
}
