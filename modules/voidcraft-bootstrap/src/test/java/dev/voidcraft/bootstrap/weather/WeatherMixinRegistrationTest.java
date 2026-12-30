package dev.voidcraft.bootstrap.weather;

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
 * Earth's weather and sky stay on Earth, asked of the game's own classes with every mod's mixins woven in (ADR-0176
 * Amendment 1, ADR-0126 D7).
 *
 * <p>{@code WorldWeatherTest} and its siblings check the rules and never notice when nothing asks them: they stayed
 * green with every one of these fixes switched off. So this starts Fabric's own loader, as a development client does,
 * and {@link WovenWeather} calls the methods Minecraft calls. A mixin that no config names, that no longer finds its
 * target, or whose handler lets everything through fails here, on every build.
 *
 * <p>It is a {@code registry} test because the loader can be started once in a JVM.
 */
@Tag("registry")
class WeatherMixinRegistrationTest {

    /**
     * Where the loader unpacks the jars inside the mods' jars. It keeps them open, so Windows could not delete a
     * temporary directory at the end of the test.
     */
    private static final Path GAME_DIRECTORY = Path.of("build", "tmp", "woven-weather");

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
            woven = Class.forName("dev.voidcraft.bootstrap.weather.WovenWeather", true, game);
        } finally {
            thread.setContextClassLoader(before);
        }
    }

    @Test
    @DisplayName("Earth's weather cycle never turns in space, on Luna or on Mars")
    void noWeatherCycleElsewhere() throws Throwable {
        ask("noWeatherCycleElsewhere");
    }

    @Test
    @DisplayName("a server started in the rain starts space, Luna and Mars dry")
    void worldsWithoutWeatherStartDry() throws Throwable {
        ask("worldsWithoutWeatherStartDry");
    }

    @Test
    @DisplayName("rain starting is told to the players of that world only")
    void rainIsToldToItsOwnWorld() throws Throwable {
        ask("rainIsToldToItsOwnWorld");
    }

    @Test
    @DisplayName("rain and snow are drawn at y 250 and not from y 400 up")
    void nothingIsDrawnAboveTheClouds() throws Throwable {
        ask("nothingIsDrawnAboveTheClouds");
    }

    @Test
    @DisplayName("they splash and sound at y 250 and not from y 400 up")
    void nothingSplashesAboveTheClouds() throws Throwable {
        ask("nothingSplashesAboveTheClouds");
    }

    @Test
    @DisplayName("rain wets a player and a deck below y 400 and nobody from there up")
    void rainWetsNothingAboveTheClouds() throws Throwable {
        ask("rainWetsNothingAboveTheClouds");
    }

    @Test
    @DisplayName("a ship at y 200 gathers snow and rain, a ship at y 700 neither")
    void aShipAboveTheCloudsStaysClean() throws Throwable {
        ask("aShipAboveTheCloudsStaysClean");
    }

    @Test
    @DisplayName("a ship's chunk ticking never waits for the world's chunk under her to load")
    void aShipsWeatherWaitsForNoChunk() throws Throwable {
        ask("aShipsWeatherWaitsForNoChunk");
    }

    @Test
    @DisplayName("the Sun is two thirds as wide over Mars, and Earth's moon is over Earth only")
    void eachWorldsOwnSunAndMoon() throws Throwable {
        ask("eachWorldsOwnSunAndMoon");
    }

    @Test
    @DisplayName("space dust is drawn in the open, not under a roof and not in a ship")
    void noDustIndoors() throws Throwable {
        ask("noDustIndoors");
    }

    private static void ask(String question) throws Throwable {
        try {
            woven.getMethod(question).invoke(null);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }
}
