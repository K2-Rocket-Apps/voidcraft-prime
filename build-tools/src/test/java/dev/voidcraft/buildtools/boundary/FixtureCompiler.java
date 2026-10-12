package dev.voidcraft.buildtools.boundary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/**
 * Compiles fixture sources so the bytecode gate can be tested against real class
 * files rather than hand-written byte arrays.
 *
 * <p>The platform stubs stand in for Minecraft and Valkyrien Skies. The boundary
 * rule is about package names, so a stub in the right package proves the same
 * thing as the real artifact without putting a game runtime on the unit-test
 * classpath — which is exactly the property ADR-0002 wanted the inward modules to
 * have.</p>
 */
final class FixtureCompiler {

    static final Map<String, String> PLATFORM_STUBS = Map.of(
            "net/minecraft/server/MinecraftServer.java",
            "package net.minecraft.server; public class MinecraftServer { public int tickCount() { return 0; } }",
            "net/minecraft/client/Minecraft.java",
            "package net.minecraft.client; public class Minecraft { }",
            "org/valkyrienskies/core/api/ships/ServerShip.java",
            "package org.valkyrienskies.core.api.ships; public interface ServerShip { long getId(); }",
            "org/valkyrienskies/core/impl/ShipObjectServer.java",
            "package org.valkyrienskies.core.impl; public class ShipObjectServer { }",
            "org/valkyrienskies/core/impl/shadow/Eh.java",
            "package org.valkyrienskies.core.impl.shadow; public class Eh { }",
            "org/valkyrienskies/mod/api/VsApi.java",
            "package org.valkyrienskies.mod.api; "
                    + "public final class VsApi { "
                    + "public static org.valkyrienskies.core.api.ships.ServerShip lookup() { return null; } }",
            "org/valkyrienskies/core/api/ships/ShipFault.java",
            "package org.valkyrienskies.core.api.ships; public class ShipFault extends Exception { }");

    private FixtureCompiler() {
    }

    /** Compiles the given sources plus the platform stubs; returns the class output root. */
    static Path compile(Path work, Map<String, String> sources) throws IOException {
        Path sourceRoot = work.resolve("src");
        Path classRoot = work.resolve("classes");
        Files.createDirectories(classRoot);

        Map<String, String> all = new LinkedHashMap<>(PLATFORM_STUBS);
        all.putAll(sources);

        List<String> paths = new ArrayList<>();
        for (Map.Entry<String, String> entry : all.entrySet()) {
            Path file = sourceRoot.resolve(entry.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, entry.getValue(), StandardCharsets.UTF_8);
            paths.add(file.toString());
        }

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertTrue(compiler != null, "a JDK (not a JRE) is required to run these tests");
        // -g mirrors Gradle's default `options.debug`, which the real build also
        // sets explicitly. Some references — a generic local variable's type
        // arguments, for one — survive only in debug attributes, so a fixture
        // compiled without it would test a weaker class file than the build
        // produces.
        List<String> arguments = new ArrayList<>(List.of("-d", classRoot.toString(), "-proc:none", "-g"));
        arguments.addAll(paths);
        assertEquals(0, compiler.run(null, null, null, arguments.toArray(new String[0])),
                "fixture sources must compile");
        return classRoot;
    }
}
