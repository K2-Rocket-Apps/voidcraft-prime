package dev.voidcraft.adapter.vs.profile;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The tick overlay's marks in the game's own {@code MinecraftServer} and {@code ServerLevel}, with every mod's mixins
 * woven in: Fabric's loader is started as a development client starts it, and {@link WovenTickMarks} loads the two
 * classes and reads what {@link VsTickWeaver} did to them. {@link VsTickWeavingTest} proves the weaving on a class
 * built by hand; this proves it finds the pinned engine's real handlers after the real mixins, in the real order.
 *
 * <p>It is a {@code registry} test because the loader can be started once in a JVM.
 */
@Tag("registry")
class EngineTickMarksRegistrationTest {

    /** Where the loader unpacks the jars inside the mods' jars (kept open, so not a temporary directory). */
    private static final Path GAME_DIRECTORY = Path.of("build", "tmp", "woven-tick-marks");

    private static Class<?> woven;

    @BeforeAll
    static void startTheLoader() throws ClassNotFoundException, IOException {
        Files.createDirectories(GAME_DIRECTORY);
        System.setProperty("fabric.development", "true");
        Thread thread = Thread.currentThread();
        ClassLoader before = thread.getContextClassLoader();
        try {
            ClassLoader game = new Knot(EnvType.CLIENT).init(
                    new String[] {"--gameDir", GAME_DIRECTORY.toAbsolutePath().toString()});
            woven = Class.forName("dev.voidcraft.adapter.vs.profile.WovenTickMarks", true, game);
        } finally {
            thread.setContextClassLoader(before);
        }
    }

    @Test
    @DisplayName("the server's whole tick is opened first, closed at every return, and the engine's hooks are marked")
    void theServersTickIsMarked() throws Throwable {
        ask("theServersTickIsMarked");
    }

    @Test
    @DisplayName("the engine's hook at the tail of a level's tick is marked, with no tick edges")
    void theLevelsTickIsMarked() throws Throwable {
        ask("theLevelsTickIsMarked");
    }

    private static void ask(String question) throws Throwable {
        try {
            woven.getMethod(question).invoke(null);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
