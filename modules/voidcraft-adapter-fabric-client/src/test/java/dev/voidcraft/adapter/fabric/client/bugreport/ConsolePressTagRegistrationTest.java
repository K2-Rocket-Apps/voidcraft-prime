package dev.voidcraft.adapter.fabric.client.bugreport;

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
 * The server joins every console press to the action the Bug Recorder gave it (ADR-0159 D1), asked of the client's
 * own packet door with every mod's mixins woven in.
 *
 * <p>Two mixins hook {@code ClientPacketListener.send}: a held player's feet are reported just ahead of a click, and
 * the recorder tags each action just ahead of its packet. The server keeps one pending tag a player and a press takes
 * the last one that arrived, so the click's own tag must leave after the report's. When both hooked the method's head,
 * the recorder's ran first and the report's tag overtook the click's, and the server joined the press to the report.
 * Which hook runs first is decided by the mixin configuration, not by either class, so only the woven method shows it.
 *
 * <p>It is a {@code registry} test because the loader can be started once in a JVM.
 */
@Tag("registry")
class ConsolePressTagRegistrationTest {

    /** Where the loader unpacks the jars inside the mods' jars; kept, because Windows cannot delete them while open. */
    private static final Path GAME_DIRECTORY = Path.of("build", "tmp", "woven-press-tag");

    private static ClassLoader game;
    private static Class<?> woven;

    @BeforeAll
    static void startTheLoader() throws ClassNotFoundException, IOException {
        Files.createDirectories(GAME_DIRECTORY);
        System.setProperty("fabric.development", "true");
        Thread thread = Thread.currentThread();
        ClassLoader before = thread.getContextClassLoader();
        try {
            game = new Knot(EnvType.CLIENT).init(
                    new String[] {"--gameDir", GAME_DIRECTORY.toAbsolutePath().toString()});
            woven = Class.forName("dev.voidcraft.adapter.fabric.client.bugreport.WovenPressTag", true, game);
        } finally {
            thread.setContextClassLoader(before);
        }
    }

    @Test
    @DisplayName("a click a held player's report goes ahead of is joined to the click's own tag, not the report's")
    void aPressBehindAReportKeepsItsOwnTag() throws Throwable {
        ask("aPressBehindAReportKeepsItsOwnTag");
    }

    @Test
    @DisplayName("a second click in the same tick, with no report ahead of it, is joined to its own tag")
    void aPressWithNoReportKeepsItsOwnTag() throws Throwable {
        ask("aPressWithNoReportKeepsItsOwnTag");
    }

    /** Asked as the game asks: the game's own loggers find their provider through the context class loader. */
    private static void ask(String question) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader before = thread.getContextClassLoader();
        thread.setContextClassLoader(game);
        try {
            woven.getMethod(question).invoke(null);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        } finally {
            thread.setContextClassLoader(before);
        }
    }
}
