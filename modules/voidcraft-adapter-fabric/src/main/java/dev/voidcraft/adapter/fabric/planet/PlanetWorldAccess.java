package dev.voidcraft.adapter.fabric.planet;

import java.nio.file.Path;
import java.util.Objects;
import java.util.function.Consumer;

/** Early, JDK-only bridge: no Minecraft class may load while Fabric is registering the pre-launch guard. */
public final class PlanetWorldAccess {
    public static final PlanetWorldAccess GLOBAL = new PlanetWorldAccess();
    private volatile Consumer<Path> guard;

    PlanetWorldAccess() { }

    /** Once per process, before either dedicated or integrated server can acquire a selected save's access. */
    public synchronized void install(Consumer<Path> inspection) {
        Objects.requireNonNull(inspection, "inspection");
        if (guard != null) { throw new IllegalStateException("planet startup guard is already installed"); }
        guard = inspection;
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
