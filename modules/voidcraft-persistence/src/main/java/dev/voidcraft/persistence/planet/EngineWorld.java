package dev.voidcraft.persistence.planet;

import java.io.IOException;
import java.nio.file.Path;

/** Read-only inspection before world selection, initialization after the save lock. */
public final class EngineWorld {

    public enum Engine {
        OLD,
        OWN
    }

    public record Identity(String world, int block, long time) {
    }

    public record Check(boolean allowed, String reason) {
    }

    private EngineWorld() {
    }

    public static Check inspect(Path world, Engine requested) {
        return new Check(true, "");
    }

    public static Identity openOwn(Path world) throws IOException {
        return new Identity("", 0, 0);
    }
}
