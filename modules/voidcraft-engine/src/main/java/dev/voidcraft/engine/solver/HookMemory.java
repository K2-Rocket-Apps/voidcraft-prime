package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.memory.Remembered;
import java.util.List;

/** Writes the hooks of a contact out and reads them back. */
final class HookMemory {

    private HookMemory() {
    }

    static List<Remembered> write(LiveContact contact) {
        return List.of();
    }

    static void read(LiveContact contact, List<Remembered> values) {
    }
}
