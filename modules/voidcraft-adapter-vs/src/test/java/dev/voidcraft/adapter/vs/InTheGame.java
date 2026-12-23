package dev.voidcraft.adapter.vs;

import java.io.File;
import java.io.IOException;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;

/**
 * A test that runs on Minecraft's classes as a dedicated server has them: with every mod's mixins in them, Voidcraft's
 * own too. An ordinary test sees them as Mojang wrote them, so it can check what a mixin asks for, but not what the
 * game then does.
 *
 * <p>Fabric's loader is started as a server starts it, but no further than that: no world, and nothing registered. It
 * and all it loads live in a class loader of their own, so other tests in this JVM see none of it. The test's class is
 * loaded in there a second time and its method is run on that. It takes some three seconds for a class of tests.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Test
@ExtendWith(InTheGame.Runner.class)
@interface InTheGame {

    /** One more mod to start the game with: a folder of {@code mods} in the test resources. */
    String with() default "";

    /** Starts the game and runs the test in it. */
    final class Runner implements InvocationInterceptor {

        @Override
        public void interceptTestMethod(Invocation<Void> invocation, ReflectiveInvocationContext<Method> test,
                ExtensionContext context) throws Throwable {
            invocation.skip();
            String with = test.getExecutable().getAnnotation(InTheGame.class).with();
            Game game = context.getParent().orElseThrow().getStore(ExtensionContext.Namespace.create(Runner.class))
                    .getOrComputeIfAbsent(with, Game::start, Game.class);
            ClassLoader before = Thread.currentThread().getContextClassLoader();
            Thread.currentThread().setContextClassLoader(game.classes());
            try {
                Class<?> same = Class.forName(test.getTargetClass().getName(), true, game.classes());
                var made = same.getDeclaredConstructor();
                made.setAccessible(true);
                Method method = same.getDeclaredMethod(test.getExecutable().getName());
                method.setAccessible(true);
                method.invoke(made.newInstance());
            } catch (InvocationTargetException failed) {
                throw failed.getCause();
            } finally {
                Thread.currentThread().setContextClassLoader(before);
            }
        }
    }

    /**
     * A started game.
     *
     * @param classes its class loader, the one that applies mixins
     * @param around the class loader that holds Fabric's loader and everything it was given
     */
    record Game(ClassLoader classes, URLClassLoader around) implements ExtensionContext.Store.CloseableResource {

        private static Game start(String with) {
            List<Path> path = new ArrayList<>();
            for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
                Path at = Path.of(entry).toAbsolutePath();
                if (Files.exists(at)) {
                    path.add(at);
                }
            }
            // What is compiled here comes in folders, the tests' too. Together they are one mod.
            String folders = path.stream().filter(Files::isDirectory).map(Path::toString)
                    .collect(Collectors.joining(File.pathSeparator));
            ClassLoader before = Thread.currentThread().getContextClassLoader();
            try {
                if (!with.isEmpty()) {
                    path.add(Path.of(InTheGame.class.getResource("/mods/" + with).toURI()));
                }
                List<URL> urls = new ArrayList<>();
                for (Path entry : path) {
                    urls.add(entry.toUri().toURL());
                }
                URLClassLoader around =
                        new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
                Path folder = Files.createTempDirectory("in-the-game");
                System.setProperty("fabric.development", "true");
                System.setProperty("fabric.classPathGroups", folders);
                Thread.currentThread().setContextClassLoader(around);
                Class<?> side = around.loadClass("net.fabricmc.api.EnvType");
                Class<?> knot = around.loadClass("net.fabricmc.loader.impl.launch.knot.Knot");
                Object launcher = knot.getConstructor(side).newInstance(side.getField("SERVER").get(null));
                Method init = knot.getDeclaredMethod("init", String[].class);
                init.setAccessible(true);
                return new Game((ClassLoader) init.invoke(launcher,
                        (Object) new String[] {"--gameDir", folder.toString()}), around);
            } catch (ReflectiveOperationException | IOException | java.net.URISyntaxException failed) {
                throw new IllegalStateException("the game did not start", failed);
            } finally {
                System.clearProperty("fabric.development");
                System.clearProperty("fabric.classPathGroups");
                Thread.currentThread().setContextClassLoader(before);
            }
        }

        @Override
        public void close() throws IOException {
            around.close();
        }
    }
}
