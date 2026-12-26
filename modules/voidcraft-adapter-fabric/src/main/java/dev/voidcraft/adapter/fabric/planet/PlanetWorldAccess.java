package dev.voidcraft.adapter.fabric.planet;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Consumer;

/** Early, JDK-only bridge: no Minecraft class may load while Fabric is registering the pre-launch guard. */
public final class PlanetWorldAccess {
    public static final PlanetWorldAccess GLOBAL = new PlanetWorldAccess();

    /** Why a world stays closed, for a person who has to read it. */
    public enum Why { QUARANTINED, NEWER, UNREADABLE }

    /** A world the guard keeps closed. */
    public static final class Closed extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        private final Why why;

        public Closed(Why why, String message) {
            super(message);
            this.why = Objects.requireNonNull(why, "why");
        }

        public Why why() { return why; }
    }

    private volatile Consumer<Path> guard;
    private volatile Consumer<Closed> reader;

    PlanetWorldAccess() { }

    /** Once per process, before either dedicated or integrated server can acquire a selected save's access. */
    public synchronized void install(Consumer<Path> inspection) {
        Objects.requireNonNull(inspection, "inspection");
        if (guard != null) { throw new IllegalStateException("planet startup guard is already installed"); }
        guard = inspection;
    }

    /** A game with a world list shows its player why a world stays closed. A dedicated server installs nothing. */
    public void showRefusalsTo(Consumer<Closed> person) { reader = Objects.requireNonNull(person, "person"); }

    /**
     * What the game asks before it opens, edits, copies or deletes a world. Its own world screens go on after an
     * IOException and end the game after anything else, so that is what they get once a player has been told.
     */
    public void beforeAccess(Path selectedWorld) throws IOException {
        try {
            beforeOpen(selectedWorld);
        } catch (Closed closed) {
            Consumer<Closed> person = reader;
            if (person == null) { throw closed; }
            person.accept(closed);
            throw new IOException(closed.getMessage(), closed);
        }
    }

    /** A missing guard or any inspection failure prevents access; there is no cached permission for another save. */
    public void beforeOpen(Path selectedWorld) {
        Consumer<Path> current = guard;
        if (current == null) {
            throw new IllegalStateException("planet startup guard was not installed before access");
        }
        current.accept(Objects.requireNonNull(selectedWorld, "selectedWorld").toAbsolutePath().normalize());
    }
}
