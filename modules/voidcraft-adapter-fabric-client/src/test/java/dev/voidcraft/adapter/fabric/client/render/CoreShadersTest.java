package dev.voidcraft.adapter.fabric.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.CoreShaderRegistrationCallback.RegistrationContext;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Our shaders are compiled once a load, however often Fabric's callback comes. */
class CoreShadersTest {

    /** The game's own shaders, behind each of which the callback comes once. */
    private static final int CALLS = 59;

    @Test
    @DisplayName("each shader is registered once a load, and again at the next one")
    void onceALoad() throws IOException {
        List<String> compiled = new ArrayList<>();
        RegistrationContext context = (id, format, loaded) -> compiled.add(id.getPath());
        CoreShaders shaders = new CoreShaders();
        shaders.add(each -> each.register(new ResourceLocation("voidcraft", "one"), null, shader -> { }));
        shaders.add(each -> each.register(new ResourceLocation("voidcraft", "two"), null, shader -> { }));
        for (int load = 1; load <= 2; load++) {
            shaders.start();
            for (int i = 0; i < CALLS; i++) {
                shaders.load(context);
            }
            assertEquals(2 * load, compiled.size(), "load " + load);
        }
        assertEquals(List.of("one", "two", "one", "two"), compiled);
    }

    @Test
    @DisplayName("nobody registers with Fabric's callback directly, which compiles each shader 59 times")
    void onlyHere() throws IOException {
        List<String> direct = new ArrayList<>();
        try (var files = Files.walk(Path.of("modules/voidcraft-adapter-fabric-client/src/main/java"))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                if (Files.readString(file).contains("CoreShaderRegistrationCallback.EVENT")) {
                    direct.add(file.getFileName().toString());
                }
            }
        }
        assertEquals(List.of("CoreShaders.java"), direct);
    }
}
